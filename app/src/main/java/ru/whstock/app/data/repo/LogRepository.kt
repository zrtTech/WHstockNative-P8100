package ru.whstock.app.data.repo

import kotlinx.coroutines.flow.Flow
import ru.whstock.app.data.db.AppLogEntity
import ru.whstock.app.data.db.LogDao

class LogRepository(private val logDao: LogDao) {
    fun observeLogs(): Flow<List<AppLogEntity>> = logDao.observeLogs()

    suspend fun log(message: String) {
        logDao.insert(
            AppLogEntity(
                timestamp = System.currentTimeMillis(),
                text = message
            )
        )
        logDao.trimToLatest(MAX_LOG_ROWS)
    }

    suspend fun logError(message: String) = log("ERROR $message")

    suspend fun logWarn(message: String) = log("WARN $message")

    /** Structured document / navigation flow (filter in Settings → Логи by docId). */
    suspend fun logFlow(message: String) = log("FLOW $message")

    suspend fun clear() {
        logDao.clear()
    }

    private companion object {
        const val MAX_LOG_ROWS = 1_000
    }
}
