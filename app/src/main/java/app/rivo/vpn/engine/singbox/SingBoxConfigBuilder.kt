package app.rivo.vpn.engine.singbox

import app.rivo.vpn.core.json.JsonNode
import app.rivo.vpn.core.json.SimpleJson
import app.rivo.vpn.core.json.SimpleJson.obj
import app.rivo.vpn.core.json.SimpleJson.putIfNotBlank
import app.rivo.vpn.core.json.SimpleJson.str
import app.rivo.vpn.core.model.ConfigSubtype
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol

/**
 * Builds the sing-box configuration document for every sing-box backed
 * protocol, at connect time, from the stored typed fields.
 *
 * The document is deliberately small: a TUN-free `mixed` inbound on loopback
 * (the app already owns the Android TUN interface and relays packets through
 * its existing [app.rivo.vpn.net.relay.TunPacketRelay]), the protocol outbound
 * and a catch-all route that sends everything through it. That keeps kill
 * switch, per-app routing, split tunnelling and the log pipeline in the
 * existing code paths.
 */
object SingBoxConfigBuilder {

    /** Loopback port the generated `mixed` inbound listens on. */
    const val DEFAULT_INBOUND_PORT = 20808

    const val OUTBOUND_TAG = "rivo-out"
    const val INBOUND_TAG = "rivo-in"
    const val DNS_TAG = "rivo-dns"

    data class BuildResult(
        val json: String,
        val inboundPort: Int,
        /** Domain the core must be able to dial before we call it ready. */
        val readinessHost: String,
        val readinessPort: Int,
    )

    sealed class BuildOutcome {
        data class Success(val result: BuildResult) : BuildOutcome()
        data class Failure(val message: String) : BuildOutcome()
    }

    fun build(
        config: VpnConfig,
        inboundPort: Int = DEFAULT_INBOUND_PORT,
        dnsServer: String = "1.1.1.1",
    ): BuildOutcome {
        if (config.protocol == VpnProtocol.DNSTT || config.protocol == VpnProtocol.SSH) {
            return BuildOutcome.Failure(
                if (config.locked) {
                    "This configuration is handled by the built-in engine"
                } else {
                    "${config.protocol.displayName} is handled by the built-in SSH engine, not sing-box"
                }
            )
        }
        if (config.protocol == VpnProtocol.RAW_JSON) {
            return buildRaw(config, inboundPort, dnsServer)
        }
        val outbound = runCatching { outboundFor(config) }.getOrElse { err ->
            return BuildOutcome.Failure(
                err.message ?: if (config.locked) {
                    "Could not build the outbound"
                } else {
                    "Could not build the ${config.protocol.displayName} outbound"
                }
            )
        }

        val document = document(
            outbound = outbound,
            inboundPort = inboundPort,
            asEndpoint = config.protocol == VpnProtocol.WIREGUARD,
            dnsServer = dnsServer,
        )
        return BuildOutcome.Success(
            BuildResult(
                json = SimpleJson.write(document, pretty = true),
                inboundPort = inboundPort,
                readinessHost = readinessDomain(config),
                readinessPort = readinessPort(config),
            )
        )
    }

