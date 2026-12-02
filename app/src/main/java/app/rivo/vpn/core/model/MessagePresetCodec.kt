package app.rivo.vpn.core.model

/**
 * Serialises saved message presets for DataStore.
 *
 * Deliberately not JSON: this is four short strings per preset, the format is
 * internal, and a hand-rolled codec here means no new dependency and no parser
 * that a corrupted preference could talk into allocating unbounded memory.
 *
 * Format: records separated by `\u001E` (record separator), fields by `\u001F`
 * (unit separator). Neither character can be typed on a phone keyboard, so a
 * user's own text can never break the record apart. Field order is
 * id, message, link, label. A record with the wrong field count is skipped
 * rather than crashing the settings screen.
 */
object MessagePresetCodec {

    private const val RECORD_SEP = '\u001E'
    private const val FIELD_SEP = '\u001F'

    /** Hard caps, so a corrupted preference cannot make the UI unusable. */
    const val MAX_PRESETS = 40
    const val MAX_FIELD_LENGTH = 2000

    fun encode(presets: List<MessagePreset>): String =
        presets
            .filter { it.isUsable }
            .take(MAX_PRESETS)
            .joinToString(RECORD_SEP.toString()) { preset ->
                listOf(preset.id, preset.message, preset.link, preset.label)
                    .joinToString(FIELD_SEP.toString()) { sanitize(it) }
            }

    fun decode(raw: String?): List<MessagePreset> {
        val text = raw?.takeIf { it.isNotBlank() } ?: return emptyList()
        return text.split(RECORD_SEP)
            .mapNotNull { record ->
                val parts = record.split(FIELD_SEP)
                if (parts.size != 4) return@mapNotNull null
                val id = parts[0]
                if (id.isBlank()) return@mapNotNull null
                MessagePreset(
                    id = id,
                    message = parts[1],
                    link = parts[2],
                    label = parts[3],
                )
            }
            .take(MAX_PRESETS)
    }

    private fun sanitize(value: String): String =
        value
            .replace(RECORD_SEP, ' ')
            .replace(FIELD_SEP, ' ')
            .take(MAX_FIELD_LENGTH)
}
