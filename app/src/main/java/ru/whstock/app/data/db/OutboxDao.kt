package ru.whstock.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: OutboxEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<OutboxEntity>)

    @Query("SELECT * FROM outbox ORDER BY addedAt ASC")
    suspend fun getAll(): List<OutboxEntity>

    @Query("SELECT * FROM outbox ORDER BY addedAt ASC")
    fun observeAll(): Flow<List<OutboxEntity>>

    /** Строка outbox для одного документа (если он стоит в очереди). */
    @Query("SELECT * FROM outbox WHERE docId = :docId LIMIT 1")
    suspend fun getByDocId(docId: String): OutboxEntity?

    /**
     * Документы, которые застряли в очереди: либо исчерпали лимит попыток,
     * либо последняя попытка завершилась явной ошибкой. Используется экраном
     * «Требуют внимания», чтобы менеджер мог сбросить счётчик и повторить.
     */
    @Query(
        """
        SELECT * FROM outbox
        WHERE attempts >= :maxAttempts OR lastError IS NOT NULL
        ORDER BY lastAttemptAt DESC
        """
    )
    fun observeAttention(maxAttempts: Int): Flow<List<OutboxEntity>>

    /**
     * Сбрасывает счётчик попыток и последнюю ошибку — документ снова попадёт
     * под фильтр `attempts < MAX_SYNC_ATTEMPTS` в [SyncRepository]. Идемпотентный
     * ключ НЕ меняется: middleware ответит сохранённым `oneCRef`, если документ
     * уже был успешно проведён в 1С до сбоя.
     */
    @Query(
        """
        UPDATE outbox
        SET attempts = 0,
            lastError = NULL,
            lastErrorSource = '',
            lastErrorSeverity = '',
            lastErrorRetryable = 1,
            lastErrorHttpCode = NULL,
            lastErrorCode = '',
            lastErrorDetails = '',
            lastCorrelationId = ''
        WHERE docId = :docId
        """
    )
    suspend fun resetAttempts(docId: String)

    @Query("DELETE FROM outbox WHERE docId = :docId")
    suspend fun delete(docId: String)

    @Query("DELETE FROM outbox")
    suspend fun clear()
}
