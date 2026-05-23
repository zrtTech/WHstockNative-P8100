package ru.whstock.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        DocumentEntity::class,
        DocumentItemEntity::class,
        ProductCacheEntity::class,
        OutboxEntity::class,
        AppLogEntity::class,
        DocumentAuditEntity::class,
        A4BufferEntity::class,
        PendingProductEditEntity::class
    ],
    version = 15,
    exportSchema = true
)
abstract class WarehouseDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun productDao(): ProductDao
    abstract fun outboxDao(): OutboxDao
    abstract fun logDao(): LogDao
    abstract fun documentAuditDao(): DocumentAuditDao
    abstract fun uiStateDao(): UiStateDao
}
