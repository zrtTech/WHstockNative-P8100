package ru.whstock.app.data.repo

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import ru.whstock.app.core.common.DateFormats
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.data.api.DocumentItemPayload
import ru.whstock.app.data.api.DocumentPayload
import ru.whstock.app.data.api.PostDocumentRequest
import ru.whstock.app.data.api.ReceiveCutPayload
import ru.whstock.app.data.db.OutboxEntity
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.ReceiveCut
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument
import ru.whstock.app.domain.usecase.DocumentSyncValidator
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Максимальное число попыток автосинхронизации документа. После достижения лимита
 * документ застревает в outbox и попадает на экран «Требуют внимания» — менеджер
 * должен вручную сбросить счётчик через [DocumentRepository.resetSyncAttempts].
 */
const val MAX_SYNC_ATTEMPTS = 5
/** Max concurrent HTTP posts to avoid overwhelming the middleware. */
private const val SYNC_CONCURRENCY = 4

class SyncRepository(
    private val apiFactory: ApiFactory,
    private val documentRepository: DocumentRepository,
    private val settingsRepository: SettingsRepository,
    private val logRepository: LogRepository
) {
    suspend fun flushOutbox(): Result<Pair<Int, Int>> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.serverUrl.isBlank() || settings.developerOfflineMode) {
            return@runCatching 0 to 0
        }
        val api = apiFactory.create(settings) ?: error("URL сервера не настроен")
        val pending = documentRepository.getPendingOutbox()
            .filter { it.attempts < MAX_SYNC_ATTEMPTS }
        var missingDocuments = 0
        val batches = buildSyncBatches(
            pending.mapNotNull { outbox ->
                val document = documentRepository.getDocument(outbox.docId)
                if (document == null) {
                    missingDocuments++
                    null
                } else {
                    OutboxDocument(outbox, document)
                }
            },
            settings
        )

        // Parallel dispatch with bounded concurrency (chunks of SYNC_CONCURRENCY).
        // Each async block returns a row result so one bad document does not mask others.
        // Counting is done AFTER all coroutines complete — avoids sent++/errors++ race condition.
        val results = coroutineScope {
            batches.chunked(SYNC_CONCURRENCY).flatMap { chunk ->
                chunk.map { batch ->
                    async {
                        val document = batch.document
                        val idempotencyKey = batch.idempotencyKey
                        val correlationId = UUID.randomUUID().toString()
                        val body = PostDocumentRequest(
                            type = document.type.serverType,
                            data = document.toPayload(settings)
                        )
                        val payloadJson = JsonCodec.toJson(body)
                        val validationError = DocumentSyncValidator.validate(
                            document = document,
                            settings = settings,
                            idempotencyKey = idempotencyKey,
                            correlationId = correlationId
                        )
                        if (validationError != null) {
                            batch.rows.forEach { row ->
                                val errorInfo = validationError.copy(
                                    docId = row.document.id,
                                    docType = row.document.type.name,
                                    idempotencyKey = row.outbox.idempotencyKey.ifBlank { idempotencyKey },
                                    correlationId = correlationId
                                )
                                documentRepository.updateSyncState(
                                    row.document.id,
                                    SyncState.ERROR,
                                    errorInfo.summary(),
                                    errorInfo = errorInfo,
                                    payloadJson = payloadJson
                                )
                            }
                            logRepository.log("sync document group ${document.id}: ${validationError.summary()}")
                            return@async SyncRowResult.ERROR
                        }

                        val responseResult = runCatching {
                            api.postDocument(
                                idempotencyKey = idempotencyKey,
                                correlationId = correlationId,
                                body = body
                            )
                        }

                        val response = responseResult.getOrNull()
                        if (response?.isSuccessful == true) {
                            val resultBody = response.body()
                            if (resultBody?.ok == false) {
                                val errorInfo = ApiErrorMapper.fromResponse(
                                    response = response,
                                    operation = "post-document",
                                    docId = document.id,
                                    docType = document.type.name,
                                    idempotencyKey = idempotencyKey,
                                    correlationId = correlationId
                                )
                                batch.rows.forEach { row ->
                                    documentRepository.updateSyncState(
                                        row.document.id,
                                        SyncState.ERROR,
                                        errorInfo.summary(),
                                        errorInfo = errorInfo.copy(
                                            docId = row.document.id,
                                            docType = row.document.type.name,
                                            idempotencyKey = row.outbox.idempotencyKey.ifBlank { idempotencyKey }
                                        ),
                                        payloadJson = payloadJson
                                    )
                                }
                                logRepository.log("sync document ${document.id}: ${errorInfo.summary()} corr=${errorInfo.correlationId}")
                                return@async SyncRowResult.ERROR
                            }
                            if (resultBody?.queued == true && resultBody.oneCRef.isNullOrBlank()) {
                                batch.rows.forEach { row ->
                                    documentRepository.updateSyncState(
                                        row.document.id,
                                        SyncState.QUEUED_ON_SERVER,
                                        oneCRef = null,
                                        errorInfo = ru.whstock.app.domain.model.AppErrorInfo(
                                            source = ru.whstock.app.domain.model.AppErrorSource.MIDDLEWARE,
                                            operation = "post-document",
                                            severity = ru.whstock.app.domain.model.AppErrorSeverity.INFO,
                                            retryable = true,
                                            serverCode = "QUEUED_ON_SERVER",
                                            message = resultBody.message.ifBlank { "Документ принят middleware в очередь" },
                                            docId = row.document.id,
                                            docType = row.document.type.name,
                                            idempotencyKey = row.outbox.idempotencyKey.ifBlank { idempotencyKey },
                                            correlationId = resultBody.correlationId.ifBlank { correlationId }
                                        ),
                                        payloadJson = payloadJson
                                    )
                                }
                                return@async SyncRowResult.QUEUED
                            }
                            // Extract 1C GUID if middleware returned it
                            val oneCRef = resultBody?.oneCRef
                            batch.rows.forEach { row ->
                                documentRepository.updateSyncState(
                                    row.document.id, SyncState.SENT, oneCRef = oneCRef
                                )
                            }
                            SyncRowResult.SENT
                        } else {
                            val errorInfo = response?.let {
                                ApiErrorMapper.fromResponse(
                                    response = it,
                                    operation = "post-document",
                                    docId = document.id,
                                    docType = document.type.name,
                                    idempotencyKey = idempotencyKey,
                                    correlationId = correlationId
                                )
                            } ?: ApiErrorMapper.fromThrowable(
                                throwable = responseResult.exceptionOrNull()
                                    ?: IllegalStateException("No response"),
                                operation = "post-document",
                                docId = document.id,
                                docType = document.type.name,
                                idempotencyKey = idempotencyKey,
                                correlationId = correlationId
                            )
                            batch.rows.forEach { row ->
                                documentRepository.updateSyncState(
                                    row.document.id,
                                    SyncState.ERROR,
                                    errorInfo.summary(),
                                    errorInfo = errorInfo.copy(
                                        docId = row.document.id,
                                        docType = row.document.type.name,
                                        idempotencyKey = row.outbox.idempotencyKey.ifBlank { idempotencyKey }
                                    ),
                                    payloadJson = payloadJson
                                )
                            }
                            logRepository.log("sync document ${document.id}: ${errorInfo.summary()} corr=${errorInfo.correlationId}")
                            SyncRowResult.ERROR
                        }
                    }
                }.awaitAll()
            }
        }
        results.count { it == SyncRowResult.SENT } to results.count { it == SyncRowResult.ERROR } + missingDocuments
    }.onFailure { logRepository.log("flush outbox: ${it.message}") }

    private fun buildSyncBatches(rows: List<OutboxDocument>, settings: AppSettings): List<SyncBatch> {
        val grouped = rows.groupBy { row -> syncGroupKey(row.document, settings) ?: "single:${row.document.id}" }
        return grouped.values.map { group ->
            val sorted = group.sortedBy { it.document.id }
            val first = sorted.first()
            val canMerge = sorted.size > 1 && syncGroupKey(first.document, settings) != null
            val document = if (canMerge) mergeDocuments(sorted) else first.document
            val key = if (canMerge) {
                val seed = sorted.joinToString("|") { row ->
                    row.outbox.idempotencyKey.ifBlank { "doc:${row.outbox.docId}:${row.outbox.addedAt}" }
                }
                "group:${stableUuid(seed)}"
            } else {
                first.outbox.idempotencyKey.takeIf { it.isNotBlank() }
                    ?: "doc:${first.outbox.docId}:${first.outbox.addedAt}"
            }
            SyncBatch(rows = sorted, document = document, idempotencyKey = key)
        }
    }

    private fun syncGroupKey(document: WarehouseDocument, settings: AppSettings): String? {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(document.createdAt))
        val businessKey = when (document.type) {
        DocumentType.RECEIVE -> null
        DocumentType.STOCKIN -> singleWarehouse(document)?.let { "STOCKIN|$it" }
        DocumentType.WRITEOFF -> singleWarehouse(document)?.let {
            "WRITEOFF|$it|${settings.oneCDefaultWriteoffReason.trim().lowercase()}"
        }
        DocumentType.MOVE -> moveDirection(document)?.let { (from, to) -> "MOVE|$from|$to" }
        DocumentType.PRICE -> document.priceDailyBusinessKey(settings)
        }
        return when (document.type) {
            DocumentType.PRICE -> businessKey
            else -> businessKey?.let { "$day|$it" }
        }
    }

    private fun singleWarehouse(document: WarehouseDocument): String? {
        val warehouses = document.items.mapNotNull { item ->
            item.warehouse.ifBlank { item.toWarehouse }.trim().takeIf { it.isNotBlank() }
        }.distinctBy { it.lowercase() }
        return warehouses.singleOrNull()?.lowercase()
    }

    private fun moveDirection(document: WarehouseDocument): Pair<String, String>? {
        val directions = document.items.mapNotNull { item ->
            val from = item.fromWarehouse.trim()
            val to = item.toWarehouse.trim()
            if (from.isBlank() || to.isBlank()) null else from.lowercase() to to.lowercase()
        }.distinct()
        return directions.singleOrNull()
    }

    private fun mergeDocuments(rows: List<OutboxDocument>): WarehouseDocument {
        val first = rows.first().document
        val ids = rows.joinToString("|") { it.document.id }
        val typeTitle = first.type.title.lowercase()
        return first.copy(
            id = stableUuid("merged-doc:$ids"),
            name = "Объединённый $typeTitle (${rows.size})",
            status = DocumentStatus.CLOSED,
            createdAt = rows.minOf { it.document.createdAt },
            closedAt = rows.mapNotNull { it.document.closedAt }.maxOrNull(),
            items = mergeItems(first.type, rows.flatMap { it.document.items })
        )
    }

    private fun mergeItems(type: DocumentType, items: List<DocumentItem>): List<DocumentItem> = when (type) {
        DocumentType.PRICE -> items
            .groupBy { "${it.art.trim().uppercase()}|${it.uid.orEmpty()}|${it.charUid.orEmpty()}" }
            .map { (key, lines) ->
                lines.maxBy { it.timestamp }.copy(id = stableUuid("merged-price-item:$key"))
            }
        DocumentType.WRITEOFF, DocumentType.STOCKIN -> items
            .groupBy {
                "${it.art.trim().uppercase()}|${it.uid.orEmpty()}|${it.charUid.orEmpty()}|" +
                    "${it.warehouse.trim().lowercase()}|${it.cell.trim().lowercase()}"
            }
            .map { (key, lines) ->
                lines.maxBy { it.timestamp }.copy(
                    id = stableUuid("merged-stock-item:${type.name}:$key"),
                    meters = lines.sumOf { it.meters }
                )
            }
        DocumentType.MOVE -> items
            .groupBy {
                "${it.art.trim().uppercase()}|${it.uid.orEmpty()}|${it.charUid.orEmpty()}|" +
                    "${it.fromWarehouse.trim().lowercase()}|${it.fromCell.trim().lowercase()}|" +
                    "${it.toWarehouse.trim().lowercase()}|${it.toCell.trim().lowercase()}"
            }
            .map { (key, lines) ->
                lines.maxBy { it.timestamp }.copy(
                    id = stableUuid("merged-move-item:$key"),
                    meters = lines.sumOf { it.meters }
                )
            }
        DocumentType.RECEIVE -> items
    }

    private fun stableUuid(seed: String): String =
        UUID.nameUUIDFromBytes(seed.toByteArray(StandardCharsets.UTF_8)).toString()
}

