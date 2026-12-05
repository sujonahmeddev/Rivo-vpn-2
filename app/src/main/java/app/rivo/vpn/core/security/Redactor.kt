package app.rivo.vpn.core.security

import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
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
    /**
     * Words that appear inside a protocol name but mean something else on their
     * own. They must not be scrubbed, or ordinary sentences stop making sense.
     *
     * "Proxy" is deliberately *not* here even though it reads like a generic
     * word: it is also the name of a protocol in the enum, so it has to go.
     * "config" is here, and has to be - splitting "RAW config" yields it, and
     * scrubbing it turned "Invalid config JSON" into "Invalid tunnel JSON".
     */
    private val GENERIC_WORDS = setOf("config", "configs", "server")

    /**
     * Every protocol and engine name, built from the enum rather than typed out.
     *
     * The hand-written list this replaces had drifted: "Proxy" and "RAW config"
     * were missing entirely, so a locked file using either passed through the
     * scrubber untouched. Deriving the words from [VpnProtocol] means a new
     * protocol is covered the day it is added, not the day someone notices.
     *
     * "shadowsocksr" is added by hand because the enum says "Shadowsocks" and the
     * SSR variant would otherwise slip through.
     */
    private val lockedProtocolRegex = Regex(
        buildString {
            append("(?i)\\b(")
            append(
                (
                    // Listed out rather than built with `+`: a protocol enum plus
                    // a list picks the wrong overload and will not infer here.
                    buildList {
                        for (protocol in VpnProtocol.entries) add(protocol.displayName)
                        addAll(listOf("sing-box", "reality", "shadowsocksr", "hysteria", "trojan-go"))
                    }
                    )
                    // Match each full name *and* its individual words, so both
                    // "sing-box" and a bare "SSH" are caught. Words that mean
                    // something in their own right are excluded: splitting
                    // "RAW config" yields "config", and scrubbing that turned
                    // "Invalid config JSON" into "Invalid tunnel JSON".
                    .flatMap { name -> listOf(name) + name.split(Regex("[^A-Za-z0-9-]+")) }
                    .map { it.trim() }
                    .filter { it.length > 2 && it.lowercase() !in GENERIC_WORDS }
                    .joinToString("|") { Regex.escape(it) },
            )
            append(")\\b")
        },
    )

    private val activeLockedLiterals = AtomicReference<List<String>>(emptyList())

    /**
     * True for as long as a *locked* session is in play, independent of whether
     * the literal list happens to be armed right now.
     *
     * The engines clear that list at the end of each attempt, which is right for
     * scrubbing (a reconnect re-arms it) but wrong for deciding whether to record
     * anything at all: it would let a locked session start logging again in the
     * gaps. The VPN service owns this flag for the whole session instead.
     */
    private val lockedSession = java.util.concurrent.atomic.AtomicBoolean(false)

    fun setLockedSession(locked: Boolean) {
        lockedSession.set(locked)
    }

    fun isLockedSession(): Boolean = lockedSession.get()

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

    /**
     * Everything a message about a locked file may still say.
     *
     * This used to remove the literals - host, port, username, password, keys -
     * and stop there, so `"sing-box core exited (VLESS outbound rejected)"` came
     * out unchanged. Its twenty call sites trust it: engine failure text goes to
     * Home's status card, to History, and to the error notification. The protocol
     * scrub now happens here rather than at each of them, because a call site
     * cannot be asked to remember a second step and the ones that did (Home) were
     * the exception.
     */
    fun redactForLocked(
        input: String,
        config: VpnConfig,
        extraLiterals: Collection<String> = emptyList(),
    ): String {
        if (input.isEmpty() || !config.locked) return input
        return scrubLockedProtocol(replaceLiterals(input, collectLockedLiterals(config, extraLiterals)))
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
        // "DNSTT + SSH" and "RAW config" are two words each, so the substitution
        // produces "tunnel + tunnel" and "tunnel tunnel". Collapse them, including
        // across the punctuation the original name had.
        repeat(3) {
            out = out.replace(Regex("(?i)\\btunnel\\s*([+/,&-]\\s*)?tunnel\\b"), "tunnel")
        }
        out = out.replace(Regex("(?i)\\btunnel\\s*,?\\s*tunnel\\b"), "tunnel")
        out = out.replace(Regex("(?i)\\bdnstt-client\\b"), "tunnel client")
        // A name that scrubbed to "tunnel" twice can leave "tunnel core tunnel"
        // style artefacts; collapse runs of the replacement word only.
        out = out.replace(Regex("(?i)\\btunnel(\\s+core)?\\s+tunnel\\b"), "tunnel")
        return out
    }

    /**
     * Scrubs one message for a *locked* configuration even when nothing is
     * active yet.
     *
     * `redact()` only does its locked work while a locked config is armed in
     * [activeLockedLiterals]. Home needs the same treatment at a moment when it
     * has only the *selected* locked config: the status card's stage text is the
     * engine's own words, and those name the protocol and often the address.
     */
    fun scrubLockedStage(input: String): String {
        if (input.isEmpty()) return input
        return scrubLockedProtocol(redact(input))
    }

    /**
     * The log tag for a locked configuration. The engine tags its lines
     * "DNSTT+SSH", which leaked the protocol on every single log line.
     */
    fun safeTagForLocked(): String = "Tunnel"

    /**
     * The tag a log line may carry. Engines pass their protocol name, which is
     * the one field a scrubber was never pointed at, so while a locked file is
     * active the tag becomes a word that names nothing.
     */
    fun safeTag(tag: String): String = if (isLockedSession()) safeTagForLocked() else tag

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
