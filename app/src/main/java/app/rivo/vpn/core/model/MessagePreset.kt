package app.rivo.vpn.core.model

/**
 * One saved message the sender can attach to a `.rivo` file.
 *
 * All three fields travel together, because they only make sense together: the
 * link is useless without a word to tap, and the label is meaningless without a
 * link. Saving them as one preset is what makes "pick a message, send the file"
 * a two-tap job instead of retyping the same notice every time.
 *
 * [label] is what the recipient sees. It exists so the URL never has to be
 * printed — "chanel" is readable, "https://t.me/RivoDev?start=xyz" is not.
 */
data class MessagePreset(
    val id: String,
    val message: String,
    val link: String = "",
    val label: String = "",
) {
    /** True when this preset would put anything into a file. */
    val isUsable: Boolean
        get() = message.isNotBlank() || link.isNotBlank()

    /**
     * What the recipient's button says. Never the URL: the sender's label wins,
     * then a sensible name for the well-known channels we can recognise, then a
     * neutral verb. A raw `https://…` on a button looks broken and also shows
     * any tracking parameter the sender put on the link.
     */
    fun buttonLabel(): String {
        val trimmedLabel = label.trim()
        if (trimmedLabel.isNotEmpty()) return trimmedLabel
        val normalized = normalizeLink(link)
        if (normalized.isEmpty()) return ""
        return when {
            normalized.contains("t.me/") || normalized.contains("telegram.me/") -> "Join channel"
            normalized.contains("youtube.com/") || normalized.contains("youtu.be/") -> "Watch on YouTube"
            normalized.contains("wa.me/") || normalized.contains("whatsapp.com/") -> "Open WhatsApp"
            normalized.contains("instagram.com/") -> "Open Instagram"
            normalized.contains("facebook.com/") || normalized.contains("fb.me/") -> "Open Facebook"
            else -> "Open link"
        }
    }

    companion object {
        /**
         * Turns whatever the sender typed into something `ACTION_VIEW` accepts.
         * People type `t.me/RivoDev`, `@RivoDev`, or a full URL; all three must
         * work, and none of them may be shown back to them as a URL.
         */
        fun normalizeLink(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val lower = trimmed.lowercase()
            return when {
                lower.startsWith("http://") || lower.startsWith("https://") -> trimmed
                trimmed.startsWith("@") -> "https://t.me/" + trimmed.removePrefix("@")
                trimmed.contains("://") -> trimmed
                else -> "https://$trimmed"
            }
        }

        /**
         * A link that is safe to hand to `ACTION_VIEW`. Only http(s) is allowed:
         * a `file://` or `content://` target inside an imported file would let a
         * sender ask the phone to open local content.
         */
        fun isSafeLink(raw: String): Boolean {
            val normalized = normalizeLink(raw)
            if (normalized.isEmpty()) return false
            val lower = normalized.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
            val host = normalized.substringAfter("://", "").substringBefore('/')
            return host.isNotBlank() && host.contains('.')
        }
    }
}
