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
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.ReceiveCut
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument
import ru.whstock.app.domain.usecase.DocumentSyncValidator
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

        // Parallel dispatch with bounded concurrency (chunks of SYNC_CONCURRENCY).
        // Each async block returns a row result so one bad document does not mask others.
        // Counting is done AFTER all coroutines complete — avoids sent++/errors++ race condition.
        val results = coroutineScope {
            pending.chunked(SYNC_CONCURRENCY).flatMap { chunk ->
                chunk.map { outbox ->
                    async {
                        val document = documentRepository.getDocument(outbox.docId)
                            ?: return@async SyncRowResult.ERROR
                        // Backward-compat: строки outbox из старых версий БД (до MIGRATION_10_11)
                        // имеют пустой idempotencyKey. Формируем стабильный fallback — `doc:<id>:<addedAt>`,
                        // чтобы middleware мог дедуплицировать даже для legacy-очереди.
                        val idempotencyKey = outbox.idempotencyKey
                            .takeIf { it.isNotBlank() }
                            ?: "doc:${outbox.docId}:${outbox.addedAt}"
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
                            documentRepository.updateSyncState(
                                document.id,
                                SyncState.ERROR,
                                validationError.summary(),
                                errorInfo = validationError,
                                payloadJson = payloadJson
                            )
                            logRepository.log("sync document ${document.id}: ${validationError.summary()}")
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
                                documentRepository.updateSyncState(
                                    document.id,
                                    SyncState.ERROR,
                                    errorInfo.summary(),
                                    errorInfo = errorInfo,
                                    payloadJson = payloadJson
                                )
                                logRepository.log("sync document ${document.id}: ${errorInfo.summary()} corr=${errorInfo.correlationId}")
                                return@async SyncRowResult.ERROR
                            }
                            if (resultBody?.queued == true && resultBody.oneCRef.isNullOrBlank()) {
                                documentRepository.updateSyncState(
                                    document.id,
                                    SyncState.QUEUED_ON_SERVER,
                                    oneCRef = null,
                                    errorInfo = ru.whstock.app.domain.model.AppErrorInfo(
                                        source = ru.whstock.app.domain.model.AppErrorSource.MIDDLEWARE,
                                        operation = "post-document",
                                        severity = ru.whstock.app.domain.model.AppErrorSeverity.INFO,
                                        retryable = true,
                                        serverCode = "QUEUED_ON_SERVER",
                                        message = resultBody.message.ifBlank { "Документ принят middleware в очередь" },
                                        docId = document.id,
                                        docType = document.type.name,
                                        idempotencyKey = idempotencyKey,
                                        correlationId = resultBody.correlationId.ifBlank { correlationId }
                                    ),
                                    payloadJson = payloadJson
                                )
                                return@async SyncRowResult.QUEUED
                            }
                            // Extract 1C GUID if middleware returned it
                            val oneCRef = resultBody?.oneCRef
                            documentRepository.updateSyncState(
                                document.id, SyncState.SENT, oneCRef = oneCRef
                            )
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
                            documentRepository.updateSyncState(
                                document.id,
                                SyncState.ERROR,
                                errorInfo.summary(),
                                errorInfo = errorInfo,
                                payloadJson = payloadJson
                            )
                            logRepository.log("sync document ${document.id}: ${errorInfo.summary()} corr=${errorInfo.correlationId}")
                            SyncRowResult.ERROR
                        }
                    }
                }.awaitAll()
            }
        }
        results.count { it == SyncRowResult.SENT } to results.count { it == SyncRowResult.ERROR }
    }.onFailure { logRepository.log("flush outbox: ${it.message}") }
}

private enum class SyncRowResult {
    SENT,
    QUEUED,
    ERROR
}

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
