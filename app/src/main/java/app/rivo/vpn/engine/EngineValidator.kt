package app.rivo.vpn.engine

import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig

object EngineValidator {
    private val validTransports = setOf("udp", "dot", "doh")

    fun validate(config: VpnConfig): List<String> {
        val errors = mutableListOf<String>()

        if (config.name.isBlank()) {
            errors += "Remarks (name) must not be empty"
        }

        val rawHost = config.host.trim()
        if (rawHost.isEmpty()) {
            errors += "DNS address must not be empty (e.g. 8.8.8.8)"
        } else {
            val (hostPart, portPart) = Formatters.parseHostAndOptionalPort(rawHost, 53)
            if (!Formatters.isIpv4Literal(hostPart) && !Formatters.isIpv6Literal(hostPart) && !Formatters.isValidHost(hostPart)) {
                errors += "DNS address must be an IPv4/IPv6 address or a hostname"
            }
            if (portPart == null || portPart !in 1..65535) {
                errors += "DNS address port must be 1-65535"
            }
        }

        val nameserver = config.nameserver.trim()
        if (nameserver.isEmpty()) {
            errors += "Nameserver must not be empty (e.g. t.example.com)"
        } else if (!Formatters.isValidDomain(nameserver)) {
            errors += "Nameserver must be a valid domain (e.g. t.example.com)"
        }

        val publicKey = config.publicKey.trim()
        if (publicKey.isEmpty()) {
            errors += "Public key must not be empty (64 hex digits from 'dnstt-server -gen-key')"
        } else if (!Formatters.isValidHex64(publicKey)) {
            errors += "Public key must be exactly 64 hex digits"
        }

        if (config.username.isBlank()) {
            errors += "Username must not be empty"
        }

        val privateKey = config.privateKey
        if (privateKey.isBlank() && config.password.isBlank()) {
            errors += "Password must not be empty (or provide a private key)"
        }

        val rawSshPort = config.extras[VpnConfig.EXTRA_SSH_PORT]?.trim()
        if (!rawSshPort.isNullOrEmpty()) {
            val parsed = rawSshPort.toIntOrNull()
            if (parsed == null) {
                errors += "SSH port must be a number"
            } else if (parsed !in 1..65535) {
                errors += "SSH port must be 1-65535"
            }
        }

        val transport = (config.extras[VpnConfig.EXTRA_DNS_TRANSPORT] ?: "udp").trim().lowercase()
        if (transport !in validTransports) {
            errors += "DNS transport must be one of: udp, dot, doh"
        } else if (transport == "doh") {
            val dohUrl = config.dohUrl.trim()
            if (!dohUrl.startsWith("https://", ignoreCase = true)) {
                errors += "DoH URL must start with https:// (e.g. https://resolver.example/dns-query)"
            }
        }

        val rawTimeout = config.extras[VpnConfig.EXTRA_TIMEOUT]?.trim()
        if (!rawTimeout.isNullOrEmpty()) {
            val t = rawTimeout.toIntOrNull()
            if (t == null || t !in 1..300) {
                errors += "timeout must be between 1 and 300 seconds"
            }
        }

        val rawKeepAlive = config.extras[VpnConfig.EXTRA_KEEP_ALIVE]?.trim()
        if (!rawKeepAlive.isNullOrEmpty()) {
            val ka = rawKeepAlive.toIntOrNull()
            if (ka == null || ka < 0) {
                errors += "keepAlive must be >= 0 seconds"
            }
        }

        if (privateKey.isNotBlank() && !privateKey.contains("PRIVATE KEY")) {
            errors += "Private key must be a PEM block containing \"PRIVATE KEY\""
        }

        return errors
    }
}
