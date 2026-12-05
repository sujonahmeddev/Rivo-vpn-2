package app.rivo.vpn.core.model

enum class HistoryResult {
    SUCCESS,
    FAILED,
    STOPPED,
}

data class ConnectionHistoryEntry(
    val id: Long = 0L,
    val configId: String,
    val configName: String,
    val protocolLabel: String,
    val host: String,
    val startedAt: Long,
    val durationSeconds: Long,
    val bytesUp: Long,
    val bytesDown: Long,
    val result: HistoryResult,
    /**
     * True when this session used a locked file.
     *
     * Such a row carries no protocol label: the screen shows a padlock, because
     * naming the protocol here would undo the lock on a screen the recipient
     * opens themselves.
     */
    val locked: Boolean = false,
)

enum class LogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR,
}

data class LogEntry(
    val id: Long = 0L,
    val timestamp: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
)
