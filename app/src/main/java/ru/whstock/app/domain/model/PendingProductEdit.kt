package ru.whstock.app.domain.model

import java.util.UUID

data class PendingProductEdit(
    val articul: String,
    val baseline: Product,
    val current: Product,
    val timestamp: Long = System.currentTimeMillis(),
    /**
     * Стабильный идентификатор правки на всё время её жизни в очереди.
     * Используется для идемпотентности: при повторной отправке (например, если push
     * упал после создания документов) документы по этому editId не создаются повторно.
     */
    val editId: String = UUID.randomUUID().toString(),
    /**
     * Признак, что документы остатков/цены для этой правки уже созданы в outbox.
     * Защищает от дублирования документов при повторном flush очереди.
     */
    val documentsCreated: Boolean = false
)
