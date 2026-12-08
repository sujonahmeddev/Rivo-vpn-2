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
    /**
     * Duplicates whose notice/link was refreshed from the imported file.
     * Credentials are never touched on a duplicate — only the sender's message
     * and channel link, which is the whole reason the file was shared.
     */
    val updatedNotice: Int = 0,
)

/**
 * Result of moving stored credentials onto the Keystore-backed key.
 */
sealed class CredentialMigration {
    data class Migrated(val count: Int) : CredentialMigration()
    data object NothingToDo : CredentialMigration()

    /** Device cannot use the Keystore (API 21/22); legacy scheme stays. */
    data object NotSupported : CredentialMigration()

    /** Something could not be decrypted — the database was left untouched. */
    data object Aborted : CredentialMigration()
}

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
        // The protocol is part of the config's identity now; it is stored as
        // typed, never re-labelled. DNSTT configs keep their exact old shape.
        configDao.upsert(toEntity(config))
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
        val toWrite = result.imported.associateBy { it.id }.toMutableMap()
        val updatedIds = mutableSetOf<String>()

        // A duplicate used to be dropped whole, which silently threw away the
        // sender's message and channel link: re-importing a file you already had
        // showed nothing at all. Refresh only those two fields, and only when the
        // file actually carries them. Everything else — host, port, credentials,
        // protocol, locked, expiry — stays exactly as stored.
        for (candidate in incoming) {
            val notice = candidate.sourceMessage?.trim()?.takeIf { it.isNotEmpty() }
            val link = candidate.sourceLink?.trim()?.takeIf { it.isNotEmpty() }
            val label = candidate.sourceLinkLabel?.trim()?.takeIf { it.isNotEmpty() }
            // Refresh carries the structured document too, so an updated file
            // replaces the stored formatting instead of stranding it.
            val rich = candidate.sourceMessageRich?.takeIf { it.isNotBlank() }
            if (notice == null && link == null && rich == null) continue

            val fresh = toWrite.values.firstOrNull { VpnConfig.isDuplicate(it, candidate) }
            if (fresh != null) {
                toWrite[fresh.id] = fresh.copy(
                    sourceMessage = notice ?: fresh.sourceMessage,
                    sourceLink = link ?: fresh.sourceLink,
                    sourceLinkLabel = label ?: fresh.sourceLinkLabel,
                    sourceMessageRich = rich ?: fresh.sourceMessageRich,
                )
                continue
            }

            val stored = existing.firstOrNull { VpnConfig.isDuplicate(it, candidate) } ?: continue
            if (stored.sourceMessage == notice && stored.sourceLink == link &&
                stored.sourceMessageRich == rich
            ) {
                continue
            }
            toWrite[stored.id] = stored.copy(
                sourceMessage = notice ?: stored.sourceMessage,
                sourceLink = link ?: stored.sourceLink,
                sourceLinkLabel = label ?: stored.sourceLinkLabel,
                sourceMessageRich = rich ?: stored.sourceMessageRich,
            )
            updatedIds += stored.id
        }

        if (toWrite.isNotEmpty()) {
            configDao.upsertAll(toWrite.values.map { toEntity(it) })
        }
        return result.copy(
            imported = result.imported.map { toWrite[it.id] ?: it },
            updatedNotice = updatedIds.size,
        )
    }

    /**
     * Rewrites every stored credential with the Keystore-backed key.
     *
     * Runs once, at app start, after the Keystore half of the key exists. It is
     * all-or-nothing: every row is decrypted and re-encrypted in memory first,
     * and if a single value cannot be read the database is left untouched, so a
     * half-migrated state can never happen. Until this completes, credentials
     * stay readable through the legacy path.
     */
    suspend fun migrateCredentialsToKeystore(): CredentialMigration {
        if (!cipher.canMigrate()) return CredentialMigration.NotSupported
        val entities = configDao.getAllOnce()
        if (entities.isEmpty()) return CredentialMigration.NothingToDo
        val pending = entities.any { entity ->
            cipher.needsMigration(entity.secretCipher) ||
                cipher.needsMigration(entity.extrasCipher) ||
                entity.protocolDataCipher?.let { cipher.needsMigration(it) } == true
        }
        if (!pending) return CredentialMigration.NothingToDo

        // Decrypt everything before writing anything.
        val decrypted = ArrayList<VpnConfig>(entities.size)
        for (entity in entities) {
            val domain = toDomainOrNull(entity) ?: return CredentialMigration.Aborted
            val lostSecret = entity.secretCipher.isNotEmpty() && domain.password.isEmpty()
            val lostExtras = entity.extrasCipher.isNotEmpty() && domain.extras.isEmpty()
            if (lostSecret || lostExtras) return CredentialMigration.Aborted
            decrypted += domain
        }
        configDao.upsertAll(decrypted.map { toEntity(it) })
        return CredentialMigration.Migrated(decrypted.size)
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
        // DNSTT keeps the historical host-embedded-port resolution (udp 53 /
        // dot 853). Every other protocol stores the port the user typed.
        val effectivePort = if (config.protocol == VpnProtocol.DNSTT) {
            val defaultPort = if (config.dnsTransport.equals("dot", ignoreCase = true)) 853 else 53
            app.rivo.vpn.core.model.Formatters
                .parseHostAndOptionalPort(config.host, defaultPort)
                .second
                ?.takeIf { it in 1..65535 }
                ?: config.port.takeIf { it in 1..65535 }
                ?: defaultPort
        } else {
            config.port.takeIf { it in 1..65535 } ?: if (config.protocol == VpnProtocol.SSH) 22 else 443
        }
        val protocolDataCipher = if (config.protocolData.isEmpty()) {
            null
        } else {
            cipher.encrypt(json.encodeToString(config.protocolData))
        }
        return VpnConfigEntity(
            id = config.id,
            name = config.name,
            protocol = config.protocol.name,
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
            // Locked at insert time, never after: importing must not create a
            // window in which the protocol and credentials are readable in the UI.
            locked = config.locked,
            sourceMessage = config.sourceMessage,
            sourceLink = config.sourceLink,
            sourceLinkLabel = config.sourceLinkLabel,
            sourceMessageRich = config.sourceMessageRich,
            subtype = config.subtype.takeIf { it != app.rivo.vpn.core.model.ConfigSubtype.NONE }?.name,
            protocolDataCipher = protocolDataCipher,
        )
    }

    private fun toDomainOrNull(entity: VpnConfigEntity): VpnConfig? {
        // Unknown protocol names are still dropped on load, never relabelled.
        val protocol = VpnProtocol.fromStored(entity.protocol) ?: return null
        val password = cipher.decrypt(entity.secretCipher)
        val extrasRaw = cipher.decrypt(entity.extrasCipher)
        val extras = if (extrasRaw.isBlank()) {
            emptyMap()
        } else {
            runCatching { json.decodeFromString<Map<String, String>>(extrasRaw) }.getOrDefault(emptyMap())
        }
        val protocolDataRaw = entity.protocolDataCipher?.let { cipher.decrypt(it) }.orEmpty()
        val protocolData = if (protocolDataRaw.isBlank()) {
            emptyMap()
        } else {
            runCatching { json.decodeFromString<Map<String, String>>(protocolDataRaw) }
                .getOrDefault(emptyMap())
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
            sourceLinkLabel = entity.sourceLinkLabel,
            sourceMessageRich = entity.sourceMessageRich,
            subtype = app.rivo.vpn.core.model.ConfigSubtype.fromStored(entity.subtype),
            protocolData = protocolData,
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
                val isDup = seen.any { VpnConfig.isDuplicate(it, candidate) }
                if (isDup) {
                    skipped++
                } else {
                    // The protocol (and Shadowsocks/Proxy sub-type) is part of
                    // the identity, so a mixed .rivo keeps every protocol.
                    val fallbackPort = when (candidate.protocol) {
                        VpnProtocol.DNSTT -> 53
                        VpnProtocol.SSH -> 22
                        else -> 443
                    }
                    val effectivePort = candidate.port.takeIf { it in 1..65535 } ?: fallbackPort
                    val normalized = candidate.copy(port = effectivePort)
                    accepted += normalized
                    seen += normalized
                }
            }
            return ImportOutcome(imported = accepted, skippedDuplicates = skipped)
        }
    }
}
