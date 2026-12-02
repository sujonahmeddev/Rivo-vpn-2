package app.rivo.vpn.core.model

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    DISCONNECTING,
    FAILED,
    BLOCKED,
}

data class ConnectionState(
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val errorMessage: String? = null,
    val connectionStage: String? = null,
    val activeConfigId: String? = null,
    val activeConfigName: String? = null,
    val activeHost: String? = null,
    val activeProtocol: VpnProtocol? = null,
    /**
     * True when the configuration in play is locked. The UI must not name its
     * protocol or endpoint, and "Locked configuration" itself must never be
     * printed as a subtitle: it tells anyone holding the phone that this is a
     * locked file, which is more than the file allows them to know.
     */
    val activeLocked: Boolean = false,
    val sessionStartedAt: Long? = null,
    val bytesDown: Long = 0L,
    val bytesUp: Long = 0L,
    val packetsDown: Long = 0L,
    val packetsUp: Long = 0L,
    val speedDownBps: Long = 0L,
    val speedUpBps: Long = 0L,
    val pingMs: Long = -1L,
    val publicIp: String? = null,
)
