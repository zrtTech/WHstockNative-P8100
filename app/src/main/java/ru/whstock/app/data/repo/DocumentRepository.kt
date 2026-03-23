package ru.whstock.app.data.repo

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import ru.whstock.app.data.db.DocumentEntity
import ru.whstock.app.data.db.DocumentItemEntity
import ru.whstock.app.data.db.OutboxEntity
import ru.whstock.app.data.db.WarehouseDatabase
import ru.whstock.app.data.model.toDomain
import ru.whstock.app.data.model.toEntity
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument

class DocumentRepository(
    private val database: WarehouseDatabase,
    private val logRepository: LogRepository
) {
    private val documentDao = database.documentDao()
    private val outboxDao = database.outboxDao()

    /** Поток с количеством активных документов данного типа (для badge-счётчиков) */
    fun observeActiveCount(type: DocumentType): Flow<Int> =
        documentDao.observeActiveCount(type.name)

    fun observeDocuments(type: DocumentType): Flow<List<WarehouseDocument>> =
        combine(
            documentDao.observeDocuments(type.name),
            documentDao.observeAllItems()
        ) { documents, items ->
            val itemsByDocumentId = items.groupBy { it.documentId }
            documents.map { entity ->
                entity.toDomain(itemsByDocumentId[entity.id].orEmpty())
            }
        }

    fun observeDocument(docId: String): Flow<WarehouseDocument?> =
        combine(
            documentDao.observeDocumentEntity(docId),
            documentDao.observeItems(docId)
        ) { entity, items ->
            entity?.toDomain(items)
        }

    suspend fun createDocument(type: DocumentType, name: String): String {
        val id = System.currentTimeMillis().toString(36)
        val entity = DocumentEntity(
            id = id,
            type = type.name,
            name = name,
            status = DocumentStatus.ACTIVE.name,
            createdAt = System.currentTimeMillis(),
            closedAt = null,
            docWarehouse = "",
            syncStatus = SyncState.NONE.name,
            sentAt = null
        )
        documentDao.upsertDocument(entity)
        return id
    }

    suspend fun saveItem(documentId: String, item: DocumentItem) {
        documentDao.upsertItem(item.toEntity(documentId))
    }

    suspend fun deleteItem(itemId: String) {
        documentDao.deleteItemById(itemId)
    }

    suspend fun closeDocument(docId: String) {
        val doc = documentDao.getDocument(docId) ?: return
        documentDao.upsertDocument(doc.copy(status = DocumentStatus.CLOSED.name, closedAt = System.currentTimeMillis()))
    }

    suspend fun reopenDocument(docId: String) {
        val doc = documentDao.getDocument(docId) ?: return
        documentDao.upsertDocument(doc.copy(status = DocumentStatus.ACTIVE.name, closedAt = null))
    }

    suspend fun deleteDocument(docId: String) {
        database.withTransaction {
            documentDao.deleteDocumentById(docId)
            outboxDao.delete(docId)
        }
    }

    suspend fun setDocWarehouse(docId: String, warehouse: String) {
        val doc = documentDao.getDocument(docId) ?: return
        documentDao.upsertDocument(doc.copy(docWarehouse = warehouse))
    }

    suspend fun queueSync(docId: String, type: DocumentType) {
        val doc = documentDao.getDocument(docId) ?: return
        documentDao.upsertDocument(doc.copy(syncStatus = SyncState.PENDING.name))
        outboxDao.upsert(
            OutboxEntity(
                docId = docId,
                docType = type.name,
                attempts = 0,
                lastError = null,
                addedAt = System.currentTimeMillis(),
                lastAttemptAt = null
            )
        )
    }

    suspend fun updateSyncState(docId: String, state: SyncState, lastError: String? = null) {
        val doc = documentDao.getDocument(docId) ?: return
        documentDao.upsertDocument(
            doc.copy(
                syncStatus = state.name,
                sentAt = if (state == SyncState.SENT) System.currentTimeMillis() else doc.sentAt
            )
        )
        if (state == SyncState.SENT) {
            outboxDao.delete(docId)
        } else if (state == SyncState.ERROR) {
            val existing = outboxDao.getAll().firstOrNull { it.docId == docId }
            outboxDao.upsert(
                OutboxEntity(
                    docId = docId,
                    docType = existing?.docType ?: doc.type,
                    attempts = (existing?.attempts ?: 0) + 1,
                    lastError = lastError,
                    addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                    lastAttemptAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun getDocument(docId: String): WarehouseDocument? = documentDao.getDocumentWithItems(docId)?.toDomain()

    suspend fun isWarehouseUsed(warehouse: String): Boolean {
        val target = warehouse.trim()
        if (target.isBlank()) return false
        val docs = documentDao.getAllDocuments()
        if (docs.any { it.docWarehouse.equals(target, ignoreCase = true) }) {
            return true
        }
        return documentDao.getAllItems()
            .map { it.toDomain() }
            .any { item ->
                item.warehouse.equals(target, ignoreCase = true) ||
                    item.fromWarehouse.equals(target, ignoreCase = true) ||
                    item.toWarehouse.equals(target, ignoreCase = true) ||
                    item.cuts.any { cut -> cut.warehouse.equals(target, ignoreCase = true) }
            }
    }

    suspend fun getPendingOutbox(): List<OutboxEntity> = outboxDao.getAll()

    fun observeOutbox(): Flow<List<OutboxEntity>> = outboxDao.observeAll()

    suspend fun log(message: String) {
        logRepository.log(message)
    }

    private fun DocumentEntity.toDomain(items: List<DocumentItemEntity>): WarehouseDocument =
        WarehouseDocument(
            id = id,
            type = DocumentType.fromName(type),
            name = name,
            status = DocumentStatus.valueOf(status),
            createdAt = createdAt,
            closedAt = closedAt,
            docWarehouse = docWarehouse,
            syncState = SyncState.valueOf(syncStatus),
            sentAt = sentAt,
            items = items
                .sortedByDescending { it.ts }
                .map { item ->
                    DocumentItem(
                        id = item.id,
                        art = item.art,
                        uid = item.uid,
                        charUid = item.charUid,
                        charName = item.charName,
                        timestamp = item.ts,
                        namePrint = item.namePrint,
                        fullName = item.fullName,
                        width = item.width,
                        density = item.density,
                        brand = item.brand,
                        composition = item.composition,
                        images = ru.whstock.app.core.common.JsonCodec.fromJson<List<String>>(item.imagesJson).orEmpty(),
                        cuts = ru.whstock.app.core.common.JsonCodec.fromJson<List<ru.whstock.app.domain.model.ReceiveCut>>(item.cutsJson).orEmpty(),
                        fromWarehouse = item.fromWarehouse,
                        fromCell = item.fromCell,
                        toWarehouse = item.toWarehouse,
                        toCell = item.toCell,
                        warehouse = item.warehouse,
                        cell = item.cell,
                        meters = item.meters,
                        newPrice = item.newPrice,
                        oldPrice = item.oldPrice
                    )
                }
        )
}
