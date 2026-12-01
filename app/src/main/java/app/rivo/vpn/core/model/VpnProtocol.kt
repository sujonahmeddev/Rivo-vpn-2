package app.rivo.vpn.core.model

import kotlinx.serialization.Serializable

/**
 * Protocol families a stored configuration can use.
 *
 * `DNSTT` keeps its historical serialized name so every `.rivo` file, database
 * row and share path that already exists keeps decoding unchanged. The
 * remaining families are executed by the bundled sing-box core (see
 * `SingBoxEngine`); `SSH` keeps using the SSH half of the DNSTT+SSH engine.
 */
@Serializable
enum class VpnProtocol(
    val displayName: String,
    val shortCode: String,
    val coreEngine: VpnCoreEngine,
) {
    DNSTT(
        displayName = "DNSTT + SSH",
        shortCode = "DN",
        coreEngine = VpnCoreEngine.DNSTT_SSH,
    ),
    SSH(
        displayName = "SSH",
        shortCode = "SH",
        coreEngine = VpnCoreEngine.SSH_ONLY,
    ),
    VLESS(
        displayName = "VLESS",
        shortCode = "VL",
        coreEngine = VpnCoreEngine.SING_BOX,
    ),
    VMESS(
        displayName = "VMess",
        shortCode = "VM",
        coreEngine = VpnCoreEngine.SING_BOX,
    ),
    TROJAN(
        displayName = "Trojan",
        shortCode = "TJ",
        coreEngine = VpnCoreEngine.SING_BOX,
    ),
    SHADOWSOCKS(
        displayName = "Shadowsocks",
        shortCode = "SS",
        coreEngine = VpnCoreEngine.SING_BOX,
    ),
    HYSTERIA2(
        displayName = "Hysteria2",
        shortCode = "HY",
        coreEngine = VpnCoreEngine.SING_BOX,
    ),
    TUIC(
        displayName = "TUIC",
        shortCode = "TU",
        coreEngine = VpnCoreEngine.SING_BOX,
    ),
    WIREGUARD(
        displayName = "WireGuard",
        shortCode = "WG",
        coreEngine = VpnCoreEngine.SING_BOX,
    ),
    PROXY(
        displayName = "Proxy",
        shortCode = "PX",
        coreEngine = VpnCoreEngine.SING_BOX,
    ),
    RAW_JSON(
        displayName = "RAW config",
        shortCode = "JS",
        coreEngine = VpnCoreEngine.SING_BOX,
    );

    /** True when this protocol is executed by the bundled sing-box core. */
    val usesSingBox: Boolean get() = coreEngine == VpnCoreEngine.SING_BOX

    /**
     * Badge label. Shadowsocks and Proxy show their subtype so a list entry
     * never hides whether it is SS/SSR/2022 or SOCKS/HTTP.
     */
    fun badgeLabel(subtype: ConfigSubtype?): String {
        return when (this) {
            SHADOWSOCKS -> when (subtype) {
                ConfigSubtype.SSR -> "ShadowsocksR"
                ConfigSubtype.SS2022 -> "Shadowsocks 2022"
                else -> "Shadowsocks"
            }
            PROXY -> when (subtype) {
                ConfigSubtype.HTTP -> "HTTP"
                else -> "SOCKS"
            }
            else -> displayName
        }
    }

    /** Transport/output type name used when generating a sing-box outbound. */
    fun singBoxOutboundType(subtype: ConfigSubtype?): String {
        return when (this) {
            // SSH and DNSTT never reach the sing-box generator; returning a
            // descriptive type keeps error messages honest.
            DNSTT -> "dnstt"
            SSH -> "ssh"
            VLESS -> "vless"
            VMESS -> "vmess"
            TROJAN -> "trojan"
            SHADOWSOCKS -> when (subtype) {
                ConfigSubtype.SSR -> "shadowsocksr"
                else -> "shadowsocks"
            }
            HYSTERIA2 -> "hysteria2"
            TUIC -> "tuic"
            WIREGUARD -> "wireguard"
            PROXY -> when (subtype) {
                ConfigSubtype.HTTP -> "http"
                else -> "socks"
            }
            RAW_JSON -> "raw"
        }
    }

    companion object {
        fun fromStored(raw: String?): VpnProtocol? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            return entries.firstOrNull {
                it.name.equals(trimmed, ignoreCase = true) ||
                    it.displayName.equals(trimmed, ignoreCase = true) ||
                    it.shortCode.equals(trimmed, ignoreCase = true)
            }
        }

        /** Protocols whose configuration fields are non-DNSTT, in card order. */
        val NEW_PROTOCOLS: List<VpnProtocol> = entries.filter { it != DNSTT }
    }
}

/** Which tunnel implementation a protocol is executed with. */
@Serializable
enum class VpnCoreEngine {
    /** Existing Go dnstt-client + JSch SSH engine (untouched). */
    DNSTT_SSH,

    /** SSH half of the existing engine, without any DNSTT hop. */
    SSH_ONLY,

    /** Bundled sing-box core, driven through a generated config. */
    SING_BOX,
}

/** Sub-type selected inside the Shadowsocks and Proxy editors. */
@Serializable
enum class ConfigSubtype(
    val displayName: String,
) {
    NONE("Default"),
    SS("Shadowsocks"),
    SSR("ShadowsocksR"),
    SS2022("Shadowsocks 2022"),
    SOCKS("SOCKS"),
    SOCKS4("SOCKS4"),
    HTTP("HTTP"),
    HTTPS("HTTPS");

    /** SOCKS protocol version sing-box must speak for this subtype. */
    val proxySocksVersion: String
        get() = if (this == SOCKS4) "4" else "5"

    /** True when the subtype negotiates TLS with the proxy itself. */
    val proxyUsesTls: Boolean
        get() = this == HTTPS

    companion object {
        fun fromStored(raw: String?): ConfigSubtype {
            if (raw.isNullOrBlank()) return NONE
            return entries.firstOrNull {
                it.name.equals(raw.trim(), ignoreCase = true) ||
                    it.displayName.equals(raw.trim(), ignoreCase = true)
            } ?: NONE
        }

        val SHADOWSOCKS_VARIANTS: List<ConfigSubtype> = listOf(SS, SSR, SS2022)
        val PROXY_VARIANTS: List<ConfigSubtype> = listOf(SOCKS, SOCKS4, HTTP, HTTPS)
    }
}