    /**
     * RAW config: the user's document runs as-is.
     *
     * This app owns the Android TUN interface, so a pasted configuration that
     * declares its own `tun` inbound would fight the relay for packets. Those
     * inbound entries are removed and a loopback `mixed` inbound (plus a
     * catch-all route if the document has none) is added, which is the minimum
     * needed for the app to be able to drive it. Everything else — outbounds,
     * DNS, route rules, experimental block — is passed through untouched.
     */
    private fun buildRaw(config: VpnConfig, inboundPort: Int, dnsServer: String): BuildOutcome {
        val raw = config.rawJson
        if (raw.isBlank()) return BuildOutcome.Failure("RAW config is empty — paste a sing-box JSON document")
        val root = SimpleJson.parseOrNull(raw)
            ?: return BuildOutcome.Failure("RAW config is not valid JSON")
        if (root !is JsonNode.Obj) {
            return BuildOutcome.Failure("RAW config must be a JSON object")
        }
        val outbounds = root.arr("outbounds")
        val endpoints = root.arr("endpoints")
        if ((outbounds == null || outbounds.size == 0) && (endpoints == null || endpoints.size == 0)) {
            return BuildOutcome.Failure("RAW config must declare at least one outbound")
        }

        var doc = root
        // Replace any TUN/redirect inbound or colliding Rivo inbound tag: the Android TUN belongs to Rivo.
        val originalInbounds = root.arr("inbounds")
        val keptInbounds = originalInbounds?.items?.filter { item ->
            val obj = item as? JsonNode.Obj
            val type = obj?.str("type") ?: ""
            val tag = obj?.str("tag") ?: ""
            type != "tun" && type != "redirect" && type != "tproxy" && tag != INBOUND_TAG
        }.orEmpty()
        val inboundList = keptInbounds.toMutableList()
        inboundList += mixedInbound(inboundPort)
        doc = doc.with("inbounds", JsonNode.Arr(inboundList))

        val fallbackFinal = firstTag(outbounds) ?: firstTag(endpoints) ?: "direct"
        var route = doc.obj("route") ?: obj()
        if (route.str("final").isNullOrBlank()) {
            route = route.with("final", str(fallbackFinal))
        }
        if (doc["dns"] == null) {
            // sing-box 1.14 requires a typed DNS server + default_domain_resolver
            // whenever an outbound dials a domain name. Add one only if omitted.
            doc = doc.with("dns", defaultDnsBlock(dnsServer))
            if (route["default_domain_resolver"] == null) {
                route = route.with("default_domain_resolver", str(DNS_TAG))
            }
        }
        doc = doc.with("route", route)
        if (doc.obj("log") == null) {
            doc = doc.with("log", obj("level" to str("info")))
        }

        val (rawHost, rawPort) = rawReadinessTarget(doc) ?: ("1.1.1.1" to 443)
        return BuildOutcome.Success(
            BuildResult(
                json = SimpleJson.write(doc, pretty = true),
                inboundPort = inboundPort,
                readinessHost = rawHost,
                readinessPort = rawPort,
            )
        )
    }

    /** First dialable server declared by a RAW document (outbound or endpoint). */
    internal fun rawReadinessTarget(doc: JsonNode.Obj): Pair<String, Int>? {
        for (item in doc.arr("outbounds")?.items.orEmpty()) {
            val obj = item as? JsonNode.Obj ?: continue
            val host = obj.str("server") ?: continue
            val port = obj.int("server_port") ?: continue
            if (host.isNotBlank() && port in 1..65535) return host to port
        }
        for (item in doc.arr("endpoints")?.items.orEmpty()) {
            val obj = item as? JsonNode.Obj ?: continue
            val peer = obj.arr("peers")?.items?.firstOrNull() as? JsonNode.Obj ?: continue
            val host = peer.str("address") ?: continue
            val port = peer.int("port") ?: continue
            if (host.isNotBlank() && port in 1..65535) return host to port
        }
        return null
    }

    private fun firstTag(array: JsonNode.Arr?): String? {
        for (item in array?.items.orEmpty()) {
            val obj = item as? JsonNode.Obj ?: continue
            val tag = obj.str("tag")
            if (!tag.isNullOrBlank()) return tag
        }
        return null
    }

    private fun sanitizeDnsIp(raw: String): String {
        val clean = raw.trim().removePrefix("[").removeSuffix("]")
        return if (Formatters.isIpv4Literal(clean) || Formatters.isIpv6Literal(clean)) clean else "1.1.1.1"
    }

    private fun defaultDnsBlock(dnsServer: String): JsonNode.Obj = obj(
        "servers" to SimpleJson.arr(
            obj(
                "tag" to str(DNS_TAG),
                "type" to str("udp"),
                "server" to str(sanitizeDnsIp(dnsServer)),
            ),
        ),
        "final" to str(DNS_TAG),
    )

