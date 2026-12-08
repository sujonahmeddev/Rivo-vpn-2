package app.rivo.vpn.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * A saved configuration.
 *
 * The four original fields (`name`, `host`, `port`, `username`, `password`,
 * `extras`) keep their exact meaning for `DNSTT` configs, so every record that
 * exists in users' databases and every `.rivo` file written before this update
 * decodes and behaves identically. New protocol families add:
 *
 *  * `subtype`  — Shadowsocks (SS/SSR/2022) and Proxy (SOCKS/HTTP) variants.
 *  * `protocolData` — the remaining protocol-specific values as a JSON object
 *    of strings. Unknown keys are ignored by older readers, so `.rivo` payloads
 *    stay compatible in both directions.
 */
@Serializable
data class VpnConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val protocol: VpnProtocol = VpnProtocol.DNSTT,
    val host: String,
    val port: Int = 53,
    val username: String = "",
    val password: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val expiresAt: Long? = null,
    val favorite: Boolean = false,
    val comment: String = "",
    val collectionId: String? = null,
    val extras: Map<String, String> = emptyMap(),
    val lastConnectedAt: Long? = null,
    val connectCount: Int = 0,
    val locked: Boolean = false,
    val sourceMessage: String? = null,
    val sourceLink: String? = null,
    /**
     * What the recipient's button should say instead of the URL. Blank falls
     * back to a name derived from the link ("Join channel" for t.me, "Open
     * link" otherwise) — a raw https:// on a button looks broken.
     */
    val sourceLinkLabel: String? = null,
    /**
     * Structured JSON (see RichMessageCodec) of the sender's message with its
     * formatting and inline links. Null for plain-text messages and for files
     * written before this existed; the plain [sourceMessage] then renders.
     */
    val sourceMessageRich: String? = null,
    val subtype: ConfigSubtype = ConfigSubtype.NONE,
    val protocolData: Map<String, String> = emptyMap(),
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        return expiresAt != null && nowMs > expiresAt
    }

    val endpointSummary: String
        get() = buildString {
            append(host)
            append(':')
            append(port)
            if (username.isNotBlank()) {
                append("  ·  ")
                append(username)
            }
        }

    /**
     * The one-line summary shown under a configuration's name.
     *
     * For a locked file this is deliberately *not* the words "Locked
     * configuration": that phrase told anyone holding the phone that this is a
     * locked file, and by contrast that every other file would show its
     * address. An empty summary shows nothing at all.
     */
    val safeSummary: String
        get() = if (locked) "" else endpointSummary

    /**
     * Badge shown in lists and detail sheets. A locked configuration never
     * reveals which protocol it is — the badge used to print "DNSTT + SSH"
     * (or any other protocol name) for a locked config, which leaked exactly
     * the value the lock exists to hide.
     */
    val badgeLabel: String
        get() = if (locked) LOCKED_BADGE else protocol.badgeLabel(subtype)

    /**
     * The protocol, safe to print anywhere.
     *
     * A locked file was imported from someone else: its whole point is that the
     * person holding it uses it and never learns — and never passes on — which
     * protocol it speaks or where it points. Call sites that used to print
     * `protocol.displayName` directly (the History badge, Home's details card,
     * the log lines) each had to remember that rule, and most of them did not.
     * Reading this instead makes forgetting impossible.
     */
    val safeProtocolLabel: String
        get() = if (locked) LOCKED_BADGE else protocol.displayName

    /** Short list marker ("DN", "VL"…). A locked file shows no marker at all. */
    val safeShortCode: String
        get() = if (locked) "" else protocol.shortCode

    /**
     * False for a file its sender locked.
     *
     * Such a file may be used but never passed on: forwarding it would hand the
     * sender's credentials to someone the sender never chose. Every export path
     * checks this before offering the file, and the exporter checks it again.
     */
    val canBeExported: Boolean
        get() = !locked

    // ---------------------------------------------------------------------
    // DNSTT + SSH extras (unchanged keys)
    // ---------------------------------------------------------------------

    val nameserver: String
        get() = extras[EXTRA_NAMESERVER].orEmpty()

    val publicKey: String
        get() = extras[EXTRA_PUBLIC_KEY].orEmpty()

    val sshPort: String
        get() = extras[EXTRA_SSH_PORT].orEmpty().ifBlank { "22" }

    val dnsTransport: String
        get() = extras[EXTRA_DNS_TRANSPORT].orEmpty().ifBlank { "udp" }

    val dohUrl: String
        get() = extras[EXTRA_DOH_URL].orEmpty()

    val hostKeyFingerprint: String
        get() = extras[EXTRA_HOST_KEY_FINGERPRINT].orEmpty()

    val keepAlive: String
        get() = extras[EXTRA_KEEP_ALIVE].orEmpty().ifBlank { "30" }

    val timeout: String
        get() = extras[EXTRA_TIMEOUT].orEmpty().ifBlank { "15" }

    val privateKey: String
        get() = extras[EXTRA_PRIVATE_KEY].orEmpty()

    // ---------------------------------------------------------------------
    // Protocol-typed accessors for the new protocol families
    // ---------------------------------------------------------------------

    fun data(key: String): String = protocolData[key].orEmpty()

    fun dataInt(key: String, fallback: Int): Int =
        protocolData[key]?.trim()?.toIntOrNull() ?: fallback

    /** VLESS / VMess / TUIC identifier. */
    val uuid: String get() = data(KEY_UUID)

    val flow: String get() = data(KEY_FLOW)

    /** tcp | ws | grpc | httpupgrade | quic | kcp ... */
    val transport: String get() = data(KEY_TRANSPORT).ifBlank { "tcp" }

    /** none | tls | reality */
    val security: String get() = data(KEY_SECURITY).ifBlank { "none" }

    val sni: String get() = data(KEY_SNI)

    val serverName: String get() = sni.ifBlank { host }

    /** uTLS fingerprint (`chrome`, `firefox`, `safari`, ...). */
    val fingerprint: String get() = data(KEY_FINGERPRINT)

    val realityPublicKey: String get() = data(KEY_REALITY_PUBLIC_KEY)

    val realityShortId: String get() = data(KEY_REALITY_SHORT_ID)

    val alterId: String get() = data(KEY_ALTER_ID).ifBlank { "0" }

    val encryptMethod: String get() = data(KEY_ENCRYPT_METHOD).ifBlank { "auto" }

    val transferProtocol: String get() = data(KEY_TRANSFER_PROTOCOL)

    val headerType: String get() = data(KEY_HEADER_TYPE)

    val tlsType: String get() = data(KEY_TLS_TYPE).ifBlank { "none" }

    /** Shadowsocks / Shadowsocks 2022 cipher method. */
    val ssMethod: String
        get() = data(KEY_SS_METHOD).ifBlank {
            if (subtype == ConfigSubtype.SS2022) "2022-blake3-aes-128-gcm" else "aes-256-gcm"
        }

    val ssrProtocol: String get() = data(KEY_SSR_PROTOCOL).ifBlank { "origin" }

    val ssrProtocolParam: String get() = data(KEY_SSR_PROTOCOL_PARAM)

    val ssrObfs: String get() = data(KEY_SSR_OBFS).ifBlank { "plain" }

    val ssrObfsParam: String get() = data(KEY_SSR_OBFS_PARAM)

    /** Hysteria2 obfuscation: none | salamander. */
    val obfs: String get() = data(KEY_OBFS).ifBlank { "none" }

    val obfsPassword: String get() = data(KEY_OBFS_PASSWORD)

    val congestionControl: String get() = data(KEY_CONGESTION).ifBlank { "bbr" }

    val alpn: String get() = data(KEY_ALPN)

    val peerPublicKey: String get() = data(KEY_PEER_PUBLIC_KEY)

    val presharedKey: String get() = data(KEY_PRESHARED_KEY)

    /**
     * Raw tunnel address. Deliberately has **no** fallback: the previous
     * `ifBlank { "10.7.0.2/32" }` injected a made-up address and, worse, made
     * ProtocolValidator's blank check unreachable, so an empty field silently
     * shipped a fabricated interface address (and collided with the Rivo TUN
     * address). Callers must validate and report instead.
     */
    val localAddress: String get() = data(KEY_LOCAL_ADDRESS)

    /** WireGuard MTU (tunnel interface, not the Android TUN MTU setting). */
    val wireGuardMtu: Int get() = dataInt(KEY_WIREGUARD_MTU, 1280).coerceIn(576, 9000)

    /**
     * Destination prefixes routed through the peer. Empty means the caller must
     * decide explicitly (the builder falls back to 0.0.0.0/0 + ::/0 and says so)
     * rather than the old hardcoded full tunnel that made split tunnelling
     * impossible.
     */
    val wireGuardAllowedIps: List<String>
        get() = data(KEY_ALLOWED_IPS)
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** Persistent keepalive in seconds; null means the user configured none. */
    val wireGuardKeepAlive: Int?
        get() = data(KEY_WG_KEEPALIVE).trim().takeIf { it.isNotEmpty() }?.toIntOrNull()

    /**
     * True only when the user turned certificate checking off in the editor.
     * Never read from an arbitrary raw key: verification must not be disabled by
     * an imported document that shows nothing on screen.
     */
    val tlsInsecureAllowed: Boolean
        get() = data(KEY_ALLOW_INSECURE).equals("true", ignoreCase = true) ||
            data(KEY_ALLOW_INSECURE) == "1"

    /** Remote-DNS switch that the relay honours (was previously ignored). */
    val remoteDns: Boolean
        get() = data(KEY_REMOTE_DNS).equals("true", ignoreCase = true) ||
            data(KEY_REMOTE_DNS) == "1"

    /** RAW config payload: a complete sing-box configuration document. */
    val rawJson: String get() = data(KEY_RAW_JSON)

    /** WireGuard endpoint (`host:port`), falling back to host/port. */
    val endpoint: String
        get() = data(KEY_ENDPOINT).ifBlank { Formatters.formatHostPort(host, port) }

    companion object {
        /** Neutral badge text for a locked configuration. */
        const val LOCKED_BADGE = "LOCKED"

        /**
         * Drops every locked file from a list that is about to be shared.
         *
         * Used by the export selection, the collection exporter and the config
         * list's own "export" actions, so the rule is stated once instead of
         * once per screen.
         */
        fun exportable(configs: List<VpnConfig>): List<VpnConfig> = configs.filter { it.canBeExported }

        const val EXTRA_NAMESERVER = "nameserver"
        const val EXTRA_PUBLIC_KEY = "publicKey"
        const val EXTRA_SSH_PORT = "sshPort"
        const val EXTRA_DNS_TRANSPORT = "dnsTransport"
        const val EXTRA_DOH_URL = "dohUrl"
        const val EXTRA_HOST_KEY_FINGERPRINT = "hostKeyFingerprint"
        const val EXTRA_KEEP_ALIVE = "keepAlive"
        const val EXTRA_TIMEOUT = "timeout"
        const val EXTRA_PRIVATE_KEY = "privateKey"

        // protocolData keys
        const val KEY_UUID = "uuid"
        const val KEY_FLOW = "flow"
        const val KEY_TRANSPORT = "transport"
        const val KEY_SECURITY = "security"
        const val KEY_SNI = "sni"
        const val KEY_FINGERPRINT = "fingerprint"
        const val KEY_REALITY_PUBLIC_KEY = "realityPublicKey"
        const val KEY_REALITY_SHORT_ID = "realityShortId"
        const val KEY_ALTER_ID = "alterId"
        const val KEY_ENCRYPT_METHOD = "encryptMethod"
        const val KEY_TRANSFER_PROTOCOL = "transferProtocol"
        const val KEY_HEADER_TYPE = "headerType"
        const val KEY_TLS_TYPE = "tlsType"
        const val KEY_SS_METHOD = "ssMethod"
        const val KEY_SSR_PROTOCOL = "ssrProtocol"
        const val KEY_SSR_PROTOCOL_PARAM = "ssrProtocolParam"
        const val KEY_SSR_OBFS = "ssrObfs"
        const val KEY_SSR_OBFS_PARAM = "ssrObfsParam"
        const val KEY_OBFS = "obfs"
        const val KEY_OBFS_PASSWORD = "obfsPassword"
        const val KEY_CONGESTION = "congestion"
        const val KEY_ALPN = "alpn"
        const val KEY_ALLOW_INSECURE = "allowInsecure"
        const val KEY_ALLOWED_IPS = "allowedIps"
        const val KEY_WG_KEEPALIVE = "wgKeepAlive"
        const val KEY_REMOTE_DNS = "remoteDns"
        const val KEY_PROXY_TLS_VERIFY = "proxyTlsVerify"
        const val KEY_PEER_PUBLIC_KEY = "peerPublicKey"
        const val KEY_PRESHARED_KEY = "presharedKey"
        const val KEY_LOCAL_ADDRESS = "localAddress"
        const val KEY_WIREGUARD_MTU = "wireguardMtu"
        const val KEY_RAW_JSON = "rawJson"
        const val KEY_ENDPOINT = "endpoint"

        // ---- Advanced SSH tunnel (SSH protocol only) -------------------
        // These live in `protocolData`, so a .rivo file written by an older
        // build simply has no keys and every accessor falls back to the
        // direct-SSH behaviour that already worked.
        const val KEY_SSH_PAYLOAD = "sshPayload"
        const val KEY_SSH_RESPONSE_STATUS = "sshResponseStatus"
        const val KEY_SSH_RESPONSE_POSITION = "sshResponsePosition"
        const val KEY_SSH_PROXY_TYPE = "sshProxyType"
        // Reference to a saved ProxyConfig (Proxies table) for the SSH tunnel.
        // The id, never the name. Absent on configs that predate the Proxy
        // Manager or carry a custom HTTP payload against a raw endpoint.
        const val KEY_SSH_PROXY_ID = "sshProxyId"
        const val KEY_SSH_PROXY_HOST = "sshProxyHost"
        const val KEY_SSH_PROXY_PORT = "sshProxyPort"
        const val KEY_SSH_PROXY_USERNAME = "sshProxyUsername"
        const val KEY_SSH_PROXY_PASSWORD = "sshProxyPassword"
        const val KEY_SSH_TLS_TYPE = "sshTlsType"
        const val KEY_SSH_SNI = "sshSni"
        const val KEY_SSH_TLS_HOST = "sshTlsHost"
        const val KEY_SSH_TLS_PORT = "sshTlsPort"
        const val KEY_SSH_TLS_VERIFY = "sshTlsVerify"

        /**
         * Duplicate identity. Includes the protocol family *and* sub-type plus
         * the protocol-specific payload, so switching a Shadowsocks config from
         * SS to SSR keeps it, and a VLESS config never collides with a VMess one
         * that happens to share host/port.
         */
        fun isDuplicate(a: VpnConfig, b: VpnConfig): Boolean {
            return a.protocol == b.protocol &&
                a.effectiveSubtype() == b.effectiveSubtype() &&
                a.host.trim() == b.host.trim() &&
                a.port == b.port &&
                a.username.trim() == b.username.trim() &&
                a.password == b.password &&
                a.extras == b.extras &&
                a.protocolData == b.protocolData
        }
    }

    /** Sub-type normalised for duplicate checks and badges. */
    fun effectiveSubtype(): ConfigSubtype {
        return when (protocol) {
            VpnProtocol.SHADOWSOCKS -> if (subtype in ConfigSubtype.SHADOWSOCKS_VARIANTS) {
                subtype
            } else {
                ConfigSubtype.SS
            }
            VpnProtocol.PROXY -> if (subtype in ConfigSubtype.PROXY_VARIANTS) {
                subtype
            } else {
                ConfigSubtype.SOCKS
            }
            else -> ConfigSubtype.NONE
        }
    }
}
