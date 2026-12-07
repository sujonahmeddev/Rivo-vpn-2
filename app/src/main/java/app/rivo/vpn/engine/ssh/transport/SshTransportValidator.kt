package app.rivo.vpn.engine.ssh.transport

import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig

/**
 * Validation for the transport layers.
 *
 * Runs before a socket is opened, so a contradictory combination (TLS with no
 * server name, SOCKS5 with a half-filled username) is reported as a field error
 * in the editor instead of a connection failure the user cannot interpret.
 */
object SshTransportValidator {

    fun validate(config: VpnConfig): List<String> {
        val settings = SshTransportSettings.from(config)
        val errors = mutableListOf<String>()

        // ---- Proxy -----------------------------------------------------
        when (settings.proxyType) {
            SshProxyType.NONE -> {
                // Hidden fields keep their old values; not an error.
            }
            else -> {
                if (settings.proxyId.isNotBlank()) {
                    // The credential lives in the Proxy Manager's encrypted
                    // store, keyed by id — there is nothing more to check
                    // here, and the connect layer reports a missing record.
                } else {
                    val host = settings.proxyHost.trim()
                    if (host.isEmpty()) {
                        errors += "No upstream proxy is configured for this SSH tunnel — " +
                            "open the SSH configuration and select a proxy in the Proxy Manager"
                    } else if (!Formatters.isIpv4Literal(host) &&
                        !Formatters.isIpv6Literal(host) &&
                        !Formatters.isValidHost(host)
                    ) {
                        errors += "Proxy address must be an IPv4/IPv6 address or a hostname"
                    }
                    if (settings.proxyPort !in 1..65535 && host.isNotEmpty()) {
                        errors += "Proxy port must be 1-65535"
                    }
                }
            }
        }

        // Credentials are only meaningful for proxies that can use them.
        if (settings.proxyType == SshProxyType.SOCKS4) {
            if (settings.proxyUsername.contains(':')) {
                errors += "SOCKS4 user id must not contain a colon"
            }
        }
        if (settings.proxyType == SshProxyType.HTTP || settings.proxyType == SshProxyType.SOCKS5) {
            if (settings.proxyUsername.isEmpty() && settings.proxyPassword.isNotEmpty()) {
                errors += "Proxy password needs a proxy username"
            }
            if (settings.proxyUsername.toByteArray(Charsets.UTF_8).size > 255) {
                errors += "Proxy username is longer than 255 bytes"
            }
            if (settings.proxyPassword.toByteArray(Charsets.UTF_8).size > 255) {
                errors += "Proxy password is longer than 255 bytes"
            }
        }

        // ---- Payload / response ----------------------------------------
        if (settings.payload.isNotBlank()) {
            val targets = HttpConnectPayload.Targets(
                sshHost = config.host.trim(),
                sshPort = config.port,
                proxyHost = settings.proxyHost,
                proxyPort = settings.proxyPort,
            )
            when (val check = HttpConnectPayload.validate(settings.payload, targets)) {
                is HttpConnectPayload.PayloadCheck.Invalid ->
                    errors += "Payload: ${check.reason}"
                HttpConnectPayload.PayloadCheck.Valid -> Unit
            }
            if (settings.proxyType == SshProxyType.NONE && settings.tlsType != SshTlsType.TLS) {
                errors += "A payload only does something with a proxy or TLS; " +
                    "set Proxy Type or TLS Type, or clear the payload"
            }
            if (settings.proxyType == SshProxyType.SOCKS4 || settings.proxyType == SshProxyType.SOCKS5) {
                errors += "SOCKS proxies do not take an HTTP payload"
            }
        }

        if (HttpConnectPayload.parseExpected(settings.expectedStatus) == null) {
            errors += "Response Status must contain an HTTP status code, e.g. \"200\""
        }

        // ---- TLS --------------------------------------------------------
        if (settings.tlsType == SshTlsType.TLS) {
            val tlsHost = settings.tlsHost.trim()
            if (tlsHost.isNotEmpty() &&
                !Formatters.isIpv4Literal(tlsHost) &&
                !Formatters.isIpv6Literal(tlsHost) &&
                !Formatters.isValidHost(tlsHost)
            ) {
                errors += "TLS server address must be an IPv4/IPv6 address or a hostname"
            }
            if (settings.tlsPort != 0 && settings.tlsPort !in 1..65535) {
                errors += "TLS port must be 1-65535"
            }
            val serverName = settings.tlsServerName(config.host.trim())
            if (serverName.isEmpty()) {
                errors += "TLS needs a server name for SNI"
            }
        }

        return errors
    }
}