private enum class SyncRowResult {
    SENT,
    QUEUED,
    ERROR
}

private data class OutboxDocument(
    val outbox: OutboxEntity,
    val document: WarehouseDocument
)

private data class SyncBatch(
    val rows: List<OutboxDocument>,
    val document: WarehouseDocument,
    val idempotencyKey: String
)

internal fun WarehouseDocument.priceDailyBusinessKey(settings: AppSettings): String? {
    if (type != DocumentType.PRICE) return null
    val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(createdAt))
    val organization = settings.oneCOrganization.businessKeyPart("no-org")
    val priceType = settings.oneCDefaultPriceType.businessKeyPart("no-price-type")
    val currency = (items.firstOrNull { it.priceDocCurrency.isNotBlank() }?.priceDocCurrency
        ?: settings.oneCAccountingCurrency.trim().ifBlank { "UE" })
        .businessKeyPart("ue")
    return listOf("PRICE", day, organization, priceType, currency).joinToString("|")
}

private fun String.businessKeyPart(fallback: String): String =
    trim().ifBlank { fallback }.lowercase(Locale.ROOT)

/**
 * Формирует payload документа для middleware → 1С УНФ.
 *
 * Поля 1С УНФ которые добавляются из настроек:
 * - organization    → Организация (обязательна во всех документах)
 * - writeoffReason  → Статья списания (обязательна для Списания)
 * - priceType       → Вид цены (обязателен для Установки цен)
 * - currency        → Валюта (для ценовых документов)
 *
 * Поля которые middleware должен разрешить сам (name → GUID):
 * - docWarehouse    → Склад.Ref
 * - wh/fromWh/toWh  → Склад.Ref
 * - cell/fromCell/toCell → ЯчейкаСклада.Ref
 */
