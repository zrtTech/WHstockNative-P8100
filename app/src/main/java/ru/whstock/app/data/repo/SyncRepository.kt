package ru.whstock.app.data.repo

import ru.whstock.app.core.common.DateFormats
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.data.api.PostDocumentRequest
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.ReceiveCut
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument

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
        var sent = 0
        var errors = 0
        for (outbox in documentRepository.getPendingOutbox()) {
            val document = documentRepository.getDocument(outbox.docId)
            if (document == null) continue
            val response = api.postDocument(
                PostDocumentRequest(
                    type = document.type.serverType,
                    data = document.toPayloadMap()
                )
            )
            if (response.isSuccessful) {
                documentRepository.updateSyncState(document.id, SyncState.SENT)
                sent++
            } else {
                documentRepository.updateSyncState(document.id, SyncState.ERROR, "HTTP ${response.code()}")
                logRepository.log("sync document ${document.id}: HTTP ${response.code()}")
                errors++
            }
        }
        sent to errors
    }.onFailure { logRepository.log("flush outbox: ${it.message}") }
}

private fun WarehouseDocument.toPayloadMap(): Map<String, Any?> {
    val map = linkedMapOf<String, Any?>(
        "id" to id,
        "name" to name,
        "status" to if (status == DocumentStatus.ACTIVE) "active" else "closed",
        "createdAt" to DateFormats.toIso(createdAt),
        "syncStatus" to syncState.name.lowercase(),
        "items" to items.map { it.toPayloadMap() }
    )
    if (closedAt != null) map["closedAt"] = DateFormats.toIso(closedAt)
    if (docWarehouse.isNotBlank()) map["docWarehouse"] = docWarehouse
    if (sentAt != null) map["sentAt"] = DateFormats.toIso(sentAt)
    return JsonCodec.fromJson<Map<String, Any?>>(JsonCodec.toJson(map)).orEmpty()
}

private fun DocumentItem.toPayloadMap(): Map<String, Any?> {
    val map = linkedMapOf<String, Any?>(
        "id" to id,
        "art" to art,
        "ts" to DateFormats.toIso(timestamp)
    )
    uid?.takeIf { it.isNotBlank() }?.let { map["uid"] = it }
    charUid?.takeIf { it.isNotBlank() }?.let { map["charUid"] = it }
    charName?.takeIf { it.isNotBlank() }?.let { map["charName"] = it }
    if (namePrint.isNotBlank()) map["namePrint"] = namePrint
    if (fullName.isNotBlank()) map["fullName"] = fullName
    if (width.isNotBlank()) map["w"] = width
    if (density.isNotBlank()) map["dens"] = density
    if (brand.isNotBlank()) map["brand"] = brand
    if (composition.isNotBlank()) map["comp"] = composition
    if (images.isNotEmpty()) map["images"] = images
    if (cuts.isNotEmpty()) map["cuts"] = cuts.map { it.toPayloadMap() }
    if (fromWarehouse.isNotBlank()) map["fromWh"] = fromWarehouse
    if (fromCell.isNotBlank()) map["fromCell"] = fromCell
    if (toWarehouse.isNotBlank()) map["toWh"] = toWarehouse
    if (toCell.isNotBlank()) map["toCell"] = toCell
    if (warehouse.isNotBlank()) map["wh"] = warehouse
    if (cell.isNotBlank()) map["cell"] = cell
    if (meters.isNotBlank()) map["m"] = meters
    if (newPrice.isNotBlank()) map["p"] = newPrice
    if (oldPrice.isNotBlank()) map["oldP"] = oldPrice
    return JsonCodec.fromJson<Map<String, Any?>>(JsonCodec.toJson(map)).orEmpty()
}

private fun ReceiveCut.toPayloadMap(): Map<String, Any?> = mapOf(
    "wh" to warehouse,
    "m" to meters,
    "c" to cell
)
