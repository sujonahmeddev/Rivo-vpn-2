package app.rivo.vpn.core.security

object Redactor {
    private val pemPrivateKeyRegex = Regex(
        "-----BEGIN[^-]*PRIVATE KEY-----[\\s\\S]*?-----END[^-]*PRIVATE KEY-----",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val jsonSecretRegex = Regex(
        """("(?:password|passwd|pass|secret|token|privateKey|private_key|psk|apiKey|api_key|secretCipher)"\s*:\s*")([^"]*)(")""",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val kvSecretRegex = Regex(
        """\b(password|passwd|pass|secret|token|privateKey|private_key|psk|apiKey|api_key)\b(\s*[:=]\s*)("[^"]*"|'[^']*'|\S+)""",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val sensitiveFieldNameRegex = Regex("(?i)(pass|key|secret|uuid|token|psk)")

    fun isSensitiveKey(key: String): Boolean {
        if (key.equals("publicKey", ignoreCase = true) || key.equals("hostKeyFingerprint", ignoreCase = true)) {
            return false
        }
        return sensitiveFieldNameRegex.containsMatchIn(key)
    }

    fun isSensitiveExtraKey(key: String): Boolean {
        return sensitiveFieldNameRegex.containsMatchIn(key)
    }

    fun redact(input: String): String {
        if (input.isEmpty()) return input
        var out = pemPrivateKeyRegex.replace(input, "[REDACTED PRIVATE KEY]")
        out = jsonSecretRegex.replace(out) { m -> "${m.groupValues[1]}<redacted>${m.groupValues[3]}" }
        out = kvSecretRegex.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}<redacted>" }
        return out
    }
}
