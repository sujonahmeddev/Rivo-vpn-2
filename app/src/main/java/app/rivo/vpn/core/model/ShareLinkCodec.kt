package app.rivo.vpn.core.model

import app.rivo.vpn.core.util.Base64Codec
import java.net.URLDecoder
import java.util.Locale

/**
 * Result of parsing a standard share link into an editable configuration.
 *
 * [config] carries the typed fields (`host`, `port`, `username`, `password`)
 * plus `extras`/`protocolData`; the UI only has to copy it into its editor
 * state.
 */
sealed class ShareLinkResult {
    data class Success(val config: VpnConfig) : ShareLinkResult()
    data class Failure(val reason: String) : ShareLinkResult()
}

/**
 * Parser/formatter for the standard share links used by v2ray/sing-box clients:
 * `vless://`, `vmess://`, `trojan://`, `ss://`, `ssr://`, `hysteria2://`
 * (`hy2://`), `tuic://`, `wg://`, `socks://` (`socks5://`) and `http://`
 * proxy links.
 *
 * Everything here is pure Kotlin so it is unit-testable on the JVM.
 */
object ShareLinkCodec {

    fun detectProtocol(raw: String): VpnProtocol? {
        val trimmed = raw.trim()
        val scheme = trimmed.substringBefore("://", missingDelimiterValue = "").lowercase(Locale.US)
        if (scheme.isEmpty()) return null
        return when (scheme) {
            "vless" -> VpnProtocol.VLESS
            "vmess" -> VpnProtocol.VMESS
            "trojan" -> VpnProtocol.TROJAN
            "ss" -> VpnProtocol.SHADOWSOCKS
            "ssr" -> VpnProtocol.SHADOWSOCKS
            "hysteria2", "hy2" -> VpnProtocol.HYSTERIA2
            "tuic" -> VpnProtocol.TUIC
            "wg", "wireguard" -> VpnProtocol.WIREGUARD
            "socks", "socks5", "socks4" -> VpnProtocol.PROXY
            "http", "https" -> VpnProtocol.PROXY
            else -> null
        }
    }

