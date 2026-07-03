package ru.whstock.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appContainer = AppContainer(this)
        installGlobalCrashLogger()
        installLifecycleLogger()
        appScope.launch { scheduleOutboxWorker() }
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

    private fun installLifecycleLogger() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                appScope.launch { appContainer.logRepository.logFlow("app_foreground activity=${activity.localClassName}") }
            }

            override fun onActivityStopped(activity: Activity) {
                appScope.launch { appContainer.logRepository.logFlow("app_background activity=${activity.localClassName}") }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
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
