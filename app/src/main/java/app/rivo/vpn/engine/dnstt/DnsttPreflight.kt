package app.rivo.vpn.engine.dnstt

import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig

/**
 * Pre-flight checks dnstt-client needs before it is started.
 *
 * **The nameserver is deliberately NOT resolved here.** A DNSTT tunnel's
 * nameserver (e.g. `ns-premiusa2.vpnjantit.com`) is a name the tunnel server
 * answers *inside* the tunnel; it commonly has no public A record at all.
 * Checking it made every valid configuration fail with
 * "Cannot resolve the tunnel nameserver …", which was a bug in this app, not a
 * problem with the user's config.
 *
 * What *can* be checked cheaply is the public DNS resolver the client talks to
 * before any tunnel exists: if that is a hostname it must resolve (an IP literal
 * cannot be checked locally anyway).
 */
object DnsttPreflight {

    /**
     * A DNSTT public key is exactly 32 bytes, so its hex form is exactly 64
     * characters. Anything else makes dnstt-client exit immediately with
     * "pubkey format error", which is worth catching with a message that names
     * the field instead of a bare client error.
     */
    fun publicKeyProblem(publicKey: String): String? {
        val key = publicKey.trim()
        if (key.isEmpty()) return "Public key is required (64 hex digits from 'dnstt-server -gen-key')"
        if (key.length != 64) {
            return "Public key must be exactly 64 hex digits, but it has ${key.length} " +
                "character(s). Re-copy it from the server."
        }
        if (!key.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) {
            return "Public key must contain only hex digits (0-9, a-f)"
        }
        return null
    }

    /**
     * @param resolve returns true when a hostname resolves on this network.
     * @return a human-readable error, or null when nothing is provably wrong.
     */
    fun check(config: VpnConfig, resolve: (String) -> Boolean): String? {
        resolverProblem(config, resolve)?.let { return it }
        return publicKeyProblem(config.publicKey)
    }

    /**
     * Only the resolver half: does the address dnstt-client will actually dial
     * resolve? Split out so it can be tested on its own (and so a bad resolver
     * hostname is reported before a key problem masks it).
     */
    fun resolverProblem(config: VpnConfig, resolve: (String) -> Boolean): String? {

        val transport = config.dnsTransport.lowercase()
        if (transport == "doh") return null

        val defaultDnsPort = if (transport == "dot") 853 else 53
        val (hostOnly, _) = Formatters.parseHostAndOptionalPort(config.host, defaultDnsPort)
        if (hostOnly.isBlank()) return null
        if (Formatters.isIpv4Literal(hostOnly) || Formatters.isIpv6Literal(hostOnly)) return null
        if (resolve(hostOnly)) return null

        // Never embed a value from a locked configuration in our own text: the
        // name is exactly what the user needs to see to fix the field, and
        // hiding it behind "[locked]" made this message useless.
        val label = if (config.locked) "the DNS address" else "\"$hostOnly\""
        return "Cannot resolve the DNS address $label. " +
            "Use an IP address such as 1.1.1.1 or 8.8.8.8, or check your connection."
    }
}
