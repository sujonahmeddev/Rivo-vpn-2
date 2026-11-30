package app.rivo.vpn.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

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

    val safeSummary: String
        get() = if (locked) "Locked configuration" else endpointSummary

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

    companion object {
        const val EXTRA_NAMESERVER = "nameserver"
        const val EXTRA_PUBLIC_KEY = "publicKey"
        const val EXTRA_SSH_PORT = "sshPort"
        const val EXTRA_DNS_TRANSPORT = "dnsTransport"
        const val EXTRA_DOH_URL = "dohUrl"
        const val EXTRA_HOST_KEY_FINGERPRINT = "hostKeyFingerprint"
        const val EXTRA_KEEP_ALIVE = "keepAlive"
        const val EXTRA_TIMEOUT = "timeout"
        const val EXTRA_PRIVATE_KEY = "privateKey"

        fun isDuplicate(a: VpnConfig, b: VpnConfig): Boolean {
            return a.protocol == b.protocol &&
                a.host.trim() == b.host.trim() &&
                a.port == b.port &&
                a.username.trim() == b.username.trim() &&
                a.password == b.password &&
                a.extras == b.extras
        }
    }
}
