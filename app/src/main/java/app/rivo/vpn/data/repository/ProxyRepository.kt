package app.rivo.vpn.data.repository

import app.rivo.vpn.core.model.ProxyConfig
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.CredentialCipher
import app.rivo.vpn.data.db.ProxyDao
import app.rivo.vpn.data.db.ProxyEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Persistence for saved upstream proxies (the SSH Proxy Manager).
 *
 * Proxy credentials are as sensitive as SSH passwords, so the password column
 * is always ciphered with the same device-backed credential cipher that
 * protects configs (Keystore where available, legacy scheme otherwise). The
 * ciphered form is what reaches disk; plaintext exists only in memory, and is
 * never logged — [ProxyConfig.toString] redacts it and this class logs
 * counts, never contents.
 */
class ProxyRepository(
    private val proxyDao: ProxyDao,
    private val cipher: CredentialCipher,
) {
    val proxiesFlow: Flow<List<ProxyConfig>> = proxyDao.observeAll().map { entities ->
        entities.mapNotNull { toDomainOrNull(it) }
    }

    suspend fun getById(id: String): ProxyConfig? =
        proxyDao.getById(id)?.let { toDomainOrNull(it) }

    suspend fun getAllOnce(): List<ProxyConfig> =
        proxyDao.getAllOnce().mapNotNull { toDomainOrNull(it) }

    /** Proxies referenced (by id) by the given configs — used for export. */
    suspend fun referencedProxies(configs: List<VpnConfig>): List<ProxyConfig> {
        val referenced = configs
            .filter { it.protocol == VpnProtocol.SSH }
            .mapNotNull { it.protocolData[VpnConfig.KEY_SSH_PROXY_ID]?.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (referenced.isEmpty()) return emptyList()
        return referenced.mapNotNull { getById(it) }
    }

    suspend fun save(proxy: ProxyConfig) {
        require(proxy.type.lowercase() in app.rivo.vpn.core.model.ProxyTypes.VALID) {
            "Proxy type must be http, socks4 or socks5"
        }
        require(proxy.address.isNotBlank()) { "Proxy address must not be empty" }
        require(proxy.port in 1..65535) { "Proxy port must be 1-65535" }
        proxyDao.upsert(toEntity(proxy))
    }

    suspend fun delete(id: String) {
        proxyDao.deleteById(id)
    }

    /**
     * Merge proxies carried inside a `.rivo` file into the local store.
     *
     * Identity is content, not the id the file used: if the file's proxy
     * fingerprint already exists locally it is reused, so importing several
     * files that happened to embed the same proxy does not accumulate
     * duplicates. Returns a map of file-side id → local id so the caller can
     * rewrite the imported configs' `sshProxyId` references.
     */
    suspend fun importProxies(incoming: List<ProxyConfig>): Map<String, String> {
        if (incoming.isEmpty()) return emptyMap()
        val existing = getAllOnce()
        val byFingerprint = existing.associateBy { it.fingerprint() }.toMutableMap()
        val idMap = LinkedHashMap<String, String>(incoming.size)
        val now = System.currentTimeMillis()
        for (proxy in incoming) {
            // Pre-validate instead of trusting require() inside save(): a single
            // malformed proxy in a hand-made file must not abort the whole
            // import. Invalid proxies are skipped; their ids are absent from
            // the map, so configs referencing them get the honest
            // "select another proxy" fallback.
            if (proxy.type.lowercase() !in app.rivo.vpn.core.model.ProxyTypes.VALID) continue
            if (proxy.address.isBlank()) continue
            if (proxy.port !in 1..65535) continue
            val fingerprint = proxy.fingerprint()
            val match = byFingerprint[fingerprint]
            if (match != null) {
                idMap[proxy.id] = match.id
                continue
            }
            val created = proxy.copy(
                id = java.util.UUID.randomUUID().toString(),
                createdAt = proxy.createdAt.takeIf { it > 0 } ?: now,
                updatedAt = now,
            )
            save(created)
            byFingerprint[fingerprint] = created
            idMap[proxy.id] = created.id
        }
        return idMap
    }

    private fun toEntity(proxy: ProxyConfig): ProxyEntity = ProxyEntity(
        id = proxy.id,
        name = proxy.name.trim().ifBlank { proxy.address.trim() },
        type = proxy.type.lowercase(),
        address = proxy.address.trim(),
        port = proxy.port,
        username = proxy.username.trim(),
        passwordCipher = proxy.password
            .takeIf { it.isNotEmpty() }
            ?.let { cipher.encrypt(it) },
        createdAt = proxy.createdAt,
        updatedAt = System.currentTimeMillis(),
    )

    private fun toDomainOrNull(entity: ProxyEntity): ProxyConfig? {
        val storedPassword = entity.passwordCipher
        val password = if (storedPassword.isNullOrEmpty()) {
            ""
        } else {
            // A corrupt/undecryptable row must not take the whole list down;
            // it is skipped instead. (An empty password is stored as absent,
            // so an empty decrypt means failure.)
            cipher.decrypt(storedPassword).takeIf { it.isNotEmpty() } ?: return null
        }
        return ProxyConfig(
            id = entity.id,
            name = entity.name,
            type = entity.type,
            address = entity.address,
            port = entity.port,
            username = entity.username,
            password = password,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
        )
    }
}

/**
 * Rewrites SSH configs that point at proxies renumbered during import.
 *
 * A reference that cannot be resolved locally (the file said a proxy existed
 * but did not include it, or a hand-edited file) is dropped rather than left
 * dangling; the SSH editor then asks the user to pick a proxy, which is the
 * honest outcome.
 */
object SshProxyImportMapping {
    fun rewriteProxyReferences(
        configs: List<VpnConfig>,
        idMap: Map<String, String>,
    ): List<VpnConfig> {
        if (idMap.isEmpty()) {
            // Even an empty map may still need dangling ids stripped.
            return configs.map { cfg ->
                val current = cfg.protocolData[VpnConfig.KEY_SSH_PROXY_ID]?.trim().orEmpty()
                if (current.isEmpty()) cfg else cfg.copy(protocolData = cfg.protocolData - VpnConfig.KEY_SSH_PROXY_ID)
            }
        }
        return configs.map { cfg ->
            val current = cfg.protocolData[VpnConfig.KEY_SSH_PROXY_ID]?.trim().orEmpty()
            if (current.isEmpty()) {
                cfg
            } else {
                val mapped = idMap[current]
                if (mapped != null) {
                    cfg.copy(protocolData = cfg.protocolData + (VpnConfig.KEY_SSH_PROXY_ID to mapped))
                } else {
                    cfg.copy(protocolData = cfg.protocolData - VpnConfig.KEY_SSH_PROXY_ID)
                }
            }
        }
    }
}
