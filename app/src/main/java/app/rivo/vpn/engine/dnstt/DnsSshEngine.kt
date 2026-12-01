package app.rivo.vpn.engine.dnstt

import android.content.Context
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.data.repository.LogRepository
import app.rivo.vpn.engine.EngineConnectResult
import app.rivo.vpn.engine.EngineValidator
import app.rivo.vpn.engine.TunnelStream
import app.rivo.vpn.engine.VpnEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.TimeUnit

class DnsSshEngine(
    private val context: Context,
    private val logRepository: LogRepository,
) : VpnEngine {
    private val sshEngine = SshTunnelEngine(SshHostKeyStore(context.filesDir))

    @Volatile
    private var dnsttProcess: Process? = null

    @Volatile
    private var outputReaderThread: Thread? = null

    override suspend fun connect(
        config: VpnConfig,
        timeoutOverrideMs: Int?,
        protector: ((Socket) -> Boolean)?,
    ): EngineConnectResult = connect(config, timeoutOverrideMs, protector, null)

    override suspend fun connect(
        config: VpnConfig,
        timeoutOverrideMs: Int?,
        protector: ((Socket) -> Boolean)?,
        onStageChanged: ((String) -> Unit)?,
    ): EngineConnectResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        fun reportStage(stage: String) {
            onStageChanged?.invoke(stage)
            logRepository.info(TAG, stage)
        }
        if (config.locked) {
            Redactor.setActiveLockedConfig(config)
        }
        reportStage("Validating configuration")
        val errors = EngineValidator.validate(config)
        if (errors.isNotEmpty()) {
            val msg = errors.joinToString("; ").let {
                if (config.locked) Redactor.redactForLocked(it, config) else it
            }
            if (config.locked) Redactor.clearActiveLockedSecrets()
            return@withContext EngineConnectResult.Failure(msg)
        }

        val binaryResult = DnsttBinaryLocator.locate(context)
        val binary = when (binaryResult) {
            is DnsttBinaryResult.Missing -> {
                val msg = binaryResult.errorMessage
                logRepository.error(TAG, msg)
                return@withContext EngineConnectResult.Failure(msg)
            }
            is DnsttBinaryResult.Found -> binaryResult.executable
        }

        val localPort = allocateLocalPort()
            ?: return@withContext EngineConnectResult.Failure("Could not allocate a local TCP port for dnstt")

        // dnstt-client has to reach the public resolver before any tunnel exists.
        // Verify the resolver host cleanly before launching dnstt-client.
        reportStage("Connecting to DNS resolver")
        val reachabilityError = preflightDnsCheck(config)
        if (reachabilityError != null) {
            val msg = if (config.locked) Redactor.redactForLocked(reachabilityError, config) else reachabilityError
            logRepository.error(TAG, msg)
            if (config.locked) Redactor.clearActiveLockedSecrets()
            return@withContext EngineConnectResult.Failure(msg)
        }

        val transport = config.dnsTransport.lowercase()
        val defaultDnsPort = if (transport == "dot") 853 else 53
        val (hostOnly, parsedPort) = Formatters.parseHostAndOptionalPort(
            config.host,
            defaultPort = defaultDnsPort,
        )
        val resolverArg = Formatters.formatHostPort(hostOnly, parsedPort ?: defaultDnsPort)

        val cmd = mutableListOf(binary.absolutePath)
        when (transport) {
            "udp" -> {
                cmd += "-udp"
                cmd += resolverArg
            }
            "dot" -> {
                cmd += "-dot"
                cmd += resolverArg
            }
            "doh" -> {
                cmd += "-doh"
                cmd += config.dohUrl.trim()
            }
        }
        cmd += "-pubkey"
        cmd += config.publicKey.trim()
        cmd += config.nameserver.trim()
        cmd += "127.0.0.1:$localPort"

        reportStage("Establishing DNSTT tunnel")
        val startTargetLog = if (config.locked) {
            "Starting dnstt-client ($transport via [locked]) on 127.0.0.1:$localPort"
        } else {
            "Starting dnstt-client ($transport via ${if (transport == "doh") config.dohUrl.trim() else resolverArg}) on 127.0.0.1:$localPort"
        }
        logRepository.info(TAG, startTargetLog)

        val process = try {
            val pb = ProcessBuilder(cmd)
            pb.environment()["TMPDIR"] = context.cacheDir.absolutePath
            pb.redirectErrorStream(true)
            pb.start()
        } catch (e: Exception) {
            val rawMsg = "Could not start the dnstt client (${e.message ?: e::class.java.simpleName})"
            val msg = if (config.locked) Redactor.redactForLocked(rawMsg, config) else rawMsg
            logRepository.error(TAG, msg)
            if (config.locked) Redactor.clearActiveLockedSecrets()
            return@withContext EngineConnectResult.Failure(msg)
        }
        dnsttProcess = process

        val recentOutput = Collections.synchronizedList(ArrayList<String>())
        outputReaderThread = Thread {
            runCatching {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val trimmed = line?.trim().orEmpty()
                        if (trimmed.isNotEmpty()) {
                            val safeLine = if (config.locked) Redactor.redactForLocked(trimmed, config) else trimmed
                            synchronized(recentOutput) {
                                if (recentOutput.size >= 8) recentOutput.removeAt(0)
                                recentOutput.add(safeLine)
                            }
                            logRepository.debug("dnstt", safeLine)
                        }
                    }
                }
            }
        }.apply {
            isDaemon = true
            name = "rivo-dnstt-log"
            start()
        }

        try {
            val configTimeoutSec = (config.timeout.toIntOrNull() ?: 15).coerceIn(1, 300)
            val totalBudgetMs = (timeoutOverrideMs ?: (configTimeoutSec * 1000))
                .toLong()
                .coerceIn(5_000L, 120_000L)
            val dnsttWaitMs = (totalBudgetMs * 2L / 3L).coerceAtLeast(10_000L.coerceAtMost(totalBudgetMs))

            // dnstt-client completes KCP + Noise_NK (-pubkey verification) before binding localPort.
            val listenerDeadline = System.currentTimeMillis() + dnsttWaitMs
            var listenerReady = false
            while (System.currentTimeMillis() < listenerDeadline) {
                if (!isProcessAlive(process)) {
                    break
                }
                val probeOk = runCatching {
                    Socket().use { s ->
                        s.connect(InetSocketAddress("127.0.0.1", localPort), 250)
                    }
                    true
                }.getOrDefault(false)
                if (probeOk) {
                    listenerReady = true
                    break
                }
                delay(150L)
            }

            if (!listenerReady) {
                val dnsttDiag = diagnoseDnsttFailure(process, recentOutput)
                val rawDetail = dnsttDiag ?: if (!isProcessAlive(process)) {
                    val code = runCatching { process.exitValue() }.getOrNull()
                    val tail = synchronized(recentOutput) { recentOutput.lastOrNull() }
                    buildString {
                        append("dnstt client exited")
                        if (code != null) append(" (code $code)")
                        if (!tail.isNullOrBlank()) append(": $tail")
                    }
                } else {
                    "DNSTT tunnel did not complete handshake within ${dnsttWaitMs / 1000}s — verify DNS address, nameserver, and 64-hex public key"
                }
                val exitDetail = if (config.locked) Redactor.redactForLocked(rawDetail, config) else rawDetail
                killProcess()
                logRepository.error(TAG, exitDetail)
                if (config.locked) Redactor.clearActiveLockedSecrets()
                return@withContext EngineConnectResult.Failure(exitDetail)
            }

            reportStage("Verifying DNSTT server")
            if (!isProcessAlive(process)) {
                val diag = diagnoseDnsttFailure(process, recentOutput)
                    ?: "DNSTT server verification failed — tunnel process terminated"
                val exitDetail = if (config.locked) Redactor.redactForLocked(diag, config) else diag
                killProcess()
                logRepository.error(TAG, exitDetail)
                if (config.locked) Redactor.clearActiveLockedSecrets()
                return@withContext EngineConnectResult.Failure(exitDetail)
            }

            val sshTimeoutMs = totalBudgetMs.toInt().coerceIn(8_000, 120_000)

            sshEngine.connect(
                localHost = "127.0.0.1",
                localPort = localPort,
                config = config,
                timeoutMs = sshTimeoutMs,
                protector = protector,
                onStageChanged = { stage ->
                    onStageChanged?.invoke(stage)
                    logRepository.info(TAG, stage)
                },
            )
            val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val connectedLog = if (config.locked) {
                "dnstt + SSH tunnel established in $elapsedMs ms"
            } else {
                "dnstt + SSH tunnel established (${config.nameserver}) in $elapsedMs ms"
            }
            logRepository.info(TAG, connectedLog)
            EngineConnectResult.Success(elapsedMs)
        } catch (ce: CancellationException) {
            disconnect()
            throw ce
        } catch (e: SshConnectException) {
            val dnsttDiag = diagnoseDnsttFailure(process, recentOutput)
            disconnect()
            val rawMsg = dnsttDiag ?: (e.message ?: "SSH connection failed")
            val msg = if (config.locked) Redactor.redactForLocked(rawMsg, config) else rawMsg
            logRepository.error(TAG, msg)
            EngineConnectResult.Failure(msg)
        } catch (e: Exception) {
            val dnsttDiag = diagnoseDnsttFailure(process, recentOutput)
            disconnect()
            val rawMsg = dnsttDiag ?: (e.message ?: "Tunnel establishment failed")
            val msg = if (config.locked) Redactor.redactForLocked(rawMsg, config) else rawMsg
            logRepository.error(TAG, msg)
            EngineConnectResult.Failure(msg)
        }
    }

    /**
     * Resolves what dnstt-client will directly dial (a hostname DNS resolver
     * when transport is UDP/DoT). Note that the tunnel [config.nameserver]
     * only needs an NS delegation in real DNSTT setups and frequently has no
     * A/AAAA record of its own, so we must NOT fail if it does not resolve to
     * an IP literal.
     */
    internal fun preflightDnsCheck(config: VpnConfig): String? {
        val transport = config.dnsTransport.lowercase()
        if (transport != "doh") {
            val defaultDnsPort = if (transport == "dot") 853 else 53
            val (hostOnly, _) = Formatters.parseHostAndOptionalPort(config.host, defaultDnsPort)
            if (hostOnly.isNotBlank() &&
                !Formatters.isIpv4Literal(hostOnly) &&
                !Formatters.isIpv6Literal(hostOnly)
            ) {
                val failure = runCatching { InetAddress.getAllByName(hostOnly) }.exceptionOrNull()
                if (failure != null) {
                    return "Cannot resolve the DNS address \"$hostOnly\" (${failure.javaClass.simpleName}). " +
                        "Use an IP address such as 8.8.8.8, or check your connection."
                }
            }
        }
        return null
    }

    private fun diagnoseDnsttFailure(process: Process, recentOutput: List<String>): String? {
        val exited = !isProcessAlive(process)
        val tailLines = synchronized(recentOutput) { recentOutput.toList() }
        val combined = tailLines.joinToString(" ").lowercase()
        if (combined.contains("pubkey") || combined.contains("public key") || combined.contains("noise") || combined.contains("handshake")) {
            return "DNSTT handshake or public key verification failed: ${tailLines.lastOrNull().orEmpty()}".trim()
        }
        if (combined.contains("i/o timeout") || combined.contains("timed out") || combined.contains("no such host") || combined.contains("network is unreachable")) {
            return "DNS resolver timed out or is unreachable: ${tailLines.lastOrNull().orEmpty()}".trim()
        }
        if (exited) {
            val code = runCatching { process.exitValue() }.getOrNull()
            val tail = tailLines.lastOrNull()
            return buildString {
                append("dnstt client exited during handshake")
                if (code != null) append(" (code $code)")
                if (!tail.isNullOrBlank()) append(": $tail")
            }
        }
        return null
    }

    override fun openStream(host: String, port: Int): TunnelStream {
        return sshEngine.openStream(host, port)
    }

    override fun disconnect() {
        sshEngine.disconnect()
        killProcess()
        Redactor.clearActiveLockedSecrets()
    }

    override fun isConnected(): Boolean {
        return sshEngine.isConnected() && dnsttProcess?.let { isProcessAlive(it) } == true
    }

    private fun killProcess() {
        val p = dnsttProcess
        dnsttProcess = null
        if (p != null) {
            runCatching { p.destroy() }
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    if (!p.waitFor(400L, TimeUnit.MILLISECONDS)) {
                        p.destroyForcibly()
                    }
                } else {
                    Thread.sleep(200L)
                    if (isProcessAlive(p)) {
                        p.destroy()
                    }
                }
            }
        }
    }

    private fun isProcessAlive(process: Process): Boolean {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            process.isAlive
        } else {
            try {
                process.exitValue()
                false
            } catch (_: IllegalThreadStateException) {
                true
            }
        }
    }

    private fun allocateLocalPort(): Int? {
        return runCatching {
            ServerSocket(0).use { it.localPort }
        }.getOrNull()
    }

    companion object {
        private const val TAG = "DNSTT+SSH"
    }
}