internal fun WarehouseDocument.toPayload(settings: AppSettings): DocumentPayload {
    val organization = settings.oneCOrganization.takeIf { it.isNotBlank() }
    val priceBatchKey = priceDailyBusinessKey(settings)

    val (writeoffReason, priceType, currency) = when (type) {
        DocumentType.WRITEOFF -> Triple(
            settings.oneCDefaultWriteoffReason.takeIf { it.isNotBlank() },
            null,
            null
        )
        DocumentType.PRICE -> {
            val docCur = items.firstOrNull { it.priceDocCurrency.isNotBlank() }?.priceDocCurrency
                ?: settings.oneCAccountingCurrency.trim().ifBlank { "UE" }
            Triple(
                null,
                settings.oneCDefaultPriceType.takeIf { it.isNotBlank() },
                docCur
            )
        }
        // RECEIVE → "Оприходование запасов" в 1С, поставщик не нужен. Отрезы и фото — в строках.
        DocumentType.RECEIVE, DocumentType.MOVE, DocumentType.STOCKIN -> Triple(null, null, null)
    }

    return DocumentPayload(
        id = id,
        name = name,
        status = if (status == DocumentStatus.ACTIVE) "active" else "closed",
        createdAt = DateFormats.toIso(createdAt),
        syncStatus = syncState.name.lowercase(),
        items = items.map { it.toPayload(settings, type) },
        organization = organization,
        writeoffReason = writeoffReason,
        priceType = priceType,
        currency = currency,
        priceBatchKey = priceBatchKey,
        upsertDailyPriceDocument = if (type == DocumentType.PRICE) true else null,
        closedAt = closedAt?.let { DateFormats.toIso(it) },
        docWarehouse = docWarehouse.takeIf { it.isNotBlank() },
        sentAt = sentAt?.let { DateFormats.toIso(it) },
        notes = notes.takeIf { it.isNotBlank() },
        responsible = responsible.takeIf { it.isNotBlank() }
    )
}

