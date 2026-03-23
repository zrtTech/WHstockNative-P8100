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
    }

    suspend fun clear() {
        logDao.clear()
    }
}
