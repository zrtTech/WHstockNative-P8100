package ru.whstock.app.data.db

import androidx.room.Entity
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
@Entity(tableName = "outbox")
data class OutboxEntity(
    @PrimaryKey val docId: String,
    val docType: String,
    val attempts: Int,
    val lastError: String?,
    val addedAt: Long,
    val lastAttemptAt: Long?,
    /** Стабильный ключ идемпотентности для повторов POST /post-document. */
    val idempotencyKey: String = ""
)
