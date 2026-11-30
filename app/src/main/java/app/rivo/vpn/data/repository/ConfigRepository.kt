package app.rivo.vpn.data.repository

import app.rivo.vpn.core.model.ConfigCollection
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.CredentialCipher
import app.rivo.vpn.data.db.CollectionDao
import app.rivo.vpn.data.db.ConfigCollectionEntity
import app.rivo.vpn.data.db.ConfigDao
import app.rivo.vpn.data.db.VpnConfigEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

data class ImportOutcome(
    val imported: List<VpnConfig>,
    val skippedDuplicates: Int,
)

class ConfigRepository(
    private val configDao: ConfigDao,
    private val collectionDao: CollectionDao,
    private val cipher: CredentialCipher,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val configsFlow: Flow<List<VpnConfig>> = configDao.observeAll().map { entities ->
        entities.mapNotNull { toDomainOrNull(it) }
    }

    val collectionsFlow: Flow<List<ConfigCollection>> = collectionDao.observeAll().map { entities ->
        entities.map { ConfigCollection(id = it.id, name = it.name, colorHex = it.colorHex, createdAt = it.createdAt) }
    }

    suspend fun getAllConfigsOnce(): List<VpnConfig> {
        return configDao.getAllOnce().mapNotNull { toDomainOrNull(it) }
    }

    suspend fun getConfigById(id: String): VpnConfig? {
        return configDao.getById(id)?.let { toDomainOrNull(it) }
    }

    suspend fun getSelectedOrLatestConfig(activeConfigId: String?): VpnConfig? {
        val all = getAllConfigsOnce()
        if (all.isEmpty()) return null
        if (!activeConfigId.isNullOrBlank()) {
            all.firstOrNull { it.id == activeConfigId }?.let { return it }
        }
        return all.maxByOrNull { it.updatedAt }
    }

    suspend fun saveConfig(config: VpnConfig) {
        configDao.upsert(toEntity(config.copy(protocol = VpnProtocol.DNSTT)))
    }

    suspend fun renameConfig(id: String, newName: String) {
        val existing = configDao.getById(id) ?: return
        if (existing.locked) return
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        configDao.rename(id, trimmed, System.currentTimeMillis())
    }

    suspend fun duplicateConfig(config: VpnConfig): VpnConfig {
        if (config.locked) return config
        val now = System.currentTimeMillis()
        val copy = config.copy(
            id = UUID.randomUUID().toString(),
            name = "${config.name} (copy)",
            createdAt = now,
            updatedAt = now,
            lastConnectedAt = null,
            connectCount = 0,
        )
        saveConfig(copy)
        return copy
    }

    suspend fun setFavorite(id: String, favorite: Boolean) {
        configDao.setFavorite(id, favorite, System.currentTimeMillis())
    }

    suspend fun deleteConfig(id: String) {
        configDao.deleteById(id)
    }

    suspend fun deleteConfigs(ids: List<String>) {
        if (ids.isEmpty()) return
        configDao.deleteByIds(ids)
    }

    suspend fun moveToCollection(configIds: List<String>, collectionId: String?) {
        if (configIds.isEmpty()) return
        configDao.setCollectionForIds(configIds, collectionId, System.currentTimeMillis())
    }

    suspend fun recordConnection(id: String, timestamp: Long = System.currentTimeMillis()) {
        configDao.recordConnection(id, timestamp)
    }

    suspend fun importConfigs(incoming: List<VpnConfig>): ImportOutcome {
        val existing = getAllConfigsOnce()
        val result = deduplicateForImport(existing, incoming)
        if (result.imported.isNotEmpty()) {
            configDao.upsertAll(result.imported.map { toEntity(it) })
        }
        return result
    }

    suspend fun createCollection(name: String, colorHex: String): ConfigCollection {
        val collection = ConfigCollection(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            colorHex = colorHex,
            createdAt = System.currentTimeMillis(),
        )
        collectionDao.upsert(
            ConfigCollectionEntity(
                id = collection.id,
                name = collection.name,
                colorHex = collection.colorHex,
                createdAt = collection.createdAt,
            )
        )
        return collection
    }

    suspend fun renameCollection(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        collectionDao.rename(id, trimmed)
    }

    suspend fun deleteCollection(id: String) {
        configDao.clearCollectionId(id)
        collectionDao.deleteById(id)
    }

    suspend fun getCollectionById(id: String): ConfigCollection? {
        return collectionDao.getById(id)?.let {
            ConfigCollection(it.id, it.name, it.colorHex, it.createdAt)
        }
    }

    private fun toEntity(config: VpnConfig): VpnConfigEntity {
        val extrasJson = json.encodeToString(config.extras)
        val defaultPort = if (config.dnsTransport.equals("dot", ignoreCase = true)) 853 else 53
        val effectivePort = app.rivo.vpn.core.model.Formatters
            .parseHostAndOptionalPort(config.host, defaultPort)
            .second
            ?.takeIf { it in 1..65535 }
            ?: config.port.takeIf { it in 1..65535 }
            ?: defaultPort
        return VpnConfigEntity(
            id = config.id,
            name = config.name,
            protocol = VpnProtocol.DNSTT.name,
            host = config.host,
            port = effectivePort,
            username = config.username,
            secretCipher = cipher.encrypt(config.password),
            extrasCipher = cipher.encrypt(extrasJson),
            createdAt = config.createdAt,
            updatedAt = config.updatedAt,
            expiresAt = config.expiresAt,
            favorite = config.favorite,
            comment = config.comment,
            collectionId = config.collectionId,
            lastConnectedAt = config.lastConnectedAt,
            connectCount = config.connectCount,
            locked = config.locked,
            sourceMessage = config.sourceMessage,
            sourceLink = config.sourceLink,
        )
    }

    private fun toDomainOrNull(entity: VpnConfigEntity): VpnConfig? {
        // Legacy rows with any other protocol name are dropped on load, never relabelled.
        val protocol = VpnProtocol.fromStored(entity.protocol) ?: return null
        val password = cipher.decrypt(entity.secretCipher)
        val extrasRaw = cipher.decrypt(entity.extrasCipher)
        val extras = if (extrasRaw.isBlank()) {
            emptyMap()
        } else {
            runCatching { json.decodeFromString<Map<String, String>>(extrasRaw) }.getOrDefault(emptyMap())
        }
        return VpnConfig(
            id = entity.id,
            name = entity.name,
            protocol = protocol,
            host = entity.host,
            port = entity.port,
            username = entity.username,
            password = password,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
            expiresAt = entity.expiresAt,
            favorite = entity.favorite,
            comment = entity.comment,
            collectionId = entity.collectionId,
            extras = extras,
            lastConnectedAt = entity.lastConnectedAt,
            connectCount = entity.connectCount,
            locked = entity.locked,
            sourceMessage = entity.sourceMessage,
            sourceLink = entity.sourceLink,
        )
    }

    companion object {
        fun deduplicateForImport(
            existing: List<VpnConfig>,
            incoming: List<VpnConfig>,
        ): ImportOutcome {
            val accepted = mutableListOf<VpnConfig>()
            var skipped = 0
            val seen = existing.toMutableList()
            for (candidate in incoming) {
                if (candidate.protocol != VpnProtocol.DNSTT) continue
                val isDup = seen.any { VpnConfig.isDuplicate(it, candidate) }
                if (isDup) {
                    skipped++
                } else {
                    val effectivePort = candidate.port.takeIf { it in 1..65535 } ?: 53
                    val normalized = candidate.copy(protocol = VpnProtocol.DNSTT, port = effectivePort)
                    accepted += normalized
                    seen += normalized
                }
            }
            return ImportOutcome(imported = accepted, skippedDuplicates = skipped)
        }
    }
}
