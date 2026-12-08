package app.rivo.vpn.engine.ssh.transport

import app.rivo.vpn.core.model.VpnConfig

/** Which proxy, if any, sits between us and the SSH server. */
enum class SshProxyType(val label: String, val key: String) {
    NONE("None", "none"),
    HTTP("HTTP", "http"),
    SOCKS4("SOCKS4", "socks4"),
    SOCKS5("SOCKS5", "socks5");

    companion object {
        fun from(raw: String): SshProxyType =
            entries.firstOrNull { it.key.equals(raw.trim(), ignoreCase = true) } ?: NONE
    }
}

/**
 * Whether the TCP stream is wrapped in TLS before anything else happens.
 *
 * `TLS` here means the *transport* is TLS and SSH runs inside it, per the
 * configured pipeline: TCP → TLS → (proxy) → SSH. This is not the same thing as
 * SSH's own encryption, which is always on and unaffected by this setting.
 */
enum class SshTlsType(val label: String, val key: String) {
    NONE("None", "none"),
    TLS("TLS", "tls");

    companion object {
        fun from(raw: String): SshTlsType =
            entries.firstOrNull { it.key.equals(raw.trim(), ignoreCase = true) } ?: NONE
    }
}

/**
 * When the proxy's answer is processed relative to the payload.
 *
 * NetMod's `pre_request` is the only value that can be defined from the
 * behaviour described in the specification, so it is also the only one
 * implemented: the payload is written, and the response is read and validated
 * *before* the SSH handshake starts. A second value would be a decoration
 * unless it changed that order, and inventing one would mean guessing at
 * undocumented behaviour.
 */
enum class SshResponsePosition(val label: String, val key: String) {
    /** Write the payload, then read and validate the response, then start SSH. */
    PRE_REQUEST("pre_request", "pre_request");

    companion object {
        fun from(raw: String): SshResponsePosition =
            entries.firstOrNull { it.key.equals(raw.trim(), ignoreCase = true) } ?: PRE_REQUEST
    }
}

/**
 * Everything the transport needs, read out of a [VpnConfig].
 *
 * Kept out of [VpnConfig] itself so the model stays a plain data holder and the
 * defaults live next to the code that uses them.
 */
data class SshTransportSettings(
    val proxyType: SshProxyType = SshProxyType.NONE,
    /** id of the saved proxy record, or empty for none/legacy-inline/direct. */
    val proxyId: String = "",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val payload: String = "",
    val expectedStatus: String = DEFAULT_STATUS,
    val responsePosition: SshResponsePosition = SshResponsePosition.PRE_REQUEST,
    val tlsType: SshTlsType = SshTlsType.NONE,
    val sni: String = "",
    val tlsHost: String = "",
    val tlsPort: Int = 0,
    val verifyCertificate: Boolean = true,
) {
    /**
     * The status the proxy must answer with.
     *
     * Falls back to the default rather than throwing: a stored config with a
     * hand-edited or truncated status should still connect on the standard
     * answer, and the validator already reports the field as invalid.
     */
    val expected: HttpConnectPayload.Expected
        get() = HttpConnectPayload.parseExpected(expectedStatus)
            ?: FALLBACK_EXPECTED

    /** The endpoint a raw TCP socket actually connects to. */
    fun dialTarget(sshHost: String, sshPort: Int): Pair<String, Int> = when {
        proxyType != SshProxyType.NONE -> proxyHost.trim() to proxyPort
        tlsType == SshTlsType.TLS -> tlsHost.ifBlank { sshHost }.trim() to (if (tlsPort > 0) tlsPort else sshPort)
        else -> sshHost.trim() to sshPort
    }

    /**
     * The name presented in SNI, and the name the certificate is verified against.
     *
     * The TLS layer is the outermost TCP layer (`TCP → TLS → proxy → SSH`), so
     * the name has to identify the endpoint that terminates TLS: the explicit
     * TLS address when one is configured, otherwise the proxy being dialled,
     * otherwise the SSH server itself. Reusing the SSH name when a proxy fronts
     * the connection would make verification fail against a perfectly good
     * proxy certificate.
     */
    fun tlsServerName(sshHost: String): String = sni.ifBlank {
        tlsHost.ifBlank { if (proxyType != SshProxyType.NONE) proxyHost else sshHost }
    }.trim()

    companion object {
        const val DEFAULT_STATUS = "200 Connection established"

        private val FALLBACK_EXPECTED = HttpConnectPayload.Expected(200, DEFAULT_STATUS)

        /** Stored values (lower-cased) that mean "the user opted out of verification". */
        private val VERIFY_OPT_OUT_LABELS = setOf("false", "do not verify", "dont verify", "off", "no", "0", "disabled")

        fun from(config: VpnConfig): SshTransportSettings {
            val data = config.protocolData
            fun str(key: String): String = data[key].orEmpty()
            val proxyType = SshProxyType.from(str(VpnConfig.KEY_SSH_PROXY_TYPE))
            val tlsType = SshTlsType.from(str(VpnConfig.KEY_SSH_TLS_TYPE))
            return SshTransportSettings(
                proxyType = proxyType,
                proxyId = str(VpnConfig.KEY_SSH_PROXY_ID),
                proxyHost = str(VpnConfig.KEY_SSH_PROXY_HOST),
                proxyPort = str(VpnConfig.KEY_SSH_PROXY_PORT).trim().toIntOrNull() ?: 0,
                proxyUsername = str(VpnConfig.KEY_SSH_PROXY_USERNAME),
                proxyPassword = str(VpnConfig.KEY_SSH_PROXY_PASSWORD),
                payload = str(VpnConfig.KEY_SSH_PAYLOAD),
                expectedStatus = str(VpnConfig.KEY_SSH_RESPONSE_STATUS).ifBlank { DEFAULT_STATUS },
                responsePosition = SshResponsePosition.from(str(VpnConfig.KEY_SSH_RESPONSE_POSITION)),
                tlsType = tlsType,
                sni = str(VpnConfig.KEY_SSH_SNI),
                tlsHost = str(VpnConfig.KEY_SSH_TLS_HOST),
                tlsPort = str(VpnConfig.KEY_SSH_TLS_PORT).trim().toIntOrNull() ?: 0,
                // Absent key means "verify", so a config that predates the
                // field keeps full verification. Only a recognised opt-out turns it
                // off; the editor stores its literal option labels.
                verifyCertificate = str(VpnConfig.KEY_SSH_TLS_VERIFY).trim().lowercase() !in
                    VERIFY_OPT_OUT_LABELS,
            )
        }
    }
}