internal fun DocumentItem.toPayload(settings: AppSettings, docType: DocumentType): DocumentItemPayload {
    val hasMeters = meters > 0.0
    val uom = if (hasMeters) settings.oneCDefaultUom else null
    // Locale.US — иначе на ru_RU-устройствах выйдет "3,50" вместо "3.50",
    // и middleware/1С получит невалидное число. См. SyncPayloadMappingTest.
    val metersStr = if (hasMeters) String.format(java.util.Locale.US, "%.2f", meters) else null

    // PRICE: приоритет — снимок (snapshot), иначе текущее значение поля newPrice/oldPrice.
    // Для остальных типов — просто newPrice/oldPrice если задано.
    val (price, old, priceRubOut, priceRubOldOut, fxRate, lineCurrency) = if (docType == DocumentType.PRICE) {
        val pMain = priceUeSnapshot.takeIf { it.isNotBlank() } ?: newPrice.takeIf { it.isNotBlank() }
        val oldMain = if (priceUeSnapshot.isNotBlank()) {
            priceOldUeSnapshot.takeIf { it.isNotBlank() }
        } else {
            oldPrice.takeIf { it.isNotBlank() }
        }
        PriceTuple(
            price = pMain,
            old = oldMain,
            priceRub = priceRubSnapshot.takeIf { it.isNotBlank() },
            priceRubOld = priceOldRubSnapshot.takeIf { it.isNotBlank() },
            fxRate = priceFxRate.takeIf { it.isNotBlank() },
            lineCurrency = priceDocCurrency.takeIf { it.isNotBlank() }
        )
    } else {
        PriceTuple(
            price = newPrice.takeIf { it.isNotBlank() },
            old = oldPrice.takeIf { it.isNotBlank() },
            priceRub = null,
            priceRubOld = null,
            fxRate = null,
            lineCurrency = null
        )
    }

    return DocumentItemPayload(
        id = id,
        art = art,
        ts = DateFormats.toIso(timestamp),
        uid = uid?.takeIf { it.isNotBlank() },
        charUid = charUid?.takeIf { it.isNotBlank() },
        charName = charName?.takeIf { it.isNotBlank() },
        namePrint = namePrint.takeIf { it.isNotBlank() },
        fullName = fullName.takeIf { it.isNotBlank() },
        width = width.takeIf { it.isNotBlank() },
        density = density.takeIf { it.isNotBlank() },
        brand = brand.takeIf { it.isNotBlank() },
        composition = composition.takeIf { it.isNotBlank() },
        images = images.takeIf { it.isNotEmpty() },
        cuts = cuts.takeIf { it.isNotEmpty() }?.map { it.toPayload() },
        fromWarehouse = fromWarehouse.takeIf { it.isNotBlank() },
        fromCell = fromCell.takeIf { it.isNotBlank() },
        toWarehouse = toWarehouse.takeIf { it.isNotBlank() },
        toCell = toCell.takeIf { it.isNotBlank() },
        warehouse = warehouse.takeIf { it.isNotBlank() },
        cell = cell.takeIf { it.isNotBlank() },
        meters = metersStr,
        uom = uom,
        price = price,
        oldPrice = old,
        priceRub = priceRubOut,
        priceRubOld = priceRubOldOut,
        fxRate = fxRate,
        currency = lineCurrency
    )
}

private data class PriceTuple(
    val price: String?,
    val old: String?,
    val priceRub: String?,
    val priceRubOld: String?,
    val fxRate: String?,
    val lineCurrency: String?
)

internal fun ReceiveCut.toPayload(): ReceiveCutPayload = ReceiveCutPayload(
    warehouse = warehouse,
    meters = meters,
    cell = cell
)
