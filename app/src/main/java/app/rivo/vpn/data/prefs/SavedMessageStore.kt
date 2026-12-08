package app.rivo.vpn.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.rivo.vpn.core.model.MessagePreset
import app.rivo.vpn.core.model.RichMessageCodec
import app.rivo.vpn.core.model.SavedMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.rivoSavedMessagesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "rivo_saved_messages",
)

/**
 * Independent storage for the saved-message library.
 *
 * A separate DataStore from `rivo_settings` on purpose: the message library is
 * the user's content, not a setting, and keeping it in its own file means a
 * settings-key collision or a settings wipe can never take the library with it.
 *
 * Everything read from disk goes through [RichMessageCodec.decodeLibrary], so a
 * corrupted blob yields an empty/partial list — never a crash, never an
 * exception escaping into the UI.
 */
class SavedMessageStore(private val context: Context) {

    private object Keys {
        val SAVED = stringPreferencesKey("saved_messages_v1")
        val MIGRATED_FROM_PRESETS = booleanPreferencesKey("migrated_from_message_presets")
    }

    val savedMessagesFlow: Flow<List<SavedMessage>> =
        context.rivoSavedMessagesDataStore.data.map { prefs ->
            SavedMessageStorage.decode(prefs[Keys.SAVED])
        }

    suspend fun snapshot(): List<SavedMessage> = savedMessagesFlow.first()

    /**
     * Insert or replace [message] and persist. Replaces by id, so an edit
     * updates in place instead of duplicating. When the library is full, the
     * oldest-`modifiedAt` entry is evicted to make room — the message being
     * saved is the one the user is looking at, and silently dropping it would
     * be the worst choice on the menu.
     *
     * Returns the stored library (after eviction) for UI feedback.
     */
    suspend fun upsert(message: SavedMessage): List<SavedMessage> {
        val current = snapshot()
        val sanitized = RichMessageCodec.sanitizeSaved(message)
        val without = current.filterNot { it.id == sanitized.id }
        val merged = (without + sanitized)
            .sortedByDescending { it.modifiedAt }
            .take(RichMessageCodec.MAX_MESSAGES)
        write(merged)
        return merged
    }

    /** Delete exactly one saved message. Nothing else is touched; there is no bulk delete. */
    suspend fun delete(id: String): Boolean {
        val current = snapshot()
        val remaining = current.filterNot { it.id == id }
        if (remaining.size == current.size) return false
        write(remaining)
        return true
    }

    fun get(id: String): Flow<SavedMessage?> =
        savedMessagesFlow.map { list -> list.firstOrNull { it.id == id } }

    /**
     * One-time import of the legacy preset library into saved messages.
     *
     * The legacy `message_presets` key is never written to or cleared here: it
     * stays as an untouched fallback. This only *adds* equivalent entries the
     * first time it runs (flagged), deriving a title from the body. Plain
     * messages come across as single-paragraph unformatted documents; the
     * legacy link becomes a link span over the trailing word? No — the link is
     * kept as its own line inside the text with a link span over it, so the
     * recipient-visible meaning survives the migration.
     *
     * Returns the number of messages imported (0 when already migrated).
     */
    suspend fun migrateLegacyPresetsIfNeeded(legacy: List<MessagePreset>): Int {
        val already = context.rivoSavedMessagesDataStore.data.first()[Keys.MIGRATED_FROM_PRESETS] == true
        if (already) return 0
        if (legacy.isEmpty()) {
            context.rivoSavedMessagesDataStore.edit { it[Keys.MIGRATED_FROM_PRESETS] = true }
            return 0
        }
        val now = System.currentTimeMillis()
        val imported = legacy
            .filter { it.isUsable }
            .take(RichMessageCodec.MAX_MESSAGES)
            .mapIndexed { index, preset ->
                val body = buildString {
                    append(preset.message.trim())
                    if (preset.link.isNotBlank()) {
                        if (isNotEmpty()) append('\n')
                        append(preset.link.trim())
                    }
                }.trim()
                val title = RichMessageCodec.titleFromText(body.ifBlank { preset.label })
                val document = SavedMessageMigration.documentFor(body, preset.link)
                SavedMessage(
                    id = "legacy-${preset.id}".take(64).ifBlank { "legacy-$index" },
                    title = title,
                    createdAt = now,
                    modifiedAt = now,
                    document = document,
                )
            }
        val current = snapshot()
        val existingIds = current.map { it.id }.toSet()
        val merged = (current + imported.filter { it.id !in existingIds })
            .sortedByDescending { it.modifiedAt }
            .take(RichMessageCodec.MAX_MESSAGES)
        context.rivoSavedMessagesDataStore.edit { prefs ->
            prefs[Keys.SAVED] = RichMessageCodec.encodeLibrary(merged)
            prefs[Keys.MIGRATED_FROM_PRESETS] = true
        }
        return imported.size
    }

    private suspend fun write(messages: List<SavedMessage>) {
        context.rivoSavedMessagesDataStore.edit { prefs ->
            prefs[Keys.SAVED] = RichMessageCodec.encodeLibrary(messages)
        }
    }
}

/**
 * Storage-level decode kept separate from the codec so the corruption-safety
 * rules can be tested without a device.
 */
object SavedMessageStorage {
    fun decode(raw: String?): List<SavedMessage> = RichMessageCodec.decodeLibrary(raw)
}

/** Pure helpers for the legacy migration, factored out for unit testing. */
object SavedMessageMigration {
    /**
     * Build the document for an imported legacy preset: the message body as a
     * single paragraph, and — when a link exists — a link span wrapping the raw
     * URL line appended below it. Formatting did not exist before, so none is
     * invented; the link is made tappable, which is all the recipient had.
     */
    fun documentFor(bodyWithLink: String, link: String): app.rivo.vpn.core.model.MessageDocument {
        val text = bodyWithLink
        val trimmedLink = link.trim()
        if (trimmedLink.isEmpty()) {
            return app.rivo.vpn.core.model.MessageDocument(text = text)
        }
        val linkStart = text.lastIndexOf(trimmedLink)
        return if (linkStart >= 0) {
            app.rivo.vpn.core.model.MessageDocument(
                text = text,
                spans = listOf(
                    app.rivo.vpn.core.model.MessageSpan(
                        start = linkStart,
                        end = linkStart + trimmedLink.length,
                        type = app.rivo.vpn.core.model.MessageStyle.LINK,
                        value = app.rivo.vpn.core.model.MessageUrl.normalizeForInsert(trimmedLink),
                    ),
                ),
            )
        } else {
            app.rivo.vpn.core.model.MessageDocument(text = text)
        }
    }
}
