package app.rivo.vpn.engine.ssh

import android.content.Context
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.data.repository.LogRepository
import app.rivo.vpn.engine.EngineConnectResult
import app.rivo.vpn.engine.SshConnectStage
import app.rivo.vpn.engine.TunnelStream
import app.rivo.vpn.engine.VpnEngine
import app.rivo.vpn.engine.dnstt.SshConnectException
import app.rivo.vpn.engine.dnstt.SshHostKeyStore
import app.rivo.vpn.engine.dnstt.SshTunnelEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Socket

/**
 * Plain SSH tunnel.
 *
 * This reuses the SSH half of the existing DNSTT + SSH engine verbatim
 * ([SshTunnelEngine]: JSch session, TOFU host-key store, local SOCKS5
 * forwarder, per-connection TCP streams) and only omits the DNSTT hop, which
 * is what makes it a distinct protocol instead of a second implementation.
 */
class SshOnlyEngine(
    context: Context,
    private val logRepository: LogRepository,
) : VpnEngine {

    /**
     * This tunnel carries a single TCP byte stream, so it cannot express UDP.
     * Left false on purpose: the relay then answers non-DNS UDP with ICMP
     * port-unreachable instead of silently dropping it, and the UI can say so.
     */
    override val supportsUdp: Boolean get() = false

    private val sshEngine = SshTunnelEngine(SshHostKeyStore(context.filesDir))

    /**
     * For a plain SSH config the configured host/port *is* the SSH server, so
     * the engine targets it directly (the DNSTT engine targets 127.0.0.1 and
     * relies on dnstt-client for the hop).
     */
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
        val startedAt = System.currentTimeMillis()
        if (config.protocol != VpnProtocol.SSH) {
            return@withContext EngineConnectResult.Failure(
                if (config.locked) {
                    "This configuration is not handled by the SSH engine"
                } else {
                    "The SSH engine only handles SSH configurations (got ${config.protocol.displayName})"
                }
            )
        }
        if (config.locked) Redactor.setActiveLockedConfig(config)

        onStageChanged?.invoke(SshConnectStage.VALIDATING.userText)
        val errors = SshOnlyValidator.validate(config)
        if (errors.isNotEmpty()) {
            val raw = errors.joinToString("; ")
            val msg = if (config.locked) Redactor.redactForLocked(raw, config) else raw
            if (config.locked) Redactor.clearActiveLockedSecrets()
            return@withContext EngineConnectResult.Failure(msg, SshConnectStage.VALIDATING)
        }

        val (host, port) = resolveHostPort(config)
        val timeoutSec = config.timeout.toIntOrNull() ?: 15
        val timeoutMs = timeoutOverrideMs ?: (timeoutSec * 1000).coerceIn(3_000, 120_000)

        logRepository.info(
            TAG,
            if (config.locked) {
                "Starting SSH session to locked server"
            } else {
                "Starting SSH session to ${Formatters.formatHostPort(host, port)}"
            },
        )

        try {
            sshEngine.connect(
                localHost = host,
                localPort = port,
                config = config,
                timeoutMs = timeoutMs,
                protector = protector,
                onStageChanged = { stage ->
                    onStageChanged?.invoke(stage.userText)
                    logRepository.info(TAG, stage.userText)
                },
            )
            val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
            logRepository.info(
                TAG,
                if (config.locked) {
                    "SSH tunnel established in $elapsed ms"
                } else {
                    "SSH tunnel established to ${Formatters.formatHostPort(host, port)} in $elapsed ms"
                },
            )
            if (config.locked) Redactor.clearActiveLockedSecrets()
            EngineConnectResult.Success(elapsed)
        } catch (ce: CancellationException) {
            disconnect()
            throw ce
        } catch (e: SshConnectException) {
            disconnect()
            val raw = e.message ?: "SSH connection failed"
            val msg = if (config.locked) Redactor.redactForLocked(raw, config) else raw
            logRepository.error(TAG, "Failed at ${e.stage?.id ?: "unknown"}: $msg")
            EngineConnectResult.Failure(msg, e.stage)
        } catch (e: Exception) {
            disconnect()
            val raw = "SSH connection failed: ${e.message ?: e::class.java.simpleName}"
            val msg = if (config.locked) Redactor.redactForLocked(raw, config) else raw
            logRepository.error(TAG, msg)
            EngineConnectResult.Failure(msg)
        }
    }

    override fun openStream(host: String, port: Int): TunnelStream = sshEngine.openStream(host, port)

    override fun disconnect() {
        sshEngine.disconnect()
        Redactor.clearActiveLockedSecrets()
    }

    override fun isConnected(): Boolean = sshEngine.isConnected()

    fun resolveHostPort(config: VpnConfig): Pair<String, Int> {
        val (host, parsed) = Formatters.parseHostAndOptionalPort(config.host, config.port)
        // Explicit `sshPort` extras win (e.g. a config imported from an
        // SSH-flavoured .rivo), then a port embedded in the host field
        // (`host:2222`), then the server port stored for this config.
        val explicit = config.extras[VpnConfig.EXTRA_SSH_PORT]?.trim()?.toIntOrNull()
        val embedded = if (parsed != null && parsed != config.port &&
            config.host.trim().removePrefix("[").contains(":")
        ) {
            parsed
        } else {
            null
        }
        val port = explicit?.takeIf { it in 1..65535 }
            ?: embedded?.takeIf { it in 1..65535 }
            ?: config.port.takeIf { it in 1..65535 }
            ?: 22
        return host.ifBlank { config.host } to port
    }

    companion object {
        private const val TAG = "SSH"
    }
}
