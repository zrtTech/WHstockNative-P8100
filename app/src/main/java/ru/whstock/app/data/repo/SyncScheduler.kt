package ru.whstock.app.data.repo

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import ru.whstock.app.worker.OutboxSyncWorker
import java.util.concurrent.TimeUnit

/**
 * Ставит единичную задачу синхронизации outbox, как только документ оказывается в
 * очереди отправки. Запускается строго ПОСЛЕ коммита транзакции в БД —
 * иначе worker проснётся раньше, чем увидит новую запись outbox, и ничего не отправит.
 *
 * Периодическая задача в [ru.whstock.app.WarehouseApplication.scheduleOutboxWorker]
 * остаётся как backstop — если устройство было без сети в момент закрытия документа,
 * периодический worker через 15 минут дотянет очередь.
 *
 * Политика [ExistingWorkPolicy.KEEP]: если уже стоит запланированная задача
 * «немедленной синхронизации», не пересоздаём её. Одной задачи достаточно,
 * чтобы забрать ВСЕ pending-записи из outbox.
 */
class SyncScheduler(private val context: Context) {
    fun scheduleImmediate() {
        val request = OneTimeWorkRequestBuilder<OutboxSyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME_IMMEDIATE,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    companion object {
        const val WORK_NAME_IMMEDIATE = "outbox_sync_immediate"
    }
}
