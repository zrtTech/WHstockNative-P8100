package ru.whstock.app.data.repo

import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.PendingProductEdit
import ru.whstock.app.domain.model.PriceLineSnapshots
import ru.whstock.app.domain.usecase.AutoDocumentGenerator

class ProductEditCoordinator(
    private val documentRepository: DocumentRepository,
    private val productRepository: ProductRepository,
    private val settingsRepository: SettingsRepository,
    private val uiStateRepository: UiStateRepository
) {
    suspend fun prepare(edit: PendingProductEdit): PendingProductEdit {
        if (edit.documentsCreated) return edit
        AutoDocumentGenerator(documentRepository).generate(
            articul = edit.current.articul,
            uid = edit.current.uid,
            oldRows = edit.baseline.stockRows,
            newRows = edit.current.stockRows,
            operationId = edit.editId,
            scheduleSync = false,
            operationTimestamp = edit.timestamp
        )
        preparePrice(edit)
        val prepared = edit.copy(documentsCreated = true)
        uiStateRepository.upsertPendingProductEdit(prepared)
        return prepared
    }

    suspend fun prepareAll(): List<PendingProductEdit> =
        uiStateRepository.getPendingProductEdits().map { prepare(it) }

    suspend fun preparePreviousDays(now: Long = System.currentTimeMillis()): List<PendingProductEdit> {
        val today = dayKey(now)
        return uiStateRepository.getPendingProductEdits()
            .filter { dayKey(it.timestamp) != today }
            .map { prepare(it) }
    }

    suspend fun pushPreparedMetadata(): Pair<Int, Int> {
        var success = 0
        var failed = 0
        uiStateRepository.getPendingProductEdits().filter { it.documentsCreated }.forEach { edit ->
            productRepository.pushProductChanges(edit.current).fold(
                onSuccess = {
                    uiStateRepository.deletePendingProductEdit(edit.editId)
                    success++
                },
                onFailure = { failed++ }
            )
        }
        return success to failed
    }

    private suspend fun preparePrice(edit: PendingProductEdit) {
        val current = edit.current
        val baseline = edit.baseline
        if (kotlin.math.abs(current.priceRub - baseline.priceRub) <= 0.001 || current.priceRub <= 0) return
        val settings = settingsRepository.getSettings()
        val snapshots = if (current.priceUe > 0) {
            PriceLineSnapshots.fromUeAmounts(current.priceUe, baseline.priceUe, settings)
        } else {
            PriceLineSnapshots.fromRubAmounts(current.priceRub, baseline.priceRub, settings).getOrNull()
        } ?: return
        documentRepository.ensureAutoDocumentQueued(
            docId = stableUuid("auto-price-doc:${edit.editId}"),
            type = DocumentType.PRICE,
            name = "Авто-цена ${current.articul}",
            item = DocumentItem(
                id = stableUuid("auto-price-item:${edit.editId}"),
                art = current.articul,
                uid = current.uid,
                charUid = current.selectedCharacteristicUid,
                charName = current.selectedCharacteristicName,
                timestamp = edit.timestamp,
                newPrice = snapshots.ueNewFormatted,
                oldPrice = snapshots.ueOldFormatted,
                priceDocCurrency = snapshots.docCurrency,
                priceFxRate = snapshots.fxRateFormatted,
                priceRubSnapshot = snapshots.rubNewFormatted,
                priceUeSnapshot = snapshots.ueNewFormatted,
                priceOldRubSnapshot = snapshots.rubOldFormatted,
                priceOldUeSnapshot = snapshots.ueOldFormatted
            ),
            idempotencyKey = "auto-price:${edit.editId}",
            scheduleSync = false,
            createdAt = edit.timestamp
        )
    }

    private fun stableUuid(seed: String): String =
        UUID.nameUUIDFromBytes(seed.toByteArray(StandardCharsets.UTF_8)).toString()

    private fun dayKey(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestamp))
}
