package app.rivo.vpn.engine.ssh

import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.engine.ssh.transport.SshTransportValidator

/**
 * Validation for plain SSH configs: address + port + credentials, and nothing
 * about DNSTT (no nameserver, no public key, no DNS transport).
 *
 * Mirrors the credential rules of `EngineValidator` (the DNSTT + SSH
 * validator) so both screens reject the same bad input, without requiring any
 * DNSTT field.
 */
object SshOnlyValidator {

    fun validate(config: VpnConfig): List<String> {
        val errors = mutableListOf<String>()

        if (config.name.isBlank()) errors += "Remarks must not be empty"

        val rawHost = config.host.trim()
        if (rawHost.isEmpty()) {
            errors += "Host must not be empty"
        } else {
            val (hostPart, portPart) = Formatters.parseHostAndOptionalPort(rawHost, config.port)
            if (!Formatters.isIpv4Literal(hostPart) &&
                !Formatters.isIpv6Literal(hostPart) &&
                !Formatters.isValidHost(hostPart)
            ) {
                errors += "Host must be an IPv4/IPv6 address or a hostname"
            }
            if (portPart != null && portPart !in 1..65535) {
                errors += "Host port must be 1-65535"
            }
        }

        if (config.port !in 1..65535) errors += "Port must be 1-65535"
        if (config.username.isBlank()) errors += "Username must not be empty"
        if (config.password.isBlank() && config.privateKey.isBlank()) {
            errors += "Password must not be empty (or provide a private key)"
        }
        if (config.privateKey.isNotBlank() && !config.privateKey.contains("PRIVATE KEY")) {
            errors += "Private key must be a PEM block containing \"PRIVATE KEY\""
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

        val rawTimeout = config.extras[VpnConfig.EXTRA_TIMEOUT]?.trim()
        if (!rawTimeout.isNullOrEmpty()) {
            val t = rawTimeout.toIntOrNull()
            if (t == null || t !in 1..300) errors += "timeout must be between 1 and 300 seconds"
        }

        // Transport layers (payload, proxy, TLS) are validated by their own
        // class so the rules sit next to the code that runs them.
        errors += SshTransportValidator.validate(config)

        return errors
    }
}
