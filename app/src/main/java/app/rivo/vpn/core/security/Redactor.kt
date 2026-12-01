package app.rivo.vpn.core.security

import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import java.util.concurrent.atomic.AtomicReference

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

    private val activeLockedLiterals = AtomicReference<List<String>>(emptyList())

    fun isSensitiveKey(key: String): Boolean {
        if (key.equals("publicKey", ignoreCase = true) || key.equals("hostKeyFingerprint", ignoreCase = true)) {
            return false
        }
        return sensitiveFieldNameRegex.containsMatchIn(key)
    }

    fun isSensitiveExtraKey(key: String): Boolean {
        return sensitiveFieldNameRegex.containsMatchIn(key)
    }

    fun setActiveLockedConfig(config: VpnConfig?, extraLiterals: Collection<String> = emptyList()) {
        if (config == null || !config.locked) {
            activeLockedLiterals.set(emptyList())
            return
        }
        activeLockedLiterals.set(collectLockedLiterals(config, extraLiterals))
    }

    fun clearActiveLockedSecrets() {
        activeLockedLiterals.set(emptyList())
    }

    fun redactForLocked(
        input: String,
        config: VpnConfig,
        extraLiterals: Collection<String> = emptyList(),
    ): String {
        if (input.isEmpty() || !config.locked) return input
        return replaceLiterals(input, collectLockedLiterals(config, extraLiterals))
    }

    fun redact(input: String): String {
        if (input.isEmpty()) return input
        var out = pemPrivateKeyRegex.replace(input, "[REDACTED PRIVATE KEY]")
        out = jsonSecretRegex.replace(out) { m -> "${m.groupValues[1]}<redacted>${m.groupValues[3]}" }
        out = kvSecretRegex.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}<redacted>" }
        val locked = activeLockedLiterals.get()
        if (locked.isNotEmpty()) {
            out = replaceLiterals(out, locked)
        }
        return out
    }

    private fun collectLockedLiterals(
        config: VpnConfig,
        extraLiterals: Collection<String>,
    ): List<String> {
        val raw = linkedSetOf<String>()
        val (hostOnly, parsedPort) = Formatters.parseHostAndOptionalPort(config.host, config.port)
        val effectivePort = parsedPort ?: config.port
        fun addIfMeaningful(value: String?) {
            val trimmed = value?.trim().orEmpty()
            if (trimmed.length >= 2) {
                raw += trimmed
            }
        }
        addIfMeaningful(config.host)
        addIfMeaningful(hostOnly)
        if (hostOnly.isNotBlank()) {
            addIfMeaningful("$hostOnly:$effectivePort")
            addIfMeaningful("$hostOnly:53")
            addIfMeaningful("$hostOnly:853")
        }
        addIfMeaningful(config.nameserver)
        addIfMeaningful(config.publicKey)
        addIfMeaningful(config.dohUrl)
        // The SSH username is an identifier, not a credential, and it appears in
        // third-party server text. Redacting it (plus the bare "locked" host
        // placeholder) mangled the app's own explanations into nonsense such as
        // `Cannot resolve the tunnel nameserver "[locked]"` — the message that is
        // supposed to tell the user which field is wrong.
        addIfMeaningful(config.password)
        addIfMeaningful(config.privateKey)
        addIfMeaningful(config.hostKeyFingerprint)
        // Protocol-specific identifiers (UUIDs, keys, paths) must be scrubbed
        // too: a locked VLESS/TUIC/WireGuard config is just as sensitive there
        // as a DNSTT config is with its nameserver and public key.
        addIfMeaningful(config.uuid)
        addIfMeaningful(config.realityPublicKey)
        addIfMeaningful(config.realityShortId)
        addIfMeaningful(config.sni)
        addIfMeaningful(config.peerPublicKey)
        addIfMeaningful(config.localAddress)
        addIfMeaningful(config.rawJson)
        addIfMeaningful(config.obfsPassword)
        // Everything else protocol-specific (pre-shared keys, SSR params, …)
        // lives in protocolData, which is covered by the loop below.
        config.extras.values.forEach { addIfMeaningful(it) }
        config.protocolData.values.forEach { addIfMeaningful(it) }
        extraLiterals.forEach { addIfMeaningful(it) }
        return raw.sortedByDescending { it.length }
    }

    private fun replaceLiterals(input: String, literals: List<String>): String {
        var out = input
        for (literal in literals) {
            if (literal.isEmpty()) continue
            out = out.replace(literal, "[locked]", ignoreCase = true)
        }
        return out
    }
}