    /** Complete document for a generated single-protocol configuration. */
    fun document(
        outbound: JsonNode.Obj,
        inboundPort: Int,
        asEndpoint: Boolean = false,
        dnsServer: String = "1.1.1.1",
    ): JsonNode.Obj {
        val tail = mutableListOf<JsonNode>()
        if (!asEndpoint) tail += outbound
        tail += obj("type" to str("direct"), "tag" to str("direct"))
        // WireGuard is an endpoint (its outbound form was removed in sing-box
        // 1.13); every document still carries an outbounds list so the structure is
        // predictable for the validator and for RAW configs.
        val endpoints = if (asEndpoint) SimpleJson.arrOf(listOf(outbound)) else null
        return obj(
            "log" to obj(
                "level" to str("info"),
                "timestamp" to SimpleJson.bool(true),
            ),
            "dns" to defaultDnsBlock(dnsServer),
            "inbounds" to SimpleJson.arr(mixedInbound(inboundPort)),
            "outbounds" to SimpleJson.arrOf(tail),
            "endpoints" to endpoints,
            "route" to obj(
                "final" to str(OUTBOUND_TAG),
                "default_domain_resolver" to str(DNS_TAG),
                "auto_detect_interface" to SimpleJson.bool(false),
            ),
            "experimental" to obj(
                "cache_file" to obj("enabled" to SimpleJson.bool(false)),
            ),
        )
    }

    private fun mixedInbound(port: Int): JsonNode.Obj = obj(
        "type" to str("mixed"),
        "tag" to str(INBOUND_TAG),
        "listen" to str("127.0.0.1"),
        "listen_port" to SimpleJson.num(port),
        "set_system_proxy" to SimpleJson.bool(false),
    )

    // ------------------------------------------------------------------
    // Per-protocol outbounds
    // ------------------------------------------------------------------

    fun outboundFor(config: VpnConfig): JsonNode.Obj {
        return when (config.protocol) {
            VpnProtocol.VLESS -> vless(config)
            VpnProtocol.VMESS -> vmess(config)
            VpnProtocol.TROJAN -> trojan(config)
            VpnProtocol.SHADOWSOCKS -> if (config.effectiveSubtype() == ConfigSubtype.SSR) {
                throw IllegalArgumentException(
                    "ShadowsocksR is not supported by the bundled sing-box core"
                )
            } else {
                shadowsocks(config)
            }
            VpnProtocol.HYSTERIA2 -> hysteria2(config)
            VpnProtocol.TUIC -> tuic(config)
            VpnProtocol.WIREGUARD -> wireguardEndpoint(config)
            VpnProtocol.PROXY -> proxy(config)
            VpnProtocol.RAW_JSON -> throw IllegalArgumentException("RAW configs supply their own outbounds")
            VpnProtocol.DNSTT, VpnProtocol.SSH ->
                throw IllegalArgumentException(
                    if (config.locked) "This configuration does not use sing-box"
                    else "${config.protocol.displayName} does not use sing-box"
                )
        }
    }

    private fun base(config: VpnConfig, type: String): JsonNode.Obj {
        // coerceIn used to turn 0 or 70000 into a different port without saying so.
        if (config.port !in 1..65535) {
            throw IllegalArgumentException("Port must be 1-65535 (got ${config.port})")
        }
        return obj(
            "type" to str(type),
            "tag" to str(OUTBOUND_TAG),
            "server" to str(config.host.trim()),
            "server_port" to SimpleJson.num(config.port),
        )
    }

