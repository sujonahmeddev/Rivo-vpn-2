package app.rivo.vpn.data.repository

import app.rivo.vpn.core.model.ConnectionHistoryEntry
import app.rivo.vpn.core.model.HistoryResult
import app.rivo.vpn.data.db.ConnectionHistoryEntity
import app.rivo.vpn.data.db.HistoryDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

class HistoryRepository(
    private val historyDao: HistoryDao,
    /**
     * Which of the user's files are locked, right now.
     *
     * A history row remembers what was true when it was written, and every build
     * before this one wrote `protocol.displayName` into it - including for files
     * its sender had locked. Those rows are still on people's phones, and they
     * still print "DNSTT + SSH", so the flag alone cannot be the source of truth.
     * The configuration can be locked after a row exists (an old file re-imported
     * from a locked copy, a row recorded before its config was locked), and when
     * it is, every row that names it starts hiding the name in the same pass.
     *
     * Defaults to "nothing is locked" so tests and previews can construct the
     * repository with a single argument.
     */
    private val lockedConfigIds: Flow<Set<String>> = flowOf(emptySet()),
) {
    val historyFlow: Flow<List<ConnectionHistoryEntry>> = combine(
        historyDao.observeLatest(),
        lockedConfigIds,
    ) { list, lockedNow ->
        list.map { entity ->
            // A row is locked when it was written locked, or when the file it
            // names is locked now. Never the other way round: unlocking is not
            // offered for a file its sender locked, so this cannot reveal a name
            // that was hidden before.
            val isLocked = entity.locked || entity.configId in lockedNow
            ConnectionHistoryEntry(
                id = entity.id,
                configId = entity.configId,
                configName = entity.configName,
                // Blank for a locked row. Screens already show a padlock instead
                // of a badge when this is empty, so the name stops reaching them.
                protocolLabel = if (isLocked) "" else entity.protocolLabel,
                host = entity.host,
                startedAt = entity.startedAt,
                durationSeconds = entity.durationSeconds,
                bytesUp = entity.bytesUp,
                bytesDown = entity.bytesDown,
                result = runCatching { HistoryResult.valueOf(entity.result) }.getOrDefault(HistoryResult.STOPPED),
                // A locked row has no label to show, even if an older build
                // stored one: the flag, not the text, is the source of truth.
                locked = isLocked || entity.protocolLabel.isEmpty(),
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
