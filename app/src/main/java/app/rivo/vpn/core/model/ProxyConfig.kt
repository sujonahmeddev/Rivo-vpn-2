package app.rivo.vpn.core.model

import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * A saved upstream proxy (the Proxy Manager's unit).
 *
 * SSH configurations reference this record by [id] — never by name, which can
 * be duplicated or edited. The reference lives in the SSH config's
 * `protocolData` under `sshProxyId`.
 *
 * `type` is the lower-case key of the proxy type (`http`, `socks4`, `socks5`).
 * `password` is plaintext only while in memory; at rest it is ciphered by the
 * credential cipher. Never logged — see the `toString` override.
 */
@Serializable
data class ProxyConfig(
    val id: String,
    val name: String,
    val type: String,
    val address: String,
    val port: Int,
    /** Username, or the SOCKS4 user id. Empty when the proxy needs no login. */
    val username: String = "",
    val password: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    /**
     * Content fingerprint used to merge the same proxy imported from two
     * different files, so one file does not re-register proxies the other
     * already has.
     */
    fun fingerprint(): String {
        val raw = "${type.lowercase()}|$address|$port|$username|$password"
        val hash = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return hash.joinToString("") { "%02x".format(it) }
    }

    fun redacted(): ProxyConfig = copy(password = "")

    override fun toString(): String =
        "ProxyConfig(id=$id, name=$name, type=$type, address=$address, port=$port, " +
            "username=${if (username.isBlank()) "" else "[set]"}, password=${if (password.isBlank()) "" else "[redacted]"})"
}

/** Proxy type keys stored in ProxyConfig.type. Kept here so the model layer can validate. */
object ProxyTypes {
    const val HTTP = "http"
    const val SOCKS4 = "socks4"
    const val SOCKS5 = "socks5"

    val VALID = setOf(HTTP, SOCKS4, SOCKS5)

    fun labelFor(type: String): String = when (type.lowercase()) {
        HTTP -> "HTTP"
        SOCKS4 -> "SOCKS4"
        SOCKS5 -> "SOCKS5"
        else -> type.uppercase()
    }
}
