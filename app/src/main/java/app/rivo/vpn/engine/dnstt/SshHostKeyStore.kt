package app.rivo.vpn.engine.dnstt

import android.util.Base64
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.Locale

class SshHostKeyStore(
    private val filesDir: File,
) {
    enum class CheckOutcome {
        MATCHED,
        FIRST_USE,
        MISMATCH,
    }

    private val lock = Any()
    private val storeFile = File(filesDir, STORE_FILE_NAME)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun check(
        serverId: String,
        key: ByteArray,
        pinnedFingerprint: String = "",
    ): CheckOutcome {
        val pin = pinnedFingerprint.trim()
        if (pin.isNotEmpty() && !matchesPinnedFingerprint(key, pin)) {
            return CheckOutcome.MISMATCH
        }

        synchronized(lock) {
            val entries = loadMapLocked()
            val storedB64 = entries[serverId] ?: return CheckOutcome.FIRST_USE
            val storedBytes = runCatching { Base64.decode(storedB64, Base64.NO_WRAP) }.getOrNull()
                ?: return CheckOutcome.MISMATCH
            return if (MessageDigest.isEqual(storedBytes, key)) {
                CheckOutcome.MATCHED
            } else {
                CheckOutcome.MISMATCH
            }
        }
    }

    fun recordOnSuccess(serverId: String, key: ByteArray) {
        synchronized(lock) {
            val entries = loadMapLocked().toMutableMap()
            val existing = entries[serverId]
            val encoded = Base64.encodeToString(key, Base64.NO_WRAP)
            if (existing != encoded) {
                entries[serverId] = encoded
                saveMapLocked(entries)
            }
        }
    }

    fun getStoredFingerprint(serverId: String): String? {
        synchronized(lock) {
            val storedB64 = loadMapLocked()[serverId] ?: return null
            val bytes = runCatching { Base64.decode(storedB64, Base64.NO_WRAP) }.getOrNull() ?: return null
            return formatSha256Fingerprint(bytes)
        }
    }

    private fun loadMapLocked(): Map<String, String> {
        if (!storeFile.exists() || !storeFile.isFile) return emptyMap()
        return runCatching {
            val raw = storeFile.readText(Charsets.UTF_8).trim()
            if (raw.isEmpty()) emptyMap() else json.decodeFromString<Map<String, String>>(raw)
        }.getOrDefault(emptyMap())
    }

    private fun saveMapLocked(entries: Map<String, String>) {
        runCatching {
            filesDir.mkdirs()
            val encoded = json.encodeToString(entries)
            val tmp = File(filesDir, "$STORE_FILE_NAME.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (!tmp.renameTo(storeFile)) {
                storeFile.writeText(encoded, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        private const val STORE_FILE_NAME = "rivo_ssh_known_hosts.json"

        fun serverIdentityKey(config: VpnConfig): String {
            return if (config.protocol == VpnProtocol.SSH) {
                val (parsedHost, parsedPort) = Formatters.parseHostAndOptionalPort(config.host, config.port)
                val explicit = config.extras[VpnConfig.EXTRA_SSH_PORT]?.trim()?.toIntOrNull()
                val embedded = if (parsedPort != null && parsedPort != config.port &&
                    config.host.trim().removePrefix("[").contains(":")
                ) {
                    parsedPort
                } else {
                    null
                }
                val port = explicit?.takeIf { it in 1..65535 }
                    ?: embedded?.takeIf { it in 1..65535 }
                    ?: config.port.takeIf { it in 1..65535 }
                    ?: 22
                val host = parsedHost.ifBlank { config.host }.trim().lowercase(Locale.US)
                "ssh|$host|$port"
            } else {
                val ns = config.nameserver.trim().lowercase(Locale.US)
                val pub = config.publicKey.trim().lowercase(Locale.US)
                val sshPort = config.sshPort.trim().ifBlank { "22" }
                "dnstt|$ns|$pub|$sshPort"
            }
        }

        fun formatSha256Fingerprint(key: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key)
            val b64 = Base64.encodeToString(digest, Base64.NO_PADDING or Base64.NO_WRAP)
            return "SHA256:$b64"
        }

        fun matchesPinnedFingerprint(key: ByteArray, expectedFingerprint: String): Boolean {
            val digest = MessageDigest.getInstance("SHA-256").digest(key)
            val b64 = Base64.encodeToString(digest, Base64.NO_PADDING or Base64.NO_WRAP)
            val hex = digest.joinToString(":") { "%02x".format(Locale.US, it) }
            val hexCompact = digest.joinToString("") { "%02x".format(Locale.US, it) }

            val normExpected = expectedFingerprint.trim()
                .removePrefix("SHA256:")
                .removePrefix("sha256:")
                .trim()
            val normHex = normExpected.replace(":", "").replace(" ", "").lowercase(Locale.US)

            return normExpected == b64 ||
                normExpected.equals("SHA256:$b64", ignoreCase = true) ||
                normHex == hexCompact ||
                normExpected.equals(hex, ignoreCase = true)
        }
    }
}
