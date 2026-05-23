package ru.whstock.app.ui.sync

import ru.whstock.app.domain.model.DocumentType

/**
 * Строка для экрана «Требуют внимания» — объединение [ru.whstock.app.data.db.OutboxEntity]
 * с человекочитаемым именем документа (берётся из [ru.whstock.app.data.db.DocumentEntity]).
 *
 * Собирается в [AttentionViewModel] через `combine(observeAttentionOutbox, observeOutbox)`.
 */
data class AttentionRow(
    val docId: String,
    val type: DocumentType,
    val documentName: String,
    val attempts: Int,
    val lastError: String?,
    val errorSource: String,
    val errorCode: String,
    val errorDetails: String,
    val retryable: Boolean,
    val idempotencyKey: String,
    val correlationId: String,
    val lastAttemptAt: Long?,
    val maxAttempts: Int
) {
    val isExhausted: Boolean get() = attempts >= maxAttempts
}
