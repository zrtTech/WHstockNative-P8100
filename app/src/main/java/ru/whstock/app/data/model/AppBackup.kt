package ru.whstock.app.data.model

import ru.whstock.app.data.db.AppLogEntity
import ru.whstock.app.data.db.DocumentEntity
import ru.whstock.app.data.db.DocumentItemEntity
import ru.whstock.app.data.db.OutboxEntity
import ru.whstock.app.data.db.ProductCacheEntity
import ru.whstock.app.domain.model.AppSettings

data class AppBackup(
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val settings: AppSettings,
    val documents: List<DocumentEntity> = emptyList(),
    val items: List<DocumentItemEntity> = emptyList(),
    val outbox: List<OutboxEntity> = emptyList(),
    val products: List<ProductCacheEntity> = emptyList(),
    val logs: List<AppLogEntity> = emptyList()
)