    private fun tls(config: VpnConfig, requireTls: Boolean = false): JsonNode.Obj? {
        val security = config.security.lowercase()
        val tlsType = config.tlsType.lowercase()
        // An HTTPS proxy negotiates TLS with the proxy itself, whatever the generic
        // security field says.
        val required = requireTls || config.effectiveSubtype().proxyUsesTls
        // TLS is on when the protocol mandates it (Trojan/Hysteria2/TUIC), when
        // the user picked TLS/Reality, or when the VMess TLS type says so.
        val enabled = security == "reality" || security == "tls" || tlsType == "tls" || required
        if (!enabled) return null

        var node = obj("enabled" to SimpleJson.bool(true))
        if (config.sni.isNotBlank()) node = node.with("server_name", str(config.sni))
        if (config.alpn.isNotBlank()) {
            node = node.with(
                "alpn",
                SimpleJson.arrOf(config.alpn.split(',').map { str(it.trim()) }.filter { it.value.isNotBlank() }),
            )
        }
        // Certificate verification may only be relaxed when the user explicitly
        // asked for it through the visible setting. It used to be read from a raw
        // `insecure` key that no field in the app wrote, so an imported document
        // could silently disable verification with nothing shown on screen.
        if (config.tlsInsecureAllowed) {
            node = node.with("insecure", SimpleJson.bool(true))
        }
        val fp = config.fingerprint.trim().ifBlank {
            if (security == "reality") "chrome" else ""
        }
        if (fp.isNotBlank()) {
            node = node.with(
                "utls",
                obj(
                    "enabled" to SimpleJson.bool(true),
                    "fingerprint" to str(fp),
                ),
            )
        }
        if (security == "reality") {
            if (config.realityPublicKey.isBlank()) {
                throw IllegalArgumentException("Reality requires a public key")
            }
            node = node.with(
                "reality",
                obj(
                    "enabled" to SimpleJson.bool(true),
                    "public_key" to str(config.realityPublicKey),
                    "short_id" to str(config.realityShortId.ifBlank { "" }),
                ),
            )
        }
        return node
    }

    private fun transport(config: VpnConfig): JsonNode.Obj? {
        val effectiveTransport = config.data(VpnConfig.KEY_TRANSPORT)
            .ifBlank { config.transferProtocol }
            .ifBlank { "tcp" }
            .lowercase()
        return when (effectiveTransport) {
            "ws", "websocket" -> obj(
                "type" to str("ws"),
                "path" to str(config.data("path").ifBlank { "/" }),
                "headers" to obj(
                    "Host" to str(config.data("hostHeader").ifBlank { config.serverName }),
                ),
            )
            "grpc" -> obj(
                "type" to str("grpc"),
                "service_name" to str(config.data("serviceName").ifBlank { config.data("path") }),
            )
            "httpupgrade" -> obj(
                "type" to str("httpupgrade"),
                "host" to str(config.data("hostHeader").ifBlank { config.serverName }),
                "path" to str(config.data("path").ifBlank { "/" }),
            )
            "http" -> obj(
                "type" to str("http"),
                "host" to SimpleJson.arr(str(config.data("hostHeader").ifBlank { config.serverName })),
                "path" to str(config.data("path").ifBlank { "/" }),
            )
            "quic" -> obj("type" to str("quic"))
            else -> null
        }
    }

    private fun vless(config: VpnConfig): JsonNode.Obj {
        if (config.uuid.isBlank()) throw IllegalArgumentException("VLESS requires a UUID")
        var node = base(config, "vless").with("uuid", str(config.uuid))
        if (config.flow.isNotBlank()) node = node.with("flow", str(config.flow))
        transport(config)?.let { node = node.with("transport", it) }
        tls(config)?.let { node = node.with("tls", it) }
        return node
    }

    private val VMESS_CIPHERS = setOf("auto", "aes-128-gcm", "chacha20-poly1305", "none", "zero")

