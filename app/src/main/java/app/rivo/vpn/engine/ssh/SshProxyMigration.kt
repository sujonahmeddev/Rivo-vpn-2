package app.rivo.vpn.engine.ssh

import app.rivo.vpn.core.model.ProxyConfig
import app.rivo.vpn.core.model.ProxyTypes
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.data.repository.ConfigRepository
import app.rivo.vpn.data.repository.ProxyRepository
import java.util.UUID

/**
 * Moves inline SSH proxy values (the 1.1.26 shape, written before the Proxy
 * Manager existed) onto saved proxy records.
 *
 * Idempotent and safe to run on every app start: a config only qualifies when
 * it is SSH, carries an inline `sshProxyHost` and has no `sshProxyId`. Every
 * qualifying config gets its inline credentials moved to a proxy record (an
 * identical one is reused by fingerprint) and its own copy cleared of them.
 *
 * Failures are all-or-nothing per config, and never destructive to configs
 * that do not qualify: a config whose move throws keeps its original values.
 */
object SshProxyMigration {

    private val LEGACY_KEYS = listOf(
        VpnConfig.KEY_SSH_PROXY_HOST,
        VpnConfig.KEY_SSH_PROXY_PORT,
        VpnConfig.KEY_SSH_PROXY_USERNAME,
        VpnConfig.KEY_SSH_PROXY_PASSWORD,
    )

    suspend fun migrateInlineProxies(
        configRepository: ConfigRepository,
        proxyRepository: ProxyRepository,
    ): Int {
        val candidates = configRepository.getAllConfigsOnce().filter { config ->
            config.protocol == VpnProtocol.SSH &&
                // Locked files are never touched: their proxy credentials must
                // not move into the visible Proxy Manager — the lock exists
                // precisely so those values stay sealed.
                !config.locked &&
                config.protocolData[VpnConfig.KEY_SSH_PROXY_ID]?.trim().orEmpty().isEmpty() &&
                config.protocolData[VpnConfig.KEY_SSH_PROXY_TYPE]
                    ?.trim()?.lowercase() in setOf(ProxyTypes.HTTP, ProxyTypes.SOCKS4, ProxyTypes.SOCKS5) &&
                config.protocolData[VpnConfig.KEY_SSH_PROXY_HOST]?.trim().orEmpty().isNotEmpty()
        }
        if (candidates.isEmpty()) return 0

        var migrated = 0
        val existingByFingerprint = proxyRepository.getAllOnce()
            .associateBy { it.fingerprint() }
            .toMutableMap()
        for (config in candidates) {
            val migratedOk = runCatching {
                val inlineHost = config.protocolData[VpnConfig.KEY_SSH_PROXY_HOST].orEmpty().trim()
                val type = config.protocolData[VpnConfig.KEY_SSH_PROXY_TYPE].orEmpty().trim().lowercase()
                val port = config.protocolData[VpnConfig.KEY_SSH_PROXY_PORT]
                    ?.trim()?.toIntOrNull()
                    ?.takeIf { it in 1..65535 }
                    ?: return@runCatching false
                val username = config.protocolData[VpnConfig.KEY_SSH_PROXY_USERNAME].orEmpty()
                val password = config.protocolData[VpnConfig.KEY_SSH_PROXY_PASSWORD].orEmpty()

                val provisional = ProxyConfig(
                    id = "",
                    name = "${ProxyTypes.labelFor(type)} proxy ($inlineHost:$port)",
                    type = type,
                    address = inlineHost,
                    port = port,
                    username = username.trim(),
                    password = password,
                )
                val fingerprint = provisional.fingerprint()
                val proxy = existingByFingerprint[fingerprint] ?: ProxyConfig(
                    id = UUID.randomUUID().toString(),
                    name = provisional.name,
                    type = type,
                    address = inlineHost,
                    port = port,
                    username = provisional.username,
                    password = provisional.password,
                ).also {
                    proxyRepository.save(it)
                    existingByFingerprint[fingerprint] = it
                }

                val cleaned = config.copy(
                    protocolData = config.protocolData - LEGACY_KEYS.toSet() +
                        (VpnConfig.KEY_SSH_PROXY_ID to proxy.id),
                    updatedAt = System.currentTimeMillis(),
                )
                configRepository.saveConfig(cleaned)
                true
            }
            if (migratedOk.getOrDefault(false)) migrated++
        }
        return migrated
    }
}
