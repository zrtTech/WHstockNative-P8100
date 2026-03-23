package ru.whstock.app

import android.content.Context
import androidx.room.Room
import ru.whstock.app.data.db.WarehouseDatabase
import ru.whstock.app.data.repo.ApiFactory
import ru.whstock.app.data.repo.DocumentRepository
import ru.whstock.app.data.repo.LogRepository
import ru.whstock.app.data.repo.PrintRepository
import ru.whstock.app.data.repo.ProductRepository
import ru.whstock.app.data.repo.ReferenceRepository
import ru.whstock.app.data.repo.SettingsRepository
import ru.whstock.app.data.repo.SyncRepository

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: WarehouseDatabase = Room.databaseBuilder(
        appContext,
        WarehouseDatabase::class.java,
        "whstock_native.db"
    ).fallbackToDestructiveMigration(dropAllTables = true).build()

    val settingsRepository = SettingsRepository(appContext)
    val logRepository = LogRepository(database.logDao())
    private val apiFactory = ApiFactory(settingsRepository)
    val documentRepository = DocumentRepository(database, logRepository)
    val productRepository = ProductRepository(apiFactory, database.productDao(), settingsRepository, logRepository)
    val referenceRepository = ReferenceRepository(apiFactory, settingsRepository, logRepository)
    val printRepository = PrintRepository(apiFactory, settingsRepository, logRepository)
    val syncRepository = SyncRepository(apiFactory, documentRepository, settingsRepository, logRepository)
}
