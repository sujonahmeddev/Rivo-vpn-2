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
    ) {
        historyDao.insert(
            ConnectionHistoryEntity(
                configId = configId,
                configName = configName,
                protocolLabel = protocolLabel,
                host = host,
                startedAt = startedAt,
                durationSeconds = durationSeconds.coerceAtLeast(0L),
                bytesUp = bytesUp.coerceAtLeast(0L),
                bytesDown = bytesDown.coerceAtLeast(0L),
                result = result.name,
            )
        )
    }

    suspend fun clearAll() {
        historyDao.clearAll()
    }
}
