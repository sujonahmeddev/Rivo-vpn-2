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

    /**
     * Engine/transport names that identify a protocol. A locked configuration
     * must not reveal which protocol it is, and these words appeared in log
     * messages and in the engine's own log tag ("DNSTT+SSH"), which is what
     * made a locked file's protocol readable in Logs.
     */
    private val lockedProtocolRegex = Regex(
        "(?i)\\b(dnstt|ssh|vless|vmess|trojan|shadowsocksr?|hysteria2?|tuic|wireguard|sing-?box)\\b"
    )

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

    fun isLockedActive(): Boolean = activeLockedLiterals.get().isNotEmpty()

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
            out = scrubLockedProtocol(out)
        }
        return out
    }

    /**
     * Removes the protocol/transport identity from a message while a locked
     * configuration is active. The reason for a failure is kept — a user must
     * still learn *why* a locked file did not connect — but not which protocol
     * it uses.
     */
    private fun scrubLockedProtocol(input: String): String {
        var out = lockedProtocolRegex.replace(input, "tunnel")
        out = out.replace(Regex("(?i)\\btunnel\\s*\\+\\s*tunnel\\b"), "tunnel")
        out = out.replace(Regex("(?i)\\btunnel\\s+tunnel\\b"), "tunnel")
        out = out.replace(Regex("(?i)\\bdnstt-client\\b"), "tunnel client")
        return out
    }

    /**
     * The log tag for a locked configuration. The engine tags its lines
     * "DNSTT+SSH", which leaked the protocol on every single log line.
     */
    fun safeTagForLocked(): String = "Tunnel"

    /**
     * Stage lines the engines report while connecting. They were shown verbatim
     * as the Home status card subtitle, so a locked configuration announced
     * "Verifying SSH host key" / "Establishing SSH connection" on screen and in
     * the notification — the exact fact the lock exists to hide.
     *
     * These rewrites keep the *meaning* (the user still learns what step is
     * running, and still learns why it failed) while dropping the identity.
     * Exact strings first, so a known stage never becomes vague.
     */
    private val lockedStageRewrites: List<Pair<Regex, String>> = listOf(
        Regex("(?i)^verifying\\s+ssh\\s+host\\s+key$") to "Verifying server identity",
        Regex("(?i)^establishing\\s+ssh\\s+connection$") to "Establishing tunnel session",
        Regex("(?i)^authenticating\\s+ssh$") to "Authenticating with the server",
        Regex("(?i)^establishing\\s+dnstt\\s+tunnel$") to "Establishing tunnel",
        Regex("(?i)^verifying\\s+dnstt\\s+server$") to "Verifying server identity",
        Regex("(?i)^starting\\s+dnstt.*$") to "Starting tunnel client",
        Regex("(?i)^connecting\\s+to\\s+dns\\s+resolver$") to "Contacting the server",
        Regex("(?i)^starting\\s+dns-over-https.*$") to "Preparing secure transport",
        Regex("(?i)^starting\\s+.*\\s+tunnel$") to "Starting tunnel",
    )

    /** Fragment fixes for stage text that did not match a whole known string. */
    private val lockedStageFragments: List<Pair<Regex, String>> = listOf(
        Regex("(?i)\\bssh\\s+host\\s+key\\b") to "server identity",
        Regex("(?i)\\bhost\\s+key\\b") to "server identity",
        Regex("(?i)\\bdnstt-client\\b") to "tunnel client",
        Regex("(?i)\\bdns\\s+resolver\\b") to "server",
        Regex("(?i)\\bdns-over-https\\b") to "secure transport",
        Regex("(?i)\\bdns\\b") to "transport",
    )

    /**
     * Neutralises a connection stage while a locked configuration is in play.
     * Guarantees no protocol name reaches the card, the notification or Logs.
     */
    fun scrubLockedStage(stage: String): String {
        val trimmed = stage.trim()
        if (trimmed.isEmpty()) return trimmed
        for ((pattern, replacement) in lockedStageRewrites) {
            if (pattern.matches(trimmed)) return replacement
        }
        var out = trimmed
        for ((pattern, replacement) in lockedStageFragments) {
            out = pattern.replace(out, replacement)
        }
        out = scrubLockedProtocol(out)
        out = out.replace(Regex("(?i)\\bssh\\b"), "tunnel")
        out = out.replace(Regex("(?i)\\b(?<!tunnel )tunnel\\s+tunnel\\b"), "tunnel")
        // Belt and braces: if a protocol name survived any of the above, say
        // nothing specific rather than leaking it.
        return if (lockedProtocolRegex.containsMatchIn(out)) "Establishing tunnel" else out
    }

    /**
     * A log tag that cannot name the protocol. The old check only caught tags
     * containing "+" (DNSTT+SSH), so "SSH" and "sing-box" still appeared on
     * every line of a locked session.
     */
    fun scrubLockedTag(tag: String): String =
        if (tag.contains("+") || lockedProtocolRegex.containsMatchIn(tag)) safeTagForLocked() else tag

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
