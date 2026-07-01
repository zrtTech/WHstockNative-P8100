package ru.whstock.app

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import ru.whstock.app.data.db.Migrations
import ru.whstock.app.data.db.WarehouseDatabase
import ru.whstock.app.data.repo.ApiFactory
import ru.whstock.app.data.repo.DocumentRepository
import ru.whstock.app.data.repo.DocumentAuditRepository
import ru.whstock.app.data.repo.LogRepository
import ru.whstock.app.data.repo.PrintRepository
import ru.whstock.app.data.repo.ProductRepository
import ru.whstock.app.data.repo.ProductEditCoordinator
import ru.whstock.app.data.repo.ReferenceRepository
import ru.whstock.app.data.repo.SettingsRepository
import ru.whstock.app.data.repo.SyncRepository
import ru.whstock.app.data.repo.SyncScheduler
import ru.whstock.app.data.repo.UiStateRepository

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val containerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: WarehouseDatabase = Room.databaseBuilder(
        appContext,
        WarehouseDatabase::class.java,
        "whstock_native.db"
    ).addMigrations(*Migrations.ALL).build()

    val settingsRepository = SettingsRepository(appContext)
    val logRepository = LogRepository(database.logDao())
    val documentAuditRepository = DocumentAuditRepository(database.documentAuditDao())
    val apiFactory = ApiFactory(settingsRepository)
    val syncScheduler = SyncScheduler(appContext)
    val documentRepository = DocumentRepository(
        database = database,
        logRepository = logRepository,
        apiFactory = apiFactory,
        settingsRepository = settingsRepository,
        syncScheduler = syncScheduler
    )
    val productRepository = ProductRepository(apiFactory, database.productDao(), settingsRepository, logRepository)
    val referenceRepository = ReferenceRepository(apiFactory, settingsRepository, logRepository)
    val printRepository = PrintRepository(apiFactory, settingsRepository, logRepository)
    val syncRepository = SyncRepository(apiFactory, documentRepository, settingsRepository, logRepository)
    val uiStateRepository = UiStateRepository(database.uiStateDao())
    val productEditCoordinator = ProductEditCoordinator(
        documentRepository,
        productRepository,
        settingsRepository,
        uiStateRepository
    )

    init {
        // Evict stale product cache entries on startup (7-day TTL)
        containerScope.launch { productRepository.evictStaleCache() }
    }

    /** Fire-and-forget structured flow log (doc editor, kiosk redirects, back). */
    fun logAppFlow(message: String) {
        containerScope.launch { logRepository.logFlow(message) }
    }
}
