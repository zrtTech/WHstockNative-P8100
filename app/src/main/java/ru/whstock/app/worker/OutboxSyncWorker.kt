package ru.whstock.app.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import ru.whstock.app.WarehouseApplication

class OutboxSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as WarehouseApplication).appContainer
        return container.syncRepository.flushOutbox().fold(
            onSuccess = { Result.success() },
            onFailure = { Result.retry() }
        )
    }
}
