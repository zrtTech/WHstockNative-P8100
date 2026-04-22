package ru.whstock.app

import android.app.Application
import kotlinx.coroutines.runBlocking
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import ru.whstock.app.worker.OutboxSyncWorker
import java.util.concurrent.TimeUnit

class WarehouseApplication : Application() {
    lateinit var appContainer: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        appContainer = AppContainer(this)
        installGlobalCrashLogger()
        scheduleOutboxWorker()
    }

    private fun installGlobalCrashLogger() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, exception ->
            try {
                val head = "ERROR uncaught thread=${thread.name} ${exception.javaClass.simpleName}: ${exception.message}"
                val tail = exception.stackTraceToString()
                val text = if (tail.length > 12_000) head + "\n" + tail.take(12_000) + "\n…(truncated)" else "$head\n$tail"
                runBlocking { appContainer.logRepository.log(text) }
            } catch (_: Throwable) {
                // Never block crash propagation
            }
            defaultHandler?.uncaughtException(thread, exception)
        }
    }

    private fun scheduleOutboxWorker() {
        val request = PeriodicWorkRequestBuilder<OutboxSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "outbox_sync_worker",
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
