package app.rivo.vpn.engine.ssh

import app.rivo.vpn.core.model.ProxyConfig
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.ssh.transport.SshProxyType
import app.rivo.vpn.engine.ssh.transport.SshTransportSettings

/**
 * Merges the saved proxy an SSH configuration points at into the config the
 * engine will connect with.
 *
 * The engine (and everything it does — host key, auth, forwarding) must not
 * need to know that proxies are stored separately, so resolution happens once,
 * at the boundary, and produces an ordinary inline SSH config in memory. That
 * copy is never persisted.
 *
 * Three input shapes, all supported:
 *  1. `sshProxyId` set → the proxy record is required. If it is missing (the
 *     user deleted it) or of a different type than the SSH config expects, the
 *     connection is refused with a specific message.
 *  2. `sshProxyId` empty, inline `sshProxyHost` set → legacy 1.1.26 config,
 *     passed through unchanged.
 *  3. `sshProxyId` empty, no inline host → no proxy configured.
 */
object SshProxyResolver {

    sealed interface Result {
        /** Config ready for the engine. */
        data class Resolved(val config: VpnConfig) : Result

        /** Connect must not start; the message is safe to show. */
        data class Unresolvable(val message: String) : Result

        /** No upstream proxy is configured; nothing to merge. */
        data object NoProxy : Result
    }

    suspend fun resolve(
        config: VpnConfig,
        loadProxy: suspend (id: String) -> ProxyConfig?,
    ): Result {
        if (config.protocol != VpnProtocol.SSH) return Result.NoProxy
        val settings = SshTransportSettings.from(config)
        if (settings.proxyType == SshProxyType.NONE) return Result.NoProxy

        val id = settings.proxyId.trim()
        if (id.isEmpty()) {
            // Legacy inline shape: nothing to resolve.
            if (settings.proxyHost.isBlank()) {
                return Result.Unresolvable(
                    "No upstream proxy is configured for this SSH tunnel — " +
                        "open the SSH configuration and select one in the Proxy Manager",
                )
            }
            return Result.Resolved(config)
        }

        val proxy = loadProxy(id)
            ?: return Result.Unresolvable(
                "The proxy selected for this SSH configuration no longer exists. " +
                    "Open the SSH configuration and select another proxy",
            )

        val want = settings.proxyType
        val actual = SshProxyType.from(proxy.type)
        if (actual != want) {
            return Result.Unresolvable(
                "The selected proxy is a ${proxy.type.uppercase()} proxy, but this SSH configuration " +
                    "expects ${want.name} — select a matching proxy in the Proxy Manager",
            )
        }

        val merged = config.copy(
            protocolData = config.protocolData + mapOf(
                VpnConfig.KEY_SSH_PROXY_HOST to proxy.address,
                VpnConfig.KEY_SSH_PROXY_PORT to proxy.port.toString(),
                VpnConfig.KEY_SSH_PROXY_USERNAME to proxy.username,
                VpnConfig.KEY_SSH_PROXY_PASSWORD to proxy.password,
            ),
        )
        return Result.Resolved(merged)
    }
}
