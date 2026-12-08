package app.rivo.vpn.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "configurations")
data class VpnConfigEntity(
    @PrimaryKey val id: String,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val username: String,
    val secretCipher: String,
    val extrasCipher: String,
    val createdAt: Long,
    val updatedAt: Long,
    val expiresAt: Long?,
    val favorite: Boolean,
    val comment: String,
    val collectionId: String?,
    val lastConnectedAt: Long?,
    val connectCount: Int,
    val locked: Boolean = false,
    val sourceMessage: String? = null,
    val sourceLink: String? = null,
    /** What the recipient's button says; never the raw URL. */
    val sourceLinkLabel: String? = null,
    /** Structured JSON of the sender's rich message (RichMessageCodec). */
    val sourceMessageRich: String? = null,
    /** Shadowsocks / Proxy sub-type name; null for every other protocol. */
    val subtype: String? = null,
    /** Protocol-specific values as a (ciphered) JSON object of strings. */
    val protocolDataCipher: String? = null,
)

@Entity(tableName = "collections")
data class ConfigCollectionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val colorHex: String,
    val createdAt: Long,
)

@Entity(tableName = "connection_history")
data class ConnectionHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val configId: String,
    val configName: String,
    val protocolLabel: String,
    val host: String,
    val startedAt: Long,
    val durationSeconds: Long,
    val bytesUp: Long,
    val bytesDown: Long,
    val result: String,
    /**
     * True when the session used a file its sender locked.
     *
     * The protocol label of such a session is not stored at all (see
     * HistoryRepository), and this column is what lets the screen say so instead
     * of showing a blank badge.
     */
    val locked: Boolean = false,
)

@Entity(tableName = "connection_logs")
data class ConnectionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestamp: Long,
    val level: String,
    val tag: String,
    val message: String,
)

@Entity(tableName = "proxies")
data class ProxyEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** SshProxyType.key: http | socks4 | socks5. NONE is never stored. */
    val type: String,
    val address: String,
    val port: Int,
    /** Username, or the SOCKS4 user id. Empty when the proxy needs no login. */
    val username: String,
    /** Password is always ciphered with the app's credential cipher. */
    val passwordCipher: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)
