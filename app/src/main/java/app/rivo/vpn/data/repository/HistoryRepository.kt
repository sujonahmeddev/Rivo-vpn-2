package app.rivo.vpn.data.repository

import app.rivo.vpn.core.model.ConnectionHistoryEntry
import app.rivo.vpn.core.model.HistoryResult
import app.rivo.vpn.data.db.ConnectionHistoryEntity
import app.rivo.vpn.data.db.HistoryDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class HistoryRepository(private val historyDao: HistoryDao) {
    val historyFlow: Flow<List<ConnectionHistoryEntry>> = historyDao.observeLatest().map { list ->
        list.map { entity ->
            ConnectionHistoryEntry(
                id = entity.id,
                configId = entity.configId,
                configName = entity.configName,
                protocolLabel = entity.protocolLabel,
                host = entity.host,
                startedAt = entity.startedAt,
                durationSeconds = entity.durationSeconds,
                bytesUp = entity.bytesUp,
                bytesDown = entity.bytesDown,
                result = runCatching { HistoryResult.valueOf(entity.result) }.getOrDefault(HistoryResult.STOPPED),
                // A locked row has no label to show, even if an older build
                // stored one: the flag, not the text, is the source of truth.
                locked = entity.locked || entity.protocolLabel.isEmpty(),
            )
        }
    }

    suspend fun recordSession(
        configId: String,
        configName: String,
        protocolLabel: String,
        host: String,
        startedAt: Long,
        durationSeconds: Long,
        bytesUp: Long,
        bytesDown: Long,
        result: HistoryResult,
        /**
         * Set by the service when the session used a locked file. Its protocol is
         * then not stored: the history screen is a screen the recipient opens,
         * and naming the protocol there would undo the lock they were given.
         */
        locked: Boolean = false,
    ) {
        historyDao.insert(
            ConnectionHistoryEntity(
                configId = configId,
                configName = configName,
                protocolLabel = if (locked) "" else protocolLabel,
                host = host,
                startedAt = startedAt,
                durationSeconds = durationSeconds.coerceAtLeast(0L),
                bytesUp = bytesUp.coerceAtLeast(0L),
                bytesDown = bytesDown.coerceAtLeast(0L),
                result = result.name,
                locked = locked,
            )
        )
    }

    suspend fun clearAll() {
        historyDao.clearAll()
    }
}
