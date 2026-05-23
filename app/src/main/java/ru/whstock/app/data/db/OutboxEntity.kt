package ru.whstock.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Очередь документов на отправку в 1С УНФ через middleware.
 *
 * [idempotencyKey] — уникальный ключ отправки, генерируется один раз в момент постановки
 * в очередь (см. [ru.whstock.app.data.repo.DocumentRepository.closeAndQueueSync]) и
 * СОХРАНЯЕТСЯ между повторами. Передаётся в заголовке `Idempotency-Key` на стороне
 * middleware; при повторном POST с тем же ключом middleware ДОЛЖЕН вернуть 200 OK и уже
 * записанный `oneCRef` вместо повторной проводки документа. Это защищает от дублей при
 * обрыве связи после проводки, но до получения ответа клиентом.
 *
 * Если ключ пустой (строка из БД v10, мигрированная до 11 → см. MIGRATION_10_11),
 * клиент формирует fallback `doc:<docId>:<addedAt>`.
 */
@Entity(
    tableName = "outbox",
    indices = [
        Index("lastAttemptAt"),
        Index("attempts"),
        Index("lastErrorCode")
    ]
)
data class OutboxEntity(
    @PrimaryKey val docId: String,
    val docType: String,
    val attempts: Int,
    /** Legacy human-readable error. Kept for migration/export compatibility. */
    val lastError: String?,
    val addedAt: Long,
    val lastAttemptAt: Long?,
    /** Стабильный ключ идемпотентности для повторов POST /post-document. */
    val idempotencyKey: String = "",
    val lastErrorSource: String = "",
    val lastErrorSeverity: String = "",
    val lastErrorRetryable: Boolean = true,
    val lastErrorHttpCode: Int? = null,
    val lastErrorCode: String = "",
    val lastErrorDetails: String = "",
    val lastCorrelationId: String = "",
    /** Last serialized request payload; useful for support/export without recomputing state. */
    val lastPayloadJson: String = ""
)