    private fun vmess(config: VpnConfig): JsonNode.Obj {
        if (config.uuid.isBlank()) throw IllegalArgumentException("VMess requires a user ID")
        // Two different things share the word "security" here: `encryptMethod` is
        // VMess's own cipher (auto/aes-128-gcm/...), while `security` is the TLS
        // mode (none/tls) that tls() reads. Passing a TLS value such as "tls" as
        // the cipher made sing-box reject the config, and an empty value could
        // silently change the cipher, so the cipher is validated explicitly.
        val cipher = config.encryptMethod.lowercase().ifBlank { "auto" }
        if (cipher !in VMESS_CIPHERS) {
            throw IllegalArgumentException(
                "VMess encrypt method must be one of ${VMESS_CIPHERS.joinToString()}, not \"$cipher\""
            )
        }
        var node = base(config, "vmess")
            .with("uuid", str(config.uuid))
            .with("security", str(cipher))
            // Never coerce a bad Alter ID to 0: that silently changed the user's
            // setting. The validator reports it; here we refuse to guess.
            .with(
                "alter_id",
                SimpleJson.num(
                    config.alterId.toIntOrNull()
                        ?: throw IllegalArgumentException(
                            "VMess Alter ID must be a number (\"${config.alterId}\" is not)"
                        ),
                ),
            )
        transport(config)?.let { node = node.with("transport", it) }
        tls(config)?.let { node = node.with("tls", it) }
        return node
    }

    private fun trojan(config: VpnConfig): JsonNode.Obj {
        if (config.password.isBlank()) throw IllegalArgumentException("Trojan requires a password")
        // Trojan-Go's HTTP obfuscation ("Header type") is not part of the Trojan
        // protocol sing-box implements. It used to be ignored in silence, so the
        // user believed it was applied; refuse instead of pretending.
        val headerType = config.data(VpnConfig.KEY_HEADER_TYPE).trim().lowercase()
        if (headerType.isNotEmpty() && headerType != "none") {
            throw IllegalArgumentException(
                "Header type \"$headerType\" is Trojan-Go obfuscation, which the bundled core " +
                    "does not support; use none"
            )
        }
        var node = base(config, "trojan").with("password", str(config.password))
        transport(config)?.let { node = node.with("transport", it) }
        // TLS stays on unless the user explicitly chose "none", which the validator
        // already warns about: Trojan without TLS sends the password in clear text.
        val explicitDisableTls = config.data(VpnConfig.KEY_TLS_TYPE).equals("none", ignoreCase = true) ||
            config.data(VpnConfig.KEY_SECURITY).equals("none", ignoreCase = true)
        tls(config, requireTls = !explicitDisableTls)?.let { node = node.with("tls", it) }
        return node
    }

    private fun shadowsocks(config: VpnConfig): JsonNode.Obj {
        if (config.password.isBlank()) throw IllegalArgumentException("Shadowsocks requires a password")
        val method = config.ssMethod
        if (config.effectiveSubtype() == ConfigSubtype.SS2022 && !method.startsWith("2022-")) {
            throw IllegalArgumentException("Shadowsocks 2022 requires a 2022-blake3 method")
        }
        var node = base(config, "shadowsocks")
            .with("method", str(method))
            .with("password", str(config.password))
        val plugin = config.data("plugin")
        if (plugin.isNotBlank()) {
            val name = plugin.substringBefore(';').trim()
            val opts = plugin.substringAfter(';', "").trim()
            if (name.isNotEmpty()) node = node.with("plugin", str(name))
            if (opts.isNotEmpty()) node = node.with("plugin_opts", str(opts))
        }
        return node
    }

    private fun hysteria2(config: VpnConfig): JsonNode.Obj {
        if (config.password.isBlank()) throw IllegalArgumentException("Hysteria2 requires a password")
        var node = base(config, "hysteria2").with("password", str(config.password))
        val obfs = config.obfs.lowercase()
        if (obfs == "salamander") {
            if (config.obfsPassword.isBlank()) {
                throw IllegalArgumentException("Hysteria2 salamander obfuscation requires an obfs password")
            }
            node = node.with(
                "obfs",
                obj("type" to str("salamander"), "password" to str(config.obfsPassword)),
            )
        }
        tls(config, requireTls = true)?.let { node = node.with("tls", it) }
        return node
    }

