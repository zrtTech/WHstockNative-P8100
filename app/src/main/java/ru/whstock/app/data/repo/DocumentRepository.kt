package ru.whstock.app.data.repo

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.data.api.CancelDocumentRequest
import ru.whstock.app.data.db.DocumentAuditEntity
import ru.whstock.app.data.db.DocumentEntity
import ru.whstock.app.data.db.OutboxEntity
import ru.whstock.app.data.db.WarehouseDatabase
import ru.whstock.app.data.model.toDomain
import ru.whstock.app.data.model.toEntity
import ru.whstock.app.domain.model.DocumentAuditRecord
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.AppErrorInfo
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument
import java.util.UUID

class DocumentRepository(
    private val database: WarehouseDatabase,
    private val logRepository: LogRepository,
    private val apiFactory: ApiFactory? = null,
    private val settingsRepository: SettingsRepository? = null,
    /**
     * Планировщик немедленной синхронизации. Опционален, чтобы существующие юнит-тесты
     * без Context/WorkManager оставались жизнеспособными. В production-DI [AppContainer]
     * всегда передаёт реальный [SyncScheduler].
     */
    private val syncScheduler: SyncScheduler? = null
) {
    private val documentDao = database.documentDao()
    private val outboxDao = database.outboxDao()
    private val auditDao = database.documentAuditDao()

    /** Поток с количеством активных документов данного типа (для badge-счётчиков) */
    fun observeActiveCount(type: DocumentType): Flow<Int> =
        documentDao.observeActiveCount(type.name)

    /**
     * Uses @Transaction + @Relation — Room fetches related items efficiently in a single
     * additional query per emission. Eliminates the previous O(N×M) combine(observeAllItems).
     */
    fun observeDocuments(type: DocumentType): Flow<List<WarehouseDocument>> =
        documentDao.observeDocumentsWithItems(type.name)
            .map { list -> list.map { it.toDomain() } }

    fun observeDocument(docId: String): Flow<WarehouseDocument?> =
        documentDao.observeDocument(docId).map { entity -> entity?.toDomain() }

    suspend fun createDocument(
        type: DocumentType,
        name: String,
        responsible: String = "",
        actorId: String = "",
        actorName: String = ""
    ): String {
        val id = UUID.randomUUID().toString()
        val entity = DocumentEntity(
            id = id,
            type = type.name,
            name = name,
            status = DocumentStatus.ACTIVE.name,
            createdAt = System.currentTimeMillis(),
            closedAt = null,
            docWarehouse = "",
            syncStatus = SyncState.NONE.name,
            sentAt = null,
            responsible = responsible
        )
        documentDao.upsertDocument(entity)
        if (actorName.isNotBlank()) {
            addAudit(
                docId = id,
                action = "DOC_CREATE",
                employeeId = actorId,
                employeeName = actorName,
                payload = mapOf("type" to type.name, "name" to name)
            )
        }
        return id
    }

    suspend fun saveItem(
        documentId: String,
        item: DocumentItem,
        actorId: String = "",
        actorName: String = ""
    ) {
        documentDao.upsertItem(item.toEntity(documentId))
        if (actorName.isNotBlank()) {
            documentDao.updateDocumentResponsible(documentId, actorName)
            addAudit(
                docId = documentId,
                action = "ITEM_UPSERT",
                employeeId = actorId,
                employeeName = actorName,
                payload = mapOf(
                    "itemId" to item.id,
                    "art" to item.art,
                    "fromWh" to item.fromWarehouse,
                    "toWh" to item.toWarehouse,
                    "fromCell" to item.fromCell,
                    "toCell" to item.toCell,
                    "meters" to item.meters
                )
            )
        }
    }

    suspend fun deleteItem(
        itemId: String,
        actorId: String = "",
        actorName: String = ""
    ) {
        val item = documentDao.getItemById(itemId)
        documentDao.deleteItemById(itemId)
        if (item != null && actorName.isNotBlank()) {
            documentDao.updateDocumentResponsible(item.documentId, actorName)
            addAudit(
                docId = item.documentId,
                action = "ITEM_DELETE",
                employeeId = actorId,
                employeeName = actorName,
                payload = mapOf("itemId" to item.id, "art" to item.art)
            )
        }
    }

    suspend fun closeDocument(docId: String, actorId: String = "", actorName: String = "") {
        documentDao.updateDocumentStatus(
            docId = docId,
            status = DocumentStatus.CLOSED.name,
            closedAt = System.currentTimeMillis()
        )
        if (actorName.isNotBlank()) {
            documentDao.updateDocumentResponsible(docId, actorName)
            addAudit(docId, "DOC_CLOSE", actorId, actorName)
        }
    }

    suspend fun reopenDocument(docId: String, actorId: String = "", actorName: String = "") {
        documentDao.updateDocumentStatus(
            docId = docId,
            status = DocumentStatus.ACTIVE.name,
            closedAt = null
        )
        if (actorName.isNotBlank()) {
            documentDao.updateDocumentResponsible(docId, actorName)
            addAudit(docId, "DOC_REOPEN", actorId, actorName)
        }
    }

    suspend fun deleteDocument(docId: String, actorId: String = "", actorName: String = "") {
        database.withTransaction {
            if (actorName.isNotBlank()) {
                addAudit(docId, "DOC_DELETE", actorId, actorName)
            }
            documentDao.deleteDocumentById(docId)
            outboxDao.delete(docId)
        }
    }

    suspend fun setDocWarehouse(docId: String, warehouse: String) {
        documentDao.updateDocumentWarehouse(docId = docId, warehouse = warehouse)
    }

    /**
     * Закрывает авто-документ (WRITEOFF/STOCKIN/MOVE) и сразу ставит его в очередь синхронизации.
     * Используется AutoDocumentGenerator — авто-документы не должны ждать ручного "Отправить в 1С".
     *
     * Генерирует новый `idempotencyKey` — каждое закрытие документа считается новой
     * попыткой проводки. Middleware по этому ключу узнает дубль при ретрае сети.
     */
    suspend fun closeAndQueueSync(docId: String, type: DocumentType) {
        database.withTransaction {
            documentDao.updateDocumentStatus(
                docId = docId,
                status = DocumentStatus.CLOSED.name,
                closedAt = System.currentTimeMillis()
            )
            documentDao.updateSyncFields(
                docId = docId,
                syncStatus = SyncState.PENDING.name,
                sentAt = null,
                oneCRef = null
            )
            outboxDao.upsert(
                OutboxEntity(
                    docId = docId,
                    docType = type.name,
                    attempts = 0,
                    lastError = null,
                    addedAt = System.currentTimeMillis(),
                    lastAttemptAt = null,
                    idempotencyKey = newIdempotencyKey(docId)
                )
            )
        }
        // Триггерим OneTimeWork ПОСЛЕ коммита транзакции, чтобы worker увидел запись.
        syncScheduler?.scheduleImmediate()
    }

    /**
     * Idempotent path for auto-documents created from a pending manager edit.
     *
     * The caller provides stable [docId], item id and [idempotencyKey] derived from the
     * manager edit id. If the app crashes after creating documents but before marking the
     * edit as `documentsCreated`, the next flush rewrites the same document/item/outbox row
     * instead of creating a duplicate document in Room or in middleware.
     */
    suspend fun ensureAutoDocumentQueued(
        docId: String,
        type: DocumentType,
        name: String,
        item: DocumentItem,
        idempotencyKey: String,
        scheduleSync: Boolean = true,
        createdAt: Long = System.currentTimeMillis()
    ) {
        database.withTransaction {
            val now = System.currentTimeMillis()
            val existing = documentDao.getDocument(docId)
            val shouldQueue = existing?.syncStatus != SyncState.SENT.name

            if (existing == null) {
                documentDao.upsertDocument(
                    DocumentEntity(
                        id = docId,
                        type = type.name,
                        name = name,
                        status = DocumentStatus.CLOSED.name,
                        createdAt = createdAt,
                        closedAt = now,
                        docWarehouse = "",
                        syncStatus = SyncState.PENDING.name,
                        sentAt = null,
                        responsible = ""
                    )
                )
            } else if (shouldQueue) {
                documentDao.updateDocumentStatus(
                    docId = docId,
                    status = DocumentStatus.CLOSED.name,
                    closedAt = existing.closedAt ?: now
                )
                documentDao.updateSyncFields(
                    docId = docId,
                    syncStatus = SyncState.PENDING.name,
                    sentAt = null,
                    oneCRef = existing.oneCRef
                )
            }

            documentDao.upsertItem(item.toEntity(docId))

            if (shouldQueue) {
                val existingOutbox = outboxDao.getByDocId(docId)
                outboxDao.upsert(
                    existingOutbox?.copy(
                        docType = type.name,
                        attempts = 0,
                        lastError = null,
                        lastAttemptAt = null,
                        idempotencyKey = existingOutbox.idempotencyKey.ifBlank { idempotencyKey }
                    ) ?: OutboxEntity(
                        docId = docId,
                        docType = type.name,
                        attempts = 0,
                        lastError = null,
                        addedAt = now,
                        lastAttemptAt = null,
                        idempotencyKey = idempotencyKey
                    )
                )
            }
        }
        if (scheduleSync) syncScheduler?.scheduleImmediate()
    }

    suspend fun queueSync(docId: String, type: DocumentType) {
        database.withTransaction {
            documentDao.updateSyncFields(
                docId = docId,
                syncStatus = SyncState.PENDING.name,
                sentAt = null,
                oneCRef = null
            )
            outboxDao.upsert(
                OutboxEntity(
                    docId = docId,
                    docType = type.name,
                    attempts = 0,
                    lastError = null,
                    addedAt = System.currentTimeMillis(),
                    lastAttemptAt = null,
                    idempotencyKey = newIdempotencyKey(docId)
                )
            )
        }
        syncScheduler?.scheduleImmediate()
    }

    /**
     * Ключ идемпотентности = `<docId>:<UUID>`. UUID обеспечивает уникальность между
     * разными «сеансами» проводки (повторная отправка после cancelInOneC — новый ключ).
     * docId включён в ключ для удобства отладки на стороне middleware.
     */
    private fun newIdempotencyKey(docId: String): String =
        "$docId:${UUID.randomUUID()}"

    /**
     * Обновляет состояние синхронизации документа.
     * При [state] == SENT: очищает очередь отправки и сохраняет [oneCRef] (GUID 1С).
     * При [state] == ERROR: увеличивает счётчик попыток и сохраняет [lastError].
     */
    suspend fun updateSyncState(
        docId: String,
        state: SyncState,
        lastError: String? = null,
        oneCRef: String? = null,
        errorInfo: AppErrorInfo? = null,
        payloadJson: String = ""
    ) {
        val doc = documentDao.getDocument(docId) ?: return
        database.withTransaction {
            val sentAt = if (state == SyncState.SENT) System.currentTimeMillis() else doc.sentAt
            val resolvedRef = if (state == SyncState.SENT && oneCRef != null) oneCRef else doc.oneCRef
            documentDao.updateSyncFields(
                docId = docId,
                syncStatus = state.name,
                sentAt = sentAt,
                oneCRef = resolvedRef
            )
            if (state == SyncState.SENT) {
                outboxDao.delete(docId)
            } else if (state == SyncState.QUEUED_ON_SERVER) {
                val existing = outboxDao.getByDocId(docId)
                outboxDao.upsert(
                    existing?.copy(
                        lastError = null,
                        lastAttemptAt = System.currentTimeMillis(),
                        lastErrorSource = "",
                        lastErrorSeverity = "",
                        lastErrorRetryable = true,
                        lastErrorHttpCode = null,
                        lastErrorCode = "",
                        lastErrorDetails = "",
                        lastCorrelationId = errorInfo?.correlationId.orEmpty(),
                        lastPayloadJson = payloadJson.ifBlank { existing.lastPayloadJson }
                    ) ?: OutboxEntity(
                        docId = docId,
                        docType = doc.type,
                        attempts = 0,
                        lastError = null,
                        addedAt = System.currentTimeMillis(),
                        lastAttemptAt = System.currentTimeMillis(),
                        idempotencyKey = errorInfo?.idempotencyKey?.takeIf { it.isNotBlank() }
                            ?: newIdempotencyKey(docId),
                        lastCorrelationId = errorInfo?.correlationId.orEmpty(),
                        lastPayloadJson = payloadJson
                    )
                )
            } else if (state == SyncState.ERROR) {
                val existing = outboxDao.getByDocId(docId)
                val structured = errorInfo ?: lastError?.let {
                    AppErrorInfo(
                        source = ru.whstock.app.domain.model.AppErrorSource.UNKNOWN,
                        operation = "sync",
                        retryable = true,
                        message = it,
                        details = it,
                        docId = docId,
                        docType = doc.type,
                        idempotencyKey = existing?.idempotencyKey.orEmpty()
                    )
                }
                outboxDao.upsert(
                    OutboxEntity(
                        docId = docId,
                        docType = existing?.docType ?: doc.type,
                        attempts = (existing?.attempts ?: 0) + 1,
                        lastError = structured?.summary() ?: lastError,
                        addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                        lastAttemptAt = System.currentTimeMillis(),
                        // Ключ идемпотентности СОХРАНЯЕМ между попытками: middleware вернёт
                        // уже сохранённый oneCRef, если предыдущая попытка успела провести
                        // документ, но не дождалась ответа.
                        idempotencyKey = existing?.idempotencyKey?.takeIf { it.isNotBlank() }
                            ?: structured?.idempotencyKey?.takeIf { it.isNotBlank() }
                            ?: newIdempotencyKey(docId),
                        lastErrorSource = structured?.source?.name.orEmpty(),
                        lastErrorSeverity = structured?.severity?.name.orEmpty(),
                        lastErrorRetryable = structured?.retryable ?: true,
                        lastErrorHttpCode = structured?.httpCode,
                        lastErrorCode = structured?.serverCode.orEmpty(),
                        lastErrorDetails = structured?.details.orEmpty(),
                        lastCorrelationId = structured?.correlationId.orEmpty(),
                        lastPayloadJson = payloadJson.ifBlank { existing?.lastPayloadJson.orEmpty() }
                    )
                )
            }
        }
    }

    suspend fun getDocument(docId: String): WarehouseDocument? = documentDao.getDocumentWithItems(docId)?.toDomain()

    fun observeAudit(docId: String): Flow<List<DocumentAuditRecord>> =
        auditDao.observeForDocument(docId).map { list -> list.map { it.toDomain() } }

    /** SQL-level check — replaces the previous full-table scan in memory. */
    suspend fun isWarehouseUsed(warehouse: String): Boolean {
        val target = warehouse.trim()
        if (target.isBlank()) return false
        return documentDao.countDocumentsForWarehouse(target) > 0 ||
            documentDao.countItemsForWarehouse(target) > 0
    }

    suspend fun getPendingOutbox(): List<OutboxEntity> = outboxDao.getAll()

    fun observeOutbox(): Flow<List<OutboxEntity>> = outboxDao.observeAll()

    /**
     * Поток документов, требующих внимания менеджера: исчерпан лимит попыток
     * автосинхронизации, либо последняя попытка завершилась явной ошибкой.
     * Используется экраном «Требуют внимания» и индикатором в overflow-меню.
     */
    fun observeAttentionOutbox(maxAttempts: Int = MAX_SYNC_ATTEMPTS): Flow<List<OutboxEntity>> =
        outboxDao.observeAttention(maxAttempts)

    /**
     * Сбрасывает счётчик попыток синхронизации и возвращает документ в очередь.
     * `idempotencyKey` НЕ меняется — middleware узнает дубль, если предыдущая
     * попытка успела провести документ, но не дождалась ответа клиента.
     *
     * После сброса автоматически триггерим OneTimeWork — документ уйдёт в 1С
     * как только появится сеть.
     */
    suspend fun resetSyncAttempts(docId: String) {
        database.withTransaction {
            outboxDao.resetAttempts(docId)
            documentDao.updateSyncFields(
                docId = docId,
                syncStatus = SyncState.PENDING.name,
                sentAt = null,
                oneCRef = documentDao.getDocument(docId)?.oneCRef
            )
        }
        syncScheduler?.scheduleImmediate()
    }

    suspend fun log(message: String) {
        logRepository.log(message)
    }

    private suspend fun addAudit(
        docId: String,
        action: String,
        employeeId: String,
        employeeName: String,
        payload: Map<String, Any?> = emptyMap()
    ) {
        if (employeeName.isBlank()) return
        auditDao.upsert(
            DocumentAuditEntity(
                id = UUID.randomUUID().toString(),
                docId = docId,
                action = action,
                employeeId = employeeId.ifBlank { "unknown" },
                employeeName = employeeName,
                createdAt = System.currentTimeMillis(),
                payloadJson = JsonCodec.toJson(payload)
            )
        )
    }

    /**
     * Отменяет проведение документа в 1С УНФ через middleware.
     *
     * Требует:
     *   1. Документ должен иметь [WarehouseDocument.oneCRef] — GUID, полученный при проводке.
     *   2. Middleware должен реализовать POST /cancel-document.
     *
     * После успешной отмены:
     *   - syncStatus сбрасывается в NONE (документ можно отправить повторно)
     *   - oneCRef очищается (документ больше не проведён)
     *   - документ возвращается в статус ACTIVE (можно редактировать)
     *
     * @return Result.success(Unit) если отмена прошла успешно или сервер вернул 200.
     *         Result.failure если нет oneCRef, нет связи, или сервер вернул ошибку.
     */
    suspend fun cancelInOneC(docId: String): Result<Unit> = runCatching {
        val doc = documentDao.getDocument(docId) ?: error("Документ не найден")
        val ref = doc.oneCRef ?: error("Документ не проведён в 1С (нет Ref)")
        val settings = settingsRepository?.getSettings() ?: error("Настройки недоступны")
        val api = apiFactory?.create(settings) ?: error("URL сервера не настроен")

        // Cancel — отдельный «сеанс» проводки/отмены, ключ привязан к Ref в 1С,
        // т.к. отменять один и тот же Ref дважды — корректно (middleware вернёт 200).
        val cancelKey = "cancel:$ref"
        val response = api.cancelDocument(
            idempotencyKey = cancelKey,
            correlationId = UUID.randomUUID().toString(),
            body = CancelDocumentRequest(docId = docId, oneCRef = ref)
        )
        require(response.isSuccessful) { "HTTP ${response.code()}: ${response.body()?.errorMessage()}" }

        // Сбрасываем состояние: документ снова ACTIVE, не синхронизирован, ref очищен
        database.withTransaction {
            documentDao.updateDocumentStatus(
                docId = doc.id,
                status = DocumentStatus.ACTIVE.name,
                closedAt = null
            )
            documentDao.updateSyncFields(
                docId = doc.id,
                syncStatus = SyncState.NONE.name,
                sentAt = null,
                oneCRef = null
            )
        }
    }.onFailure { logRepository.log("cancel in 1C [$docId]: ${it.message}") }
}
