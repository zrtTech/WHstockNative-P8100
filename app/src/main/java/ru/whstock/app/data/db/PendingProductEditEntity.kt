package ru.whstock.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "pending_product_edits",
    indices = [Index(value = ["timestamp"])]
)
data class PendingProductEditEntity(
    @PrimaryKey val articul: String,
    val baselineJson: String,
    val currentJson: String,
    val timestamp: Long,
    /** Стабильный id правки для идемпотентности повторной отправки. */
    val editId: String = "",
    /** Документы остатков/цены для этой правки уже созданы в outbox. */
    val documentsCreated: Boolean = false
)