    private fun tuic(config: VpnConfig): JsonNode.Obj {
        if (config.uuid.isBlank()) throw IllegalArgumentException("TUIC requires a UUID")
        var node = base(config, "tuic")
            .with("uuid", str(config.uuid))
            .with("congestion_control", str(config.congestionControl.ifBlank { "bbr" }))
        if (config.password.isNotBlank()) node = node.with("password", str(config.password))
        tls(config, requireTls = true)?.let { node = node.with("tls", it) }
        return node
    }

    /**
     * WireGuard uses an `endpoint` (the outbound form was removed in sing-box
     * 1.13), so it is emitted under `endpoints` and referenced by the route.
     */
    private fun wireguardEndpoint(config: VpnConfig): JsonNode.Obj {
        // The WireGuard editor labels the secret field "Private key" but stores it
        // in `password`, so that is the primary source. `extras[privateKey]` is
        // accepted as an import fallback, in that documented order.
        val privateKey = config.password.trim().ifBlank { config.privateKey.trim() }
        if (privateKey.isBlank()) {
            throw IllegalArgumentException(
                "WireGuard requires a private key (the editor's Private key field)"
            )
        }
        if (config.peerPublicKey.isBlank()) throw IllegalArgumentException("WireGuard requires a peer public key")
        val (host, port) = resolveEndpoint(config)
        // base() is not used for endpoints, so the port range is checked here too:
        // an out-of-range port must never be forwarded to the core.
        if (port !in 1..65535) {
            throw IllegalArgumentException("Port must be 1-65535 (got $port)")
        }
        val peer = obj(
            "address" to str(host),
            "port" to SimpleJson.num(port),
            "public_key" to str(config.peerPublicKey.trim()),
        ).putIfNotBlank("pre_shared_key", config.presharedKey.trim())

        // AllowedIPs and keepalive come from the configuration, not from a
        // hardcoded full-tunnel/25s pair: split-tunnel routing was impossible and
        // an invented keepalive was sent even when the user wanted none.
        val allowedIps = config.wireGuardAllowedIps
        val peerRoutes = if (allowedIps.isEmpty()) {
            // WireGuard's own default is "route everything"; keep that only as an
            // explicit, reported default rather than a hidden one.
            listOf("0.0.0.0/0", "::/0")
        } else {
            allowedIps
        }
        var peerNode = peer.with("allowed_ips", SimpleJson.arrOf(peerRoutes.map { str(it) }))
        config.wireGuardKeepAlive?.let { interval ->
            if (interval > 0) {
                peerNode = peerNode.with("persistent_keepalive_interval", SimpleJson.num(interval))
            }
        }

        val addresses = config.localAddress.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        // No fabricated fallback: an empty address used to become 10.7.0.2/32,
        // which both hid the mistake and collided with Rivo's own TUN address.
        if (addresses.isEmpty()) {
            throw IllegalArgumentException(
                "WireGuard requires a tunnel address (e.g. 10.7.0.2/32 or fd00::2/128)"
            )
        }
        val addressNodes = addresses.map { str(it) }

        return obj(
            "type" to str("wireguard"),
            "tag" to str(OUTBOUND_TAG),
            "system" to SimpleJson.bool(false),
            "address" to SimpleJson.arrOf(addressNodes),
            "private_key" to str(privateKey),
            "mtu" to SimpleJson.num(config.wireGuardMtu),
            "peers" to SimpleJson.arr(peerNode),
        )
    }

