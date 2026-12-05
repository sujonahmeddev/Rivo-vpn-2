package app.rivo.vpn.engine.singbox

import android.content.Context
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.data.repository.LogRepository
import app.rivo.vpn.engine.EngineConnectResult
import app.rivo.vpn.engine.TunnelStream
import app.rivo.vpn.engine.VpnEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections

/**
 * VpnEngine backed by the pinned sing-box core (packaged as
 * `libsingbox-core.so` for all four ABIs by CI).
 *
 * Flow, mirroring the existing DNSTT engine so the TUN relay, kill switch,
 * per-app routing, split tunnelling and log stages stay in one place:
 *
 *  1. generate the config from the stored fields,
 *  2. start `sing-box run -c <config>`,
 *  3. wait until the core reports the outbound ready *and* can actually reach
 *     the server over SOCKS (or WireGuard, which reports readiness itself),
 *     bounded by an honest startup timeout,
 *  4. serve [openStream] through the core's loopback mixed inbound.
 */
class SingBoxEngine(
    private val context: Context,
    private val logRepository: LogRepository,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val dnsServerProvider: suspend () -> String = { "1.1.1.1" },
) : VpnEngine {

    @Volatile
    private var process: Process? = null

    @Volatile
    private var outputReaderThread: Thread? = null

    @Volatile
    private var ready = false

    @Volatile
    internal var inboundPort: Int = 0

    @Volatile
    private var readinessHost: String = ""

    @Volatile
    private var readinessPort: Int = 0

    /** Last stdout/stderr lines, for honest failure messages. */
    private val recentOutput = Collections.synchronizedList(ArrayList<String>())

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
        val startedAt = clock()
        onStageChanged?.invoke("Validating configuration")
        if (config.protocol == VpnProtocol.DNSTT || config.protocol == VpnProtocol.SSH) {
            // The message reaches Home's status card, so a locked file must not
            // be told which engine it uses - that names the protocol.
            return@withContext EngineConnectResult.Failure(
                if (config.locked) {
                    "This configuration is handled by the built-in engine"
                } else {
                    "${config.protocol.displayName} is handled by the built-in engine, not sing-box"
                }
            )
        }
        if (config.locked) Redactor.setActiveLockedConfig(config)

        val binaryResult = LibboxBinaryLocator.locate(context)
        val binary = when (binaryResult) {
            is LibboxBinaryResult.Missing -> {
                val msg = binaryResult.errorMessage
                logRepository.error(TAG, msg)
                return@withContext EngineConnectResult.Failure(msg)
            }
            is LibboxBinaryResult.Found -> binaryResult.executable
        }

        val localPort = allocateLocalPort() ?: SingBoxConfigBuilder.DEFAULT_INBOUND_PORT
        val dnsServer = runCatching { dnsServerProvider() }.getOrDefault("1.1.1.1").ifBlank { "1.1.1.1" }

        val buildResult = SingBoxConfigBuilder.build(config, localPort, dnsServer)
        val built = when (buildResult) {
            is SingBoxConfigBuilder.BuildOutcome.Failure -> {
                val msg = safeMessage(buildResult.message, config)
                logRepository.error(TAG, msg)
                if (config.locked) Redactor.clearActiveLockedSecrets()
                return@withContext EngineConnectResult.Failure(msg)
            }
            is SingBoxConfigBuilder.BuildOutcome.Success -> buildResult.result
        }

        val configFile = writeConfigFile(built.json)
        inboundPort = built.inboundPort
        readinessHost = built.readinessHost
        readinessPort = built.readinessPort

        val startupTimeoutMs = (timeoutOverrideMs ?: (config.timeout.toIntOrNull()?.times(1000) ?: 15_000))
            .coerceIn(3_000, 120_000)

        onStageChanged?.invoke(
            if (config.locked) "Starting tunnel" else "Starting ${config.protocol.displayName} tunnel",
        )

        logRepository.info(
            TAG,
            if (config.locked) {
                "Starting sing-box core for locked ${config.protocol.displayName} configuration"
            } else {
                "Starting sing-box core for ${config.protocol.displayName} → " +
                    Formatters.formatHostPort(built.readinessHost, built.readinessPort)
            },
        )

        val started = startProcess(binary, configFile, config)
        if (started == null) {
            if (config.locked) Redactor.clearActiveLockedSecrets()
            return@withContext EngineConnectResult.Failure("sing-box core could not be started")
        }

        val deadline = clock() + startupTimeoutMs
        while (clock() < deadline) {
            val p = process
            if (p == null || !isAlive(p)) {
                val code = runCatching { p?.exitValue() }.getOrNull()
                val tail = synchronized(recentOutput) { recentOutput.lastOrNull() }
                val raw = buildString {
                    append("sing-box core exited during startup")
                    if (code != null) append(" (code $code)")
                    if (!tail.isNullOrBlank()) append(": $tail")
                }
                killProcess()
                val msg = safeMessage(raw, config)
                logRepository.error(TAG, msg)
                if (config.locked) Redactor.clearActiveLockedSecrets()
                return@withContext EngineConnectResult.Failure(msg)
            }
            if (isInboundListening()) {
                val remainingMs = (deadline - clock()).coerceAtLeast(500L)
                val flowOk = if (config.protocol == VpnProtocol.WIREGUARD) {
                    !hasFatalLogLine()
                } else {
                    probeThroughInbound(built.readinessHost, built.readinessPort, remainingMs)
                }
                if (flowOk) {
                    ready = true
                    LibboxBinaryLocator.markVerified(binary)
                    val elapsed = (clock() - startedAt).coerceAtLeast(1L)
                    logRepository.info(
                        TAG,
                        if (config.locked) {
                            "sing-box tunnel established in $elapsed ms"
                        } else {
                            "sing-box tunnel established (${built.readinessHost}) in $elapsed ms"
                        },
                    )
                    if (config.locked) Redactor.clearActiveLockedSecrets()
                    return@withContext EngineConnectResult.Success(elapsed)
                }
            }
            delay(150L)
        }

        val tail = synchronized(recentOutput) { recentOutput.lastOrNull() }
        killProcess()
        val raw = buildString {
            append("sing-box core did not become ready within ${startupTimeoutMs / 1000}s")
            if (!tail.isNullOrBlank()) append(": $tail")
        }
        val msg = safeMessage(raw, config)
        logRepository.error(TAG, msg)
        if (config.locked) Redactor.clearActiveLockedSecrets()
        EngineConnectResult.Failure(msg)
    }

    private fun safeMessage(raw: String, config: VpnConfig): String =
        if (config.locked) Redactor.redactForLocked(raw, config) else raw

    private fun writeConfigFile(json: String): File {
        val dir = File(context.filesDir, "singbox").apply { mkdirs() }
        val file = File(dir, "rivo-singbox.json")
        file.writeText(json)
        return file
    }

    private fun startProcess(binary: File, configFile: File, config: VpnConfig): Unit? {
        return try {
            // A stale core from a previous session would keep the loopback port.
            killProcess()
            synchronized(recentOutput) { recentOutput.clear() }
            val pb = ProcessBuilder(binary.absolutePath, "run", "-c", configFile.absolutePath)
            pb.directory(context.filesDir)
            pb.environment()["TMPDIR"] = context.cacheDir.absolutePath
            pb.redirectErrorStream(true)
            val p = pb.start()
            process = p
            startLogPump(p, config)
            Unit
        } catch (e: Exception) {
            val raw = "Could not start the sing-box core (${e.message ?: e::class.java.simpleName})"
            logRepository.error(TAG, safeMessage(raw, config))
            killProcess()
            null
        }
    }

    private fun startLogPump(p: Process, config: VpnConfig) {
        outputReaderThread = Thread {
            runCatching {
                BufferedReader(InputStreamReader(p.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val trimmed = line?.trim().orEmpty()
                        if (trimmed.isEmpty()) continue
                        val safe = safeMessage(trimmed, config)
                        synchronized(recentOutput) {
                            if (recentOutput.size >= 12) recentOutput.removeAt(0)
                            recentOutput.add(safe)
                        }
                        logRepository.debug("sing-box", safe)
                    }
                }
            }
        }.apply {
            isDaemon = true
            name = "rivo-singbox-log"
            start()
        }
    }

    private fun isInboundListening(): Boolean {
        val port = inboundPort
        if (port !in 1..65535) return false
        return runCatching {
            Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", port), 250) }
            true
        }.getOrDefault(false)
    }

    private fun hasFatalLogLine(): Boolean = synchronized(recentOutput) {
        recentOutput.any { line ->
            val lower = line.lowercase()
            lower.contains("fatal") || lower.contains("error")
        }
    }

    /**
     * "Connected" means traffic can actually flow through the local mixed
     * inbound: open a SOCKS5 CONNECT through [inboundPort] to a reachable
     * external target (avoiding hairpinning to the server's own port, which fails
     * on UDP-only protocols such as Hysteria2/TUIC), falling back to the
     * configured endpoint for isolated/intranet servers.
     */
    internal fun probeThroughInbound(
        readinessHost: String,
        readinessPort: Int,
        timeoutBudgetMs: Long = 5_000L,
    ): Boolean {
        val socksPort = inboundPort
        if (socksPort !in 1..65535) return false
        val probeTimeoutMs = timeoutBudgetMs.coerceIn(500L, 4_000L).toInt()
        val targets = linkedSetOf(
            "1.1.1.1" to 443,
            "8.8.8.8" to 443,
        )
        if (readinessHost.isNotBlank() && readinessPort in 1..65535) {
            targets += readinessHost to readinessPort
        }
        for ((targetHost, targetPort) in targets) {
            if (runCatching { openViaSocks5(socksPort, targetHost, targetPort, probeTimeoutMs).close() }.isSuccess) {
                return true
            }
        }
        return false
    }

    /** sing-box's `mixed` inbound relays UDP, so this engine can forward it. */
    override val supportsUdp: Boolean get() = true

    /**
     * RFC 1928 UDP ASSOCIATE against the core's loopback inbound.
     *
     * A TCP control connection is held open for the lifetime of the channel (the
     * association dies when it closes), and datagrams travel over a separate UDP
     * socket to the relay address the server returned.
     */
    override fun openUdp(host: String, port: Int): VpnEngine.UdpChannel {
        if (!ready) throw IllegalStateException("sing-box core is not ready")
        val control = Socket()
        var udp: java.net.DatagramSocket? = null
        try {
            control.soTimeout = UDP_SETUP_TIMEOUT_MS
            control.tcpNoDelay = true
            control.connect(InetSocketAddress("127.0.0.1", inboundPort), UDP_SETUP_TIMEOUT_MS)
            val out = control.getOutputStream()
            val dis = DataInputStream(control.getInputStream())

            // Greeting: SOCKS5, one method, no-auth.
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()
            if (dis.readUnsignedByte() != 0x05) throw IOException("SOCKS5 UDP: bad greeting version")
            if (dis.readUnsignedByte() != 0x00) throw IOException("SOCKS5 UDP: no-auth method refused")

            // UDP ASSOCIATE with an all-zero address: the client lets the proxy
            // choose the relay address, per RFC 1928 section 7.
            out.write(byteArrayOf(0x05, 0x03, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            out.flush()
            if (dis.readUnsignedByte() != 0x05) throw IOException("SOCKS5 UDP: bad reply version")
            val rep = dis.readUnsignedByte()
            if (rep != 0x00) throw IOException("SOCKS5 UDP ASSOCIATE rejected (code $rep)")
            dis.readUnsignedByte() // reserved
            val atyp = dis.readUnsignedByte()
            val relayHost = when (atyp) {
                0x01 -> ByteArray(4).also { dis.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress }
                0x04 -> ByteArray(16).also { dis.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress }
                0x03 -> ByteArray(dis.readUnsignedByte().toInt()).also { dis.readFully(it) }
                    .toString(Charsets.US_ASCII)
                else -> throw IOException("SOCKS5 UDP: unknown relay address type $atyp")
            }
            val relayPort = dis.readUnsignedShort()

            val target = resolveUdpTarget(host, port)

            udp = java.net.DatagramSocket().apply {
                soTimeout = UDP_READ_TIMEOUT_MS
                connect(InetAddress.getByName(relayHost), relayPort)
            }
            return Socks5UdpChannel(control, udp, target)
        } catch (e: Exception) {
            runCatching { udp?.close() }
            runCatching { control.close() }
            throw e
        }
    }

    private data class UdpTarget(val address: ByteArray, val port: Int)

    /** Numeric destinations are sent as-is; hostnames are resolved once here. */
    private fun resolveUdpTarget(host: String, port: Int): UdpTarget {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        val literal = runCatching {
            if (Formatters.isIpv4Literal(clean) || Formatters.isIpv6Literal(clean)) {
                InetAddress.getByName(clean).address
            } else {
                null
            }
        }.getOrNull()
        val address = literal ?: runCatching { InetAddress.getByName(clean).address }.getOrElse {
            throw IOException("Cannot resolve UDP destination \"$host\"")
        }
        return UdpTarget(address, port)
    }

    private class Socks5UdpChannel(
        private val control: Socket,
        private val udp: java.net.DatagramSocket,
        private val target: UdpTarget,
    ) : VpnEngine.UdpChannel {
        override fun send(payload: ByteArray, offset: Int, length: Int) {
            // RSV(2) FRAG(1) ATYP(1) DST.ADDR DST.PORT DATA
            val atyp = if (target.address.size == 4) 0x01 else 0x04
            val header = ByteArray(4 + target.address.size + 2)
            header[0] = 0x00
            header[1] = 0x00
            header[2] = 0x00
            header[3] = atyp.toByte()
            System.arraycopy(target.address, 0, header, 4, target.address.size)
            header[4 + target.address.size] = ((target.port ushr 8) and 0xFF).toByte()
            header[5 + target.address.size] = (target.port and 0xFF).toByte()
            val packet = ByteArray(header.size + length)
            System.arraycopy(header, 0, packet, 0, header.size)
            System.arraycopy(payload, offset, packet, header.size, length)
            udp.send(java.net.DatagramPacket(packet, packet.size))
        }

        override fun receive(buffer: ByteArray, timeoutMs: Int): Int? {
            val scratch = ByteArray(buffer.size + 32)
            while (true) {
                udp.soTimeout = timeoutMs
                val pkt = java.net.DatagramPacket(scratch, scratch.size)
                try {
                    udp.receive(pkt)
                } catch (e: java.net.SocketTimeoutException) {
                    return null
                }
                val payload = stripHeader(scratch, pkt.offset, pkt.length) ?: continue
                val len = minOf(payload.size, buffer.size)
                System.arraycopy(payload, 0, buffer, 0, len)
                return len
            }
        }

        /**
         * Removes the SOCKS5 UDP header (RSV/FRAG/ATYP/ADDR/PORT).
         * Returns null when the frame is malformed or fragmented (FRAG != 0).
         */
        private fun stripHeader(data: ByteArray, offset: Int, length: Int): ByteArray? {
            val end = offset + length
            var i = offset
            if (end - i < 4) return null
            i += 2 // RSV
            if ((data[i++].toInt() and 0xFF) != 0) return null // fragmentation unsupported
            val atyp = data[i++].toInt() and 0xFF
            val addrLen = when (atyp) {
                0x01 -> 4
                0x04 -> 16
                0x03 -> {
                    if (i >= end) return null
                    1 + (data[i].toInt() and 0xFF)
                }
                else -> return null
            }
            i += addrLen + 2 // address + port
            if (i >= end) return null
            return data.copyOfRange(i, end)
        }

        override fun close() {
            runCatching { udp.close() }
            runCatching { control.close() }
        }
    }

    override fun openStream(host: String, port: Int): TunnelStream {
        if (!ready) throw IllegalStateException("sing-box core is not ready")
        return openViaSocks5(inboundPort, host, port, 20_000)
    }

    private fun openViaSocks5(
        socksPort: Int,
        targetHost: String,
        targetPort: Int,
        ioTimeoutMs: Int = 20_000,
    ): TunnelStream {
        val sock = Socket()
        try {
            sock.soTimeout = ioTimeoutMs
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress("127.0.0.1", socksPort), ioTimeoutMs.coerceAtMost(5_000))

            val out = sock.getOutputStream()
            val dis = DataInputStream(sock.getInputStream())

            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()
            val ver = dis.readUnsignedByte()
            val method = dis.readUnsignedByte()
            if (ver != 0x05) throw IOException("SOCKS5 greeting rejected (ver=$ver)")
            if (method != 0x00) throw IOException("SOCKS5 authentication method $method is not supported")

            val parsedIp = runCatching {
                val clean = targetHost.trim().removePrefix("[").removeSuffix("]")
                if (Formatters.isIpv4Literal(clean) || Formatters.isIpv6Literal(clean)) {
                    InetAddress.getByName(clean)
                } else {
                    null
                }
            }.getOrNull()

            val request = if (parsedIp != null) {
                val addr = parsedIp.address
                val atyp = if (addr.size == 4) 0x01 else 0x04
                ByteArray(6 + addr.size).apply {
                    this[0] = 0x05
                    this[1] = 0x01
                    this[2] = 0x00
                    this[3] = atyp.toByte()
                    System.arraycopy(addr, 0, this, 4, addr.size)
                    this[4 + addr.size] = ((targetPort ushr 8) and 0xFF).toByte()
                    this[5 + addr.size] = (targetPort and 0xFF).toByte()
                }
            } else {
                val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
                require(hostBytes.size in 1..255) { "Invalid target host length" }
                ByteArray(7 + hostBytes.size).apply {
                    this[0] = 0x05
                    this[1] = 0x01
                    this[2] = 0x00
                    this[3] = 0x03
                    this[4] = hostBytes.size.toByte()
                    System.arraycopy(hostBytes, 0, this, 5, hostBytes.size)
                    this[5 + hostBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
                    this[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
                }
            }
            out.write(request)
            out.flush()

            val repVer = dis.readUnsignedByte()
            val repCode = dis.readUnsignedByte()
            dis.readUnsignedByte()
            when (val atyp = dis.readUnsignedByte()) {
                0x01 -> dis.readFully(ByteArray(4))
                0x04 -> dis.readFully(ByteArray(16))
                0x03 -> dis.readFully(ByteArray(dis.readUnsignedByte()))
                else -> throw IOException("Unsupported SOCKS5 reply address type $atyp")
            }
            dis.readFully(ByteArray(2))
            if (repVer != 0x05 || repCode != 0x00) {
                throw IOException("SOCKS5 connect through the core failed (reply=$repCode)")
            }

            sock.soTimeout = 0
            return TunnelStream(
                input = sock.getInputStream(),
                output = out,
                closeable = Closeable { runCatching { sock.close() } },
            )
        } catch (e: Exception) {
            runCatching { sock.close() }
            throw e
        }
    }

    override fun disconnect() {
        ready = false
        killProcess()
        Redactor.clearActiveLockedSecrets()
    }

    override fun isConnected(): Boolean {
        val p = process ?: return false
        return ready && isAlive(p)
    }

    private fun killProcess() {
        ready = false
        val p = process
        process = null
        if (p != null) {
            runCatching { p.destroy() }
            runCatching {
                // Process.waitFor(timeout) and destroyForcibly() are API 26+,
                // but this app supports Android 6: poll exitValue() instead and
                // fall back to destroy() (already called) on the same grace
                // period the DNSTT engine uses.
                val deadline = System.currentTimeMillis() + PROCESS_STOP_GRACE_MS
                var exited = false
                while (System.currentTimeMillis() < deadline) {
                    try {
                        p.exitValue()
                        exited = true
                        break
                    } catch (_: IllegalThreadStateException) {
                        try {
                            Thread.sleep(50L)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        }
                    }
                }
                if (!exited) {
                    runCatching { p.destroy() }
                }
            }
        }
    }

    private fun isAlive(p: Process): Boolean = runCatching {
        // Process.isAlive is API 26+; exitValue() throws while still running.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            p.isAlive
        } else {
            try {
                p.exitValue()
                false
            } catch (_: IllegalThreadStateException) {
                true
            }
        }
    }.getOrDefault(true)

    private fun allocateLocalPort(): Int? = runCatching { ServerSocket(0).use { it.localPort } }.getOrNull()

    /** Exposed for diagnostics/tests. */
    fun lastStartupLogLines(): List<String> = synchronized(recentOutput) { recentOutput.toList() }

    companion object {
        private const val TAG = "sing-box"

        /** Grace period before a stuck core is force-destroyed (API 23 safe). */
        private const val PROCESS_STOP_GRACE_MS = 400L

        /** How long the UDP ASSOCIATE control connection may take to set up. */
        private const val UDP_SETUP_TIMEOUT_MS = 10_000

        /** Fallback read timeout for a datagram when the caller passes 0. */
        private const val UDP_READ_TIMEOUT_MS = 2_000

        /** Protocols that must be routed through this engine. */
        fun handles(protocol: VpnProtocol): Boolean = protocol.usesSingBox
    }
}