    /**
     * Parse [raw] for [expected].
     *
     * @param expected protocol of the editor performing the paste; a link for a
     *        different protocol is rejected with a clear message instead of
     *        silently producing a broken config.
     */
    fun parse(raw: String, expected: VpnProtocol): ShareLinkResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return ShareLinkResult.Failure("Paste a share link first")
        }
        val detected = detectProtocol(trimmed)
            ?: return ShareLinkResult.Failure(
                "Unsupported link. Expected one of vless://, vmess://, trojan://, ss://, ssr://, " +
                    "hysteria2://, tuic://, wg://, socks:// or http://"
            )
        if (detected != expected) {
            return ShareLinkResult.Failure(
                "This is a ${detected.displayName} link — open the ${detected.displayName} editor to paste it"
            )
        }
        return try {
            val config = when (detected) {
                VpnProtocol.VLESS -> parseVless(trimmed)
                VpnProtocol.VMESS -> parseVmess(trimmed)
                VpnProtocol.TROJAN -> parseTrojan(trimmed)
                VpnProtocol.SHADOWSOCKS -> if (trimmed.lowercase(Locale.US).startsWith("ssr://")) {
                    parseSsr(trimmed)
                } else {
                    parseSs(trimmed)
                }
                VpnProtocol.HYSTERIA2 -> parseHysteria2(trimmed)
                VpnProtocol.TUIC -> parseTuic(trimmed)
                VpnProtocol.WIREGUARD -> parseWireGuard(trimmed)
                VpnProtocol.PROXY -> parseProxy(trimmed)
                else -> return ShareLinkResult.Failure(
                    "${detected.displayName} has no share link format"
                )
            }
            validateParsed(config)
            ShareLinkResult.Success(config)
        } catch (e: IllegalArgumentException) {
            ShareLinkResult.Failure(e.message ?: "Invalid share link")
        } catch (e: Exception) {
            ShareLinkResult.Failure("Invalid share link: ${e.message ?: e::class.java.simpleName}")
        }
    }

    private val uuidRegex = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    )

    /** UUIDs must be real 8-4-4-4-12 values, as the editors validate. */
    private fun requireUuid(value: String, protocolLabel: String) {
        if (!uuidRegex.matches(value.trim())) {
            throw IllegalArgumentException("$protocolLabel UUID must be in 8-4-4-4-12 hexadecimal format")
        }
    }

    private fun validateParsed(config: VpnConfig) {
        if (config.host.isBlank()) {
            throw IllegalArgumentException("The link does not contain a server address")
        }
        if (config.port !in 1..65535) {
            throw IllegalArgumentException("The link contains an invalid port (must be 1-65535)")
        }
    }

    // ------------------------------------------------------------------
    // Formatting
    // ------------------------------------------------------------------

    fun format(config: VpnConfig): String? = when (config.protocol) {
        VpnProtocol.VLESS -> formatVless(config)
        VpnProtocol.VMESS -> formatVmess(config)
        VpnProtocol.TROJAN -> formatTrojan(config)
        VpnProtocol.SHADOWSOCKS -> if (config.effectiveSubtype() == ConfigSubtype.SSR) {
            formatSsr(config)
        } else {
            formatSs(config)
        }
        VpnProtocol.HYSTERIA2 -> formatHysteria2(config)
        VpnProtocol.TUIC -> formatTuic(config)
        VpnProtocol.WIREGUARD -> formatWireGuard(config)
        VpnProtocol.PROXY -> formatProxy(config)
        VpnProtocol.DNSTT, VpnProtocol.SSH, VpnProtocol.RAW_JSON -> null
    }

    // ------------------------------------------------------------------
    // URL helpers
    // ------------------------------------------------------------------

    private class LinkParts(
        val scheme: String,
        val userInfo: String,
        val host: String,
        val port: Int,
        val path: String,
        val query: Map<String, String>,
        val fragment: String,
    )

    /**
     * Splits `scheme://userinfo@host:port/path?query#fragment` without relying
     * on `java.net.URI`, which rejects the characters share links commonly
     * carry in their fragment (remarks often contain `+`, spaces or emoji).
     */
    private fun parseLink(raw: String): LinkParts {
        val scheme = raw.substringBefore("://", "").lowercase(Locale.US)
        require(scheme.isNotEmpty()) { "Missing scheme" }
        var rest = raw.substringAfter("://")

        var fragment = ""
        val hashIdx = rest.indexOf('#')
        if (hashIdx >= 0) {
            fragment = decode(rest.substring(hashIdx + 1))
            rest = rest.substring(0, hashIdx)
        }

        var queryString = ""
        val queryIdx = rest.indexOf('?')
        if (queryIdx >= 0) {
            queryString = rest.substring(queryIdx + 1)
            rest = rest.substring(0, queryIdx)
        }

        val userInfo: String
        val authorityAndPath: String
        val atIdx = rest.lastIndexOf('@')
        if (atIdx >= 0) {
            userInfo = rest.substring(0, atIdx)
            authorityAndPath = rest.substring(atIdx + 1)
        } else {
            userInfo = ""
            authorityAndPath = rest
        }

        val slashIdx = authorityAndPath.indexOf('/')
        val authority = if (slashIdx >= 0) authorityAndPath.substring(0, slashIdx) else authorityAndPath
        val path = if (slashIdx >= 0) authorityAndPath.substring(slashIdx + 1) else ""

        val host: String
        val port: Int
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            require(close > 1) { "Malformed IPv6 address" }
            host = authority.substring(1, close)
            val portPart = authority.substring(close + 1).removePrefix(":")
            port = portPart.toIntOrNull() ?: -1
        } else if (authority.count { it == ':' } == 1) {
            host = authority.substringBefore(':')
            port = authority.substringAfter(':').toIntOrNull() ?: -1
        } else {
            host = authority
            port = -1
        }

        val query = mutableMapOf<String, String>()
        if (queryString.isNotEmpty()) {
            for (pair in queryString.split('&')) {
                if (pair.isEmpty()) continue
                val key = decode(pair.substringBefore('='))
                val value = if (pair.contains('=')) decode(pair.substringAfter('=')) else ""
                if (key.isNotEmpty()) query[key] = value
            }
        }

        return LinkParts(scheme, userInfo, host, port, path, query, fragment)
    }

    private fun decode(value: String): String {
        return try {
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            value
        }
    }

    /** `%`-encoding for link components, keeping IPv6 brackets safe. */
    private fun encode(value: String): String {
        return value.replace("%", "%25")
            .replace(" ", "%20")
            .replace("#", "%23")
            .replace("&", "%26")
            .replace("?", "%3F")
            .replace("=", "%3D")
            .replace("+", "%2B")
    }

    private fun buildQuery(params: List<Pair<String, String?>>): String {
        val parts = params.mapNotNull { (key, value) ->
            if (value.isNullOrBlank()) null else "$key=${encode(value)}"
        }
        return if (parts.isEmpty()) "" else "?" + parts.joinToString("&")
    }

    private fun buildFragment(remarks: String): String =
        if (remarks.isBlank()) "" else "#${encode(remarks)}"

    private fun splitHostPort(authority: String, defaultPort: Int): Pair<String, Int> {
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            require(close > 1) { "Malformed IPv6 address" }
            val host = authority.substring(1, close)
            val rest = authority.substring(close + 1).removePrefix(":")
            return host to (rest.toIntOrNull() ?: defaultPort)
        }
        if (authority.count { it == ':' } == 1) {
            val host = authority.substringBefore(':')
            val port = authority.substringAfter(':').toIntOrNull() ?: defaultPort
            return host to port
        }
        return authority to defaultPort
    }

    private fun base64DecodeFlexible(input: String): String {
        return Base64Codec.decodeToStringOrNull(input)
            ?: throw IllegalArgumentException("Link contains invalid base64 data")
    }

    private fun base64UrlEncode(value: String): String {
        return Base64Codec.encodeUrlSafe(value.toByteArray(Charsets.UTF_8))
            .trimEnd('=')
    }

    private fun base64Encode(value: String): String {
        return Base64Codec.encodeToStringUtf8(value)
    }

    // ------------------------------------------------------------------
    // VLESS
    // ------------------------------------------------------------------

    internal fun parseVless(raw: String): VpnConfig {
        val parts = parseLink(raw)
        val uuid = decode(parts.userInfo)
        if (uuid.isBlank()) throw IllegalArgumentException("VLESS link is missing its UUID")
        requireUuid(uuid, "VLESS")
        val security = parts.query["security"]?.lowercase(Locale.US)?.ifBlank { null }
            ?: if (parts.port == 443) "tls" else "none"
        val data = mutableMapOf(
            VpnConfig.KEY_UUID to uuid,
            VpnConfig.KEY_TRANSPORT to (parts.query["type"] ?: "tcp").ifBlank { "tcp" },
            VpnConfig.KEY_SECURITY to security,
        )
        parts.query["flow"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_FLOW] = it }
        parts.query["sni"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_SNI] = it }
        parts.query["fp"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_FINGERPRINT] = it }
        parts.query["pbk"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_REALITY_PUBLIC_KEY] = it }
        parts.query["sid"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_REALITY_SHORT_ID] = it }
        // Keep transport tuning we do not surface in the UI so a round trip
        // through the editor does not lose it.
        parts.query["path"]?.takeIf { it.isNotBlank() }?.let { data[KEY_EXTRA_PATH] = it }
        parts.query["host"]?.takeIf { it.isNotBlank() }?.let { data[KEY_EXTRA_HOST_HEADER] = it }
        parts.query["serviceName"]?.takeIf { it.isNotBlank() }?.let { data[KEY_EXTRA_SERVICE_NAME] = it }
        parts.query["alpn"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_ALPN] = it }

        val defaultName = if (parts.host.isNotBlank()) parts.host else "VLESS"
        return VpnConfig(
            name = parts.fragment.ifBlank { defaultName },
            protocol = VpnProtocol.VLESS,
            host = parts.host,
            port = parts.port,
            protocolData = data,
        )
    }

    internal fun formatVless(config: VpnConfig): String {
        val query = buildQuery(
            listOf(
                "type" to config.transport,
                "security" to config.security,
                "flow" to config.flow,
                "sni" to config.sni,
                "fp" to config.fingerprint,
                "pbk" to config.realityPublicKey,
                "sid" to config.realityShortId,
                "path" to config.data(KEY_EXTRA_PATH),
                "host" to config.data(KEY_EXTRA_HOST_HEADER),
                "serviceName" to config.data(KEY_EXTRA_SERVICE_NAME),
                "alpn" to config.alpn,
            )
        )
        return "vless://${encode(config.uuid)}@${Formatters.formatHostPort(config.host, config.port)}" +
            query + buildFragment(config.name)
    }

    // ------------------------------------------------------------------
    // VMess
    // ------------------------------------------------------------------

    internal fun parseVmess(raw: String): VpnConfig {
        val payload = raw.substringAfter("://").substringBefore('#').trim()
        if (payload.isEmpty()) throw IllegalArgumentException("VMess link is empty")
        val json = if (payload.startsWith("{")) {
            payload
        } else {
            base64DecodeFlexible(payload)
        }
        val map = LinkJsonObject.parse(json)
            ?: throw IllegalArgumentException("VMess link payload is not a JSON object")

        fun str(vararg keys: String): String {
            for (key in keys) {
                val value = map.string(key)
                if (value.isNotBlank()) return value
            }
            return ""
        }

        val host = str("add", "address", "server")
        if (host.isBlank()) throw IllegalArgumentException("VMess link is missing its address")
        val port = str("port").toIntOrNull() ?: throw IllegalArgumentException("VMess link has an invalid port")
        val uuid = str("id", "uuid")
        if (uuid.isBlank()) throw IllegalArgumentException("VMess link is missing its user ID")
        val tls = str("tls")
        val data = mutableMapOf(
            VpnConfig.KEY_UUID to uuid,
            VpnConfig.KEY_ALTER_ID to str("aid", "alterId").ifBlank { "0" },
            VpnConfig.KEY_ENCRYPT_METHOD to str("scy", "security").ifBlank { "auto" },
            VpnConfig.KEY_TRANSPORT to str("net").ifBlank { "tcp" },
            VpnConfig.KEY_TLS_TYPE to tls.ifBlank { "none" },
        )
        if (tls.equals("tls", ignoreCase = true)) {
            data[VpnConfig.KEY_SECURITY] = "tls"
        }
        str("sni", "serverName").takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_SNI] = it }
        str("fp").takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_FINGERPRINT] = it }
        str("path").takeIf { it.isNotBlank() }?.let { data[KEY_EXTRA_PATH] = it }
        str("host").takeIf { it.isNotBlank() }?.let { data[KEY_EXTRA_HOST_HEADER] = it }
        str("alpn").takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_ALPN] = it }

        return VpnConfig(
            name = str("ps", "remarks", "remark").ifBlank { host },
            protocol = VpnProtocol.VMESS,
            host = host,
            port = port,
            protocolData = data,
        )
    }

    internal fun formatVmess(config: VpnConfig): String {
        val fields = linkedMapOf(
            "v" to "2",
            "ps" to config.name,
            "add" to config.host,
            "port" to config.port.toString(),
            "id" to config.uuid,
            "aid" to config.alterId,
            "scy" to config.encryptMethod,
            "net" to config.transport,
            "type" to config.headerType.ifBlank { "none" },
            "host" to config.data(KEY_EXTRA_HOST_HEADER),
            "path" to config.data(KEY_EXTRA_PATH),
            "tls" to config.tlsType,
            "sni" to config.sni,
            "alpn" to config.alpn,
            "fp" to config.fingerprint,
        )
        return "vmess://" + base64Encode(LinkJsonObject.write(fields))
    }

    // ------------------------------------------------------------------
    // Trojan
    // ------------------------------------------------------------------

    internal fun parseTrojan(raw: String): VpnConfig {
        val parts = parseLink(raw)
        val password = decode(parts.userInfo)
        if (password.isBlank()) throw IllegalArgumentException("Trojan link is missing its password")
        val data = mutableMapOf<String, String>()
        val security = parts.query["security"]?.lowercase(Locale.US) ?: "tls"
        data[VpnConfig.KEY_SECURITY] = security
        data[VpnConfig.KEY_TLS_TYPE] = security
        data[VpnConfig.KEY_TRANSPORT] = (parts.query["type"] ?: "tcp").ifBlank { "tcp" }
        parts.query["sni"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_SNI] = it }
        parts.query["fp"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_FINGERPRINT] = it }
        parts.query["headerType"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_HEADER_TYPE] = it }
        parts.query["path"]?.takeIf { it.isNotBlank() }?.let { data[KEY_EXTRA_PATH] = it }
        parts.query["host"]?.takeIf { it.isNotBlank() }?.let { data[KEY_EXTRA_HOST_HEADER] = it }
        parts.query["alpn"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_ALPN] = it }

        return VpnConfig(
            name = parts.fragment.ifBlank { parts.host },
            protocol = VpnProtocol.TROJAN,
            host = parts.host,
            port = parts.port,
            password = password,
            protocolData = data,
        )
    }

    internal fun formatTrojan(config: VpnConfig): String {
        val query = buildQuery(
            listOf(
                "security" to config.security.ifBlank { "tls" },
                "type" to config.transport,
                "headerType" to config.headerType.ifBlank { "none" },
                "sni" to config.sni,
                "fp" to config.fingerprint,
                "alpn" to config.alpn,
                "path" to config.data(KEY_EXTRA_PATH),
                "host" to config.data(KEY_EXTRA_HOST_HEADER),
            )
        )
        return "trojan://${encode(config.password)}@${Formatters.formatHostPort(config.host, config.port)}" +
            query + buildFragment(config.name)
    }

    // ------------------------------------------------------------------
    // Shadowsocks / ShadowsocksR
    // ------------------------------------------------------------------

    internal fun parseSs(raw: String): VpnConfig {
        var body = raw.trim().removePrefix("ss://").substringBefore('#')
        var remarks = ""
        val hashIdx = raw.indexOf('#')
        if (hashIdx >= 0) remarks = decode(raw.substring(hashIdx + 1))
        // Legacy SIP002 variant: ss://base64(method:password@host:port)
        if (!body.contains("@") && !body.contains("/?")) {
            body = base64DecodeFlexible(body)
        }

        var queryString = ""
        val queryIdx = body.indexOf('?')
        if (queryIdx >= 0) {
            queryString = body.substring(queryIdx + 1)
            body = body.substring(0, queryIdx)
        }

        val authority: String
        val userInfo: String
        val atIdx = body.lastIndexOf('@')
        if (atIdx < 0) {
            // Fully base64 payload without '@' after decode: try again
            val decoded = base64DecodeFlexible(body)
            if (!decoded.contains("@")) throw IllegalArgumentException("Shadowsocks link is missing its credentials")
            userInfo = decoded.substringBeforeLast('@')
            authority = decoded.substringAfterLast('@')
        } else {
            val rawUserInfo = body.substring(0, atIdx)
            authority = body.substring(atIdx + 1)
            userInfo = if (rawUserInfo.contains(":")) {
                decode(rawUserInfo)
            } else {
                base64DecodeFlexible(rawUserInfo)
            }
        }

        if (!userInfo.contains(":")) {
            throw IllegalArgumentException("Shadowsocks link is missing method:password")
        }
        val method = userInfo.substringBefore(':').trim()
        val password = userInfo.substringAfter(':')
        if (method.isEmpty()) throw IllegalArgumentException("Shadowsocks link is missing its method")

        val (host, port) = splitHostPort(authority, -1)
        if (host.isBlank()) throw IllegalArgumentException("Shadowsocks link is missing its address")

        val data = mutableMapOf(VpnConfig.KEY_SS_METHOD to method)
        if (queryString.isNotEmpty()) {
            for (pair in queryString.split('&')) {
                val key = pair.substringBefore('=').lowercase(Locale.US)
                val value = decode(pair.substringAfter('=', ""))
                when (key) {
                    "plugin" -> {
                        data["plugin"] = value
                        // SIP002 plugin args are `plugin=name;opts`; keep them
                        // opaque so a re-export does not lose the plugin.
                    }
                    "outline" -> data["outline"] = value
                }
            }
        }

        return VpnConfig(
            name = remarks.ifBlank { host },
            protocol = VpnProtocol.SHADOWSOCKS,
            host = host,
            port = port,
            password = password,
            subtype = if (method.startsWith("2022-")) ConfigSubtype.SS2022 else ConfigSubtype.SS,
            protocolData = data,
        )
    }

    internal fun formatSs(config: VpnConfig): String {
        val userInfo = base64UrlEncode("${config.ssMethod}:${config.password}")
        val hostPort = Formatters.formatHostPort(config.host, config.port)
        val plugin = config.data("plugin")
        val query = if (plugin.isBlank()) "" else "?plugin=${encode(plugin)}"
        return "ss://$userInfo@$hostPort$query${buildFragment(config.name)}"
    }

    internal fun parseSsr(raw: String): VpnConfig {
        val payload = raw.trim().removePrefix("ssr://").substringBefore('#')
        if (payload.isEmpty()) throw IllegalArgumentException("ShadowsocksR link is empty")
        val decoded = base64DecodeFlexible(payload)
        val main = decoded.substringBefore("/?")
        val queryString = if (decoded.contains("/?")) decoded.substringAfter("/?") else ""

        val segments = main.split(':')
        if (segments.size < 6) throw IllegalArgumentException("ShadowsocksR link is malformed")
        val host = segments[0]
        val port = segments[1].toIntOrNull() ?: throw IllegalArgumentException("ShadowsocksR link has an invalid port")
        val protocol = segments[2]
        val method = segments[3]
        val obfs = segments[4]
        val password = base64DecodeFlexible(segments[5])

        val params = mutableMapOf<String, String>()
        if (queryString.isNotEmpty()) {
            for (pair in queryString.split('&')) {
                if (!pair.contains('=')) continue
                val key = pair.substringBefore('=')
                val value = base64DecodeFlexible(pair.substringAfter('='))
                params[key] = value
            }
        }

        val data = mutableMapOf(
            VpnConfig.KEY_SS_METHOD to method,
            VpnConfig.KEY_SSR_PROTOCOL to protocol,
            VpnConfig.KEY_SSR_OBFS to obfs,
        )
        params["protoparam"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_SSR_PROTOCOL_PARAM] = it }
        params["obfsparam"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_SSR_OBFS_PARAM] = it }

        return VpnConfig(
            name = params["remarks"].orEmpty().ifBlank { host },
            protocol = VpnProtocol.SHADOWSOCKS,
            host = host,
            port = port,
            password = password,
            subtype = ConfigSubtype.SSR,
            protocolData = data,
        )
    }

    internal fun formatSsr(config: VpnConfig): String {
        val main = listOf(
            config.host,
            config.port.toString(),
            config.ssrProtocol,
            config.ssMethod,
            config.ssrObfs,
            base64UrlEncode(config.password),
        ).joinToString(":")
        val params = mutableListOf<String>()
        if (config.ssrProtocolParam.isNotBlank()) {
            params += "protoparam=${base64UrlEncode(config.ssrProtocolParam)}"
        }
        if (config.ssrObfsParam.isNotBlank()) {
            params += "obfsparam=${base64UrlEncode(config.ssrObfsParam)}"
        }
        if (config.name.isNotBlank()) {
            params += "remarks=${base64UrlEncode(config.name)}"
        }
        val payload = if (params.isEmpty()) main else "$main/?${params.joinToString("&")}"
        return "ssr://" + base64UrlEncode(payload)
    }

    // ------------------------------------------------------------------
    // Hysteria2
    // ------------------------------------------------------------------

    internal fun parseHysteria2(raw: String): VpnConfig {
        val parts = parseLink(raw)
        val userInfo = decode(parts.userInfo)
        val password = if (userInfo.contains(":")) userInfo.substringAfter(':') else userInfo
        if (password.isBlank()) throw IllegalArgumentException("Hysteria2 link is missing its password")
        val data = mutableMapOf(VpnConfig.KEY_SECURITY to "tls")
        parts.query["sni"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_SNI] = it }
        parts.query["obfs"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_OBFS] = it }
        parts.query["obfs-password"]?.takeIf { it.isNotBlank() }
            ?.let { data[VpnConfig.KEY_OBFS_PASSWORD] = it }
        parts.query["insecure"]?.takeIf { it.isNotBlank() }?.let { data["insecure"] = it }
        parts.query["alpn"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_ALPN] = it }

        return VpnConfig(
            name = parts.fragment.ifBlank { parts.host },
            protocol = VpnProtocol.HYSTERIA2,
            host = parts.host,
            port = if (parts.port > 0) parts.port else 443,
            password = password,
            protocolData = data,
        )
    }

    internal fun formatHysteria2(config: VpnConfig): String {
        val query = buildQuery(
            listOf(
                "sni" to config.sni,
                "obfs" to config.obfs.takeIf { it != "none" },
                "obfs-password" to config.obfsPassword,
                "alpn" to config.alpn,
                "insecure" to config.data("insecure"),
            )
        )
        return "hysteria2://${encode(config.password)}@${Formatters.formatHostPort(config.host, config.port)}" +
            query + buildFragment(config.name)
    }

    // ------------------------------------------------------------------
    // TUIC
    // ------------------------------------------------------------------

    internal fun parseTuic(raw: String): VpnConfig {
        val parts = parseLink(raw)
        val userInfo = decode(parts.userInfo)
        if (userInfo.isBlank()) throw IllegalArgumentException("TUIC link is missing its UUID")
        val uuid: String
        val password: String
        if (userInfo.contains(":")) {
            uuid = userInfo.substringBefore(':')
            password = userInfo.substringAfter(':')
        } else {
            uuid = userInfo
            password = ""
        }
        requireUuid(uuid, "TUIC")
        val data = mutableMapOf(
            VpnConfig.KEY_UUID to uuid,
            VpnConfig.KEY_CONGESTION to (parts.query["congestion_control"] ?: "bbr"),
        )
        parts.query["alpn"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_ALPN] = it }
        parts.query["sni"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_SNI] = it }
        parts.query["allow_insecure"]?.takeIf { it.isNotBlank() }?.let { data["insecure"] = it }

        return VpnConfig(
            name = parts.fragment.ifBlank { parts.host },
            protocol = VpnProtocol.TUIC,
            host = parts.host,
            port = if (parts.port > 0) parts.port else 443,
            password = password,
            protocolData = data,
        )
    }

    internal fun formatTuic(config: VpnConfig): String {
        val credentials = if (config.password.isBlank()) {
            encode(config.uuid)
        } else {
            "${encode(config.uuid)}:${encode(config.password)}"
        }
        val query = buildQuery(
            listOf(
                "congestion_control" to config.congestionControl,
                "alpn" to config.alpn,
                "sni" to config.sni,
                "allow_insecure" to config.data("insecure"),
            )
        )
        return "tuic://$credentials@${Formatters.formatHostPort(config.host, config.port)}" +
            query + buildFragment(config.name)
    }

    // ------------------------------------------------------------------
    // WireGuard
    // ------------------------------------------------------------------

    internal fun parseWireGuard(raw: String): VpnConfig {
        val parts = parseLink(raw)
        // wg://privateKey@host:port?publickey=..&presharedkey=..&address=..&mtu=..&sni=
        val privateKey = decode(parts.userInfo)
        if (privateKey.isBlank()) throw IllegalArgumentException("WireGuard link is missing its private key")
        val peerKey = parts.query["publickey"]?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("WireGuard link is missing the peer public key")
        val data = mutableMapOf(
            VpnConfig.KEY_PEER_PUBLIC_KEY to peerKey,
            VpnConfig.KEY_LOCAL_ADDRESS to (parts.query["address"] ?: "10.7.0.2/32"),
        )
        parts.query["presharedkey"]?.takeIf { it.isNotBlank() }
            ?.let { data[VpnConfig.KEY_PRESHARED_KEY] = it }
        parts.query["mtu"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_WIREGUARD_MTU] = it }
        parts.query["sni"]?.takeIf { it.isNotBlank() }?.let { data[VpnConfig.KEY_SNI] = it }

        return VpnConfig(
            name = parts.fragment.ifBlank { parts.host },
            protocol = VpnProtocol.WIREGUARD,
            host = parts.host,
            port = if (parts.port > 0) parts.port else 51820,
            password = privateKey,
            protocolData = data,
        )
    }

    internal fun formatWireGuard(config: VpnConfig): String {
        val query = buildQuery(
            listOf(
                "publickey" to config.peerPublicKey,
                "presharedkey" to config.presharedKey,
                "address" to config.localAddress,
                "mtu" to config.wireGuardMtu.toString(),
                "sni" to config.sni,
            )
        )
        return "wg://${encode(config.password)}@${Formatters.formatHostPort(config.host, config.port)}" +
            query + buildFragment(config.name)
    }

    // ------------------------------------------------------------------
    // SOCKS / HTTP proxy
    // ------------------------------------------------------------------

    internal fun parseProxy(raw: String): VpnConfig {
        val parts = parseLink(raw)
        val subtype = if (parts.scheme == "http" || parts.scheme == "https") {
            ConfigSubtype.HTTP
        } else {
            ConfigSubtype.SOCKS
        }
        val userInfo = decode(parts.userInfo)
        val username = if (userInfo.contains(":")) userInfo.substringBefore(':') else userInfo
        val password = if (userInfo.contains(":")) userInfo.substringAfter(':') else ""
        if (parts.port !in 1..65535) {
            throw IllegalArgumentException("Proxy link is missing a valid port")
        }
        return VpnConfig(
            name = parts.fragment.ifBlank { parts.host },
            protocol = VpnProtocol.PROXY,
            host = parts.host,
            port = parts.port,
            username = username,
            password = password,
            subtype = subtype,
            protocolData = mapOf(
                VpnConfig.KEY_SECURITY to if (subtype == ConfigSubtype.HTTP && parts.scheme == "https") "tls" else "none",
            ),
        )
    }

    internal fun formatProxy(config: VpnConfig): String {
        val http = config.effectiveSubtype() == ConfigSubtype.HTTP
        val scheme = if (http && config.security == "tls") "https" else if (http) "http" else "socks"
        val credentials = when {
            config.username.isBlank() -> ""
            config.password.isBlank() -> "${encode(config.username)}@"
            else -> "${encode(config.username)}:${encode(config.password)}@"
        }
        return "$scheme://$credentials${Formatters.formatHostPort(config.host, config.port)}" +
            buildFragment(config.name)
    }

    // Transport tuning keys that the editors do not expose but share links
    // commonly carry; they live in protocolData so nothing is silently lost.
    private const val KEY_EXTRA_PATH = "path"
    private const val KEY_EXTRA_HOST_HEADER = "hostHeader"
    private const val KEY_EXTRA_SERVICE_NAME = "serviceName"
}
