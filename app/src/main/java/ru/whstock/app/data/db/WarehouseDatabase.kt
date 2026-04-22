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
        DocumentAuditEntity::class
    ],
    version = 11,
    exportSchema = false
)
abstract class WarehouseDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun productDao(): ProductDao
    abstract fun outboxDao(): OutboxDao
    abstract fun logDao(): LogDao
    abstract fun documentAuditDao(): DocumentAuditDao
}
