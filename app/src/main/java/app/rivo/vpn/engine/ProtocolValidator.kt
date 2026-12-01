package app.rivo.vpn.engine

import app.rivo.vpn.core.json.SimpleJson
import app.rivo.vpn.core.model.ConfigSubtype
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.singbox.SingBoxConfigBuilder
import app.rivo.vpn.engine.ssh.SshOnlyValidator

/**
 * Protocol-aware validation used by the editors, the import pipeline and the
 * Config Tester.
 *
 * `DNSTT` delegates to the untouched [EngineValidator], so existing behaviour
 * (and every existing test) is preserved exactly.
 */
object ProtocolValidator {

    private val uuidRegex = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    )

    fun validate(config: VpnConfig): List<String> {
        return when (config.protocol) {
            VpnProtocol.DNSTT -> EngineValidator.validate(config)
            VpnProtocol.SSH -> SshOnlyValidator.validate(config)
            VpnProtocol.RAW_JSON -> validateRawMeta(config) + validateSingBoxProtocol(config)
            else -> validateHostPort(config) + validateSingBoxProtocol(config)
        }
    }

    private fun validateRawMeta(config: VpnConfig): List<String> {
        val errors = mutableListOf<String>()
        if (config.name.isBlank()) errors += "Remarks must not be empty"
        return errors
    }

    /** Address/host required, port 1-65535 — common to every new protocol. */
    fun validateHostPort(config: VpnConfig): List<String> {
        val errors = mutableListOf<String>()
        if (config.name.isBlank()) errors += "Remarks must not be empty"
        val host = config.host.trim()
        if (host.isEmpty()) {
            errors += "Address must not be empty"
        } else {
            val (hostPart, _) = Formatters.parseHostAndOptionalPort(host, config.port)
            if (!Formatters.isIpv4Literal(hostPart) &&
                !Formatters.isIpv6Literal(hostPart) &&
                !Formatters.isValidHost(hostPart)
            ) {
                errors += "Address must be an IPv4/IPv6 address or a hostname"
            }
        }
        if (config.port !in 1..65535) errors += "Port must be 1-65535"
        return errors
    }

    fun validateSingBoxProtocol(config: VpnConfig): List<String> {
        val errors = mutableListOf<String>()
        when (config.protocol) {
            VpnProtocol.VLESS -> {
                if (config.uuid.isBlank()) {
                    errors += "UUID must not be empty"
                } else if (!uuidRegex.matches(config.uuid.trim())) {
                    errors += "UUID must be in 8-4-4-4-12 hexadecimal format"
                }
                if (config.security.lowercase() == "reality") {
                    if (config.realityPublicKey.isBlank()) {
                        errors += "Reality public key must not be empty"
                    }
                    if (config.sni.isBlank()) {
                        errors += "Reality requires a server name (SNI)"
                    }
                }
                if (config.transport.lowercase() !in setOf("tcp", "ws", "grpc", "httpupgrade", "http", "quic")) {
                    errors += "Transport must be one of: tcp, ws, grpc, httpupgrade"
                }
                if (config.security.lowercase() !in setOf("none", "tls", "reality")) {
                    errors += "Security must be one of: none, TLS, Reality"
                }
            }
            VpnProtocol.VMESS -> {
                if (config.uuid.isBlank()) {
                    errors += "User ID must not be empty"
                } else if (!uuidRegex.matches(config.uuid.trim())) {
                    errors += "User ID must be in 8-4-4-4-12 hexadecimal format"
                }
                val alterId = config.alterId.toIntOrNull()
                if (alterId == null || alterId < 0) errors += "Alter ID must be 0 or greater"
                if (config.encryptMethod.lowercase() !in
                    setOf("auto", "aes-128-gcm", "chacha20-poly1305", "none")
                ) {
                    errors += "Encrypt method must be auto, aes-128-gcm, chacha20-poly1305 or none"
                }
            }
            VpnProtocol.TROJAN -> {
                if (config.password.isBlank()) errors += "Password must not be empty"
            }
            VpnProtocol.SHADOWSOCKS -> {
                if (config.password.isBlank()) errors += "Password must not be empty"
                val method = config.ssMethod
                if (config.effectiveSubtype() == ConfigSubtype.SS2022) {
                    if (!method.startsWith("2022-blake3-")) {
                        errors += "Shadowsocks 2022 requires a 2022-blake3 method"
                    }
                } else if (config.effectiveSubtype() == ConfigSubtype.SS) {
                    if (method.isBlank()) errors += "Method must not be empty"
                }
            }
            VpnProtocol.HYSTERIA2 -> {
                if (config.password.isBlank()) errors += "Password must not be empty"
                val obfs = config.obfs.lowercase()
                if (obfs !in setOf("none", "salamander")) {
                    errors += "Obfs must be none or salamander"
                }
                if (obfs == "salamander" && config.obfsPassword.isBlank()) {
                    errors += "Salamander obfs requires an obfs password"
                }
            }
            VpnProtocol.TUIC -> {
                if (config.uuid.isBlank()) {
                    errors += "UUID must not be empty"
                } else if (!uuidRegex.matches(config.uuid.trim())) {
                    errors += "UUID must be in 8-4-4-4-12 hexadecimal format"
                }
                if (config.password.isBlank()) errors += "Password must not be empty"
            }
            VpnProtocol.WIREGUARD -> {
                // The private key field is the only source; a password must never
                // stand in for key material.
                if (config.privateKey.isBlank()) {
                    errors += "Private key must not be empty"
                }
                if (config.peerPublicKey.isBlank()) errors += "Peer public key must not be empty"
                if (config.wireGuardMtu !in 576..9000) errors += "MTU must be between 576 and 9000"
                if (config.localAddress.isBlank()) errors += "Local address must not be empty"
            }
            VpnProtocol.PROXY -> {
                val subtype = config.effectiveSubtype()
                if (subtype !in ConfigSubtype.PROXY_VARIANTS) {
                    errors += "Proxy type must be SOCKS or HTTP"
                }
            }
            VpnProtocol.RAW_JSON -> {
                if (config.rawJson.isBlank()) {
                    errors += "RAW config must not be empty — paste a sing-box JSON document"
                } else {
                    errors += rawErrors(config.rawJson)
                }
            }
            VpnProtocol.DNSTT, VpnProtocol.SSH -> Unit
        }
        return errors
    }

    /** Validation for a RAW JSON document (used by the editor as you type). */
    fun rawErrors(raw: String): List<String> {
        val root = SimpleJson.parseOrNull(raw)
            ?: return listOf("RAW config is not valid JSON")
        if (root !is app.rivo.vpn.core.json.JsonNode.Obj) {
            return listOf("RAW config must be a JSON object")
        }
        val errors = mutableListOf<String>()
        val outbounds = root.arr("outbounds")?.size ?: 0
        val endpoints = root.arr("endpoints")?.size ?: 0
        if (outbounds == 0 && endpoints == 0) {
            errors += "RAW config must declare at least one outbound"
        }
        return errors + SingBoxConfigBuilder.validateDocument(raw).filterNot {
            it.contains("no outbound") || it.contains("no inbound")
        }
    }
}