    private fun proxy(config: VpnConfig): JsonNode.Obj {
        val subtype = config.effectiveSubtype()
        if (subtype !in ConfigSubtype.PROXY_VARIANTS) {
            throw IllegalArgumentException(
                "Proxy type must be one of ${ConfigSubtype.PROXY_VARIANTS.joinToString { it.displayName }}"
            )
        }
        val type = if (subtype == ConfigSubtype.HTTP || subtype == ConfigSubtype.HTTPS) "http" else "socks"
        var node = base(config, type)
        if (type == "socks") {
            node = node.with("version", str(subtype.proxySocksVersion))
            // SOCKS4 has no username/password authentication at all, so sending
            // them would be advertising a capability the protocol lacks.
            if (subtype == ConfigSubtype.SOCKS4 && config.username.isNotBlank()) {
                throw IllegalArgumentException(
                    "SOCKS4 has no username/password authentication; use SOCKS5 or clear the username"
                )
            }
        }
        if (subtype != ConfigSubtype.SOCKS4 && config.username.isNotBlank()) {
            node = node.with("username", str(config.username))
            node = node.with("password", str(config.password))
        }
        // HTTP and HTTPS differ only in whether TLS is established to the proxy
        // itself; HTTPS always does, HTTP only when the user asked for it.
        val proxyTls = subtype.proxyUsesTls || config.security.equals("tls", ignoreCase = true)
        if (type == "http" && proxyTls) {
            tls(config, requireTls = true)?.let { node = node.with("tls", it) }
        }
        return node
    }

    // ------------------------------------------------------------------
    // Reads
    // ------------------------------------------------------------------

    private fun resolveEndpoint(config: VpnConfig): Pair<String, Int> {
        val raw = config.data(VpnConfig.KEY_ENDPOINT).trim()
        if (raw.isNotBlank()) {
            val (host, port) = Formatters.parseHostAndOptionalPort(raw, config.port)
            if (host.isNotBlank()) return host to (port ?: config.port)
        }
        // No clamping: a port outside 1..65535 is reported by the caller rather
        // than silently becoming a different port.
        return config.host.trim() to config.port
    }

    private fun rawReadinessTargetFromConfig(config: VpnConfig): Pair<String, Int>? {
        val root = SimpleJson.parseOrNull(config.rawJson) as? JsonNode.Obj ?: return null
        return rawReadinessTarget(root)
    }

    /** Domain the core must be able to dial for the readiness probe. */
    fun readinessDomain(config: VpnConfig): String {
        return when (config.protocol) {
            VpnProtocol.WIREGUARD -> resolveEndpoint(config).first
            VpnProtocol.RAW_JSON -> rawReadinessTargetFromConfig(config)?.first.orEmpty()
            else -> config.host.trim()
        }.ifBlank { "1.1.1.1" }
    }

    fun readinessPort(config: VpnConfig): Int {
        return when (config.protocol) {
            VpnProtocol.WIREGUARD -> resolveEndpoint(config).second
            VpnProtocol.RAW_JSON -> rawReadinessTargetFromConfig(config)?.second ?: 443
            else -> config.port
        }.coerceIn(1, 65535)
    }

    /** Parses and structurally validates a generated or user-supplied document. */
    fun validateDocument(raw: String): List<String> {
        val errors = mutableListOf<String>()
        val root = SimpleJson.parseOrNull(raw)
        if (root == null) {
            val detail = runCatching { SimpleJson.parse(raw) }.exceptionOrNull()?.message ?: "invalid JSON"
            return listOf("Configuration is not valid JSON: $detail")
        }
        if (root !is JsonNode.Obj) return listOf("Configuration must be a JSON object")

        val inbounds = root.arr("inbounds")
        if (inbounds == null || inbounds.size == 0) {
            errors += "Configuration has no inbound the app can drive"
        }
        val hasOutbound = (root.arr("outbounds")?.size ?: 0) > 0
        val hasEndpoint = (root.arr("endpoints")?.size ?: 0) > 0
        if (!hasOutbound && !hasEndpoint) {
            errors += "Configuration declares no outbound"
        }
        val inboundsWithPort = inbounds?.items.orEmpty().any { item ->
            val obj = item as? JsonNode.Obj ?: return@any false
            obj.str("type") != "tun" && (obj.int("listen_port") ?: 0) in 1..65535
        }
        if (inbounds != null && inbounds.size > 0 && !hasEndpoint && !inboundsWithPort) {
            errors += "Configuration has no TCP/UDP inbound with a listen port"
        }
        return errors
    }
}
