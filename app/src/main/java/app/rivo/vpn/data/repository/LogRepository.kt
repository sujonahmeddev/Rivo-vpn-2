package app.rivo.vpn.data.repository

import app.rivo.vpn.core.model.LogEntry
import app.rivo.vpn.core.model.LogLevel
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.data.db.ConnectionLogEntity
import app.rivo.vpn.data.db.LogDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LogRepository(private val logDao: LogDao) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val memoryRing = MutableStateFlow<List<LogEntry>>(emptyList())

    val logsFlow: Flow<List<LogEntry>> = logDao.observeLatest().map { list ->
        list.map { entity ->
            LogEntry(
                id = entity.id,
                timestamp = entity.timestamp,
                level = runCatching { LogLevel.valueOf(entity.level) }.getOrDefault(LogLevel.INFO),
                tag = entity.tag,
                message = Redactor.redact(entity.message),
            )
        }
    }

    val liveMemoryLogs: StateFlow<List<LogEntry>> = memoryRing.asStateFlow()

    fun debug(tag: String, message: String) = log(LogLevel.DEBUG, tag, message)
    fun info(tag: String, message: String) = log(LogLevel.INFO, tag, message)
    fun warn(tag: String, message: String) = log(LogLevel.WARN, tag, message)
    fun error(tag: String, message: String) = log(LogLevel.ERROR, tag, message)

    fun log(level: LogLevel, tag: String, message: String) {
        // A locked file writes no log at all.
        //
        // Scrubbing was the old rule, and it was not enough: the engine tags its
        // lines with the protocol ("DNSTT+SSH", "sing-box"), the stage text names
        // it again, and every scrubber had to be right about every phrasing. The
        // user's rule is simpler and cannot be half-done - while a locked file is
        // in play, nothing about the session is recorded, so there is no line to
        // leak and nothing to scrub.
        if (Redactor.isLockedSession()) return
        val safeMessage = Redactor.redact(message)
        // The tag is where the protocol hid in plain sight: "DNSTT+SSH", "SSH",
        // "sing-box". Messages were scrubbed and the tag was not, so the name of
        // the protocol still reached the ring. Route it through the same gate
        // rather than trusting each caller to remember.
        val safeTag = Redactor.safeTag(tag)
        val ts = System.currentTimeMillis()
        val entry = LogEntry(timestamp = ts, level = level, tag = safeTag, message = safeMessage)
        memoryRing.update { current ->
            (listOf(entry) + current).take(500)
        }
        scope.launch {
            runCatching {
                logDao.insert(
                    ConnectionLogEntity(
                        timestamp = ts,
                        level = level.name,
                        tag = safeTag,
                        message = safeMessage,
                    )
                )
                logDao.trimTo500()
            }.onFailure {
                System.err.println("LogRepository: failed to persist log line: ${it.message}")
            }
        }
    }

    suspend fun clearAll() {
        logDao.clearAll()
        memoryRing.value = emptyList()
    }
}
