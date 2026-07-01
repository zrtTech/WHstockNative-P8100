package ru.whstock.app.data.repo

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.data.db.A4BufferEntity
import ru.whstock.app.data.db.PendingProductEditEntity
import ru.whstock.app.data.db.UiStateDao
import ru.whstock.app.domain.model.A4ItemDetails
import ru.whstock.app.domain.model.PendingProductEdit
import ru.whstock.app.domain.model.Product

class UiStateRepository(private val dao: UiStateDao) {
    fun observeA4Arts(): Flow<List<String>> =
        dao.observeA4Buffer().map { items -> items.map { it.art } }

    fun observeA4Details(): Flow<Map<String, A4ItemDetails>> =
        dao.observeA4Buffer().map { items ->
            items
                .filter { it.priceRub > 0.0 || it.totalMeters > 0.0 }
                .associate { item ->
                    item.art to A4ItemDetails(
                        art = item.art,
                        priceRub = item.priceRub,
                        totalMeters = item.totalMeters
                    )
                }
        }

    fun observePendingProductEdits(): Flow<List<PendingProductEdit>> =
        dao.observePendingProductEdits().map(::mapPendingEdits)

    suspend fun getPendingProductEdits(): List<PendingProductEdit> =
        mapPendingEdits(dao.getPendingProductEdits())

    private fun mapPendingEdits(rows: List<PendingProductEditEntity>): List<PendingProductEdit> =
        rows.mapNotNull { row ->
                val baseline = JsonCodec.fromJson<Product>(row.baselineJson)
                val current = JsonCodec.fromJson<Product>(row.currentJson)
                if (baseline == null || current == null) {
                    null
                } else {
                    PendingProductEdit(
                        articul = current.articul,
                        baseline = baseline,
                        current = current,
                        timestamp = row.timestamp,
                        editId = row.editId.ifBlank { java.util.UUID.randomUUID().toString() },
                        documentsCreated = row.documentsCreated
                    )
                }
            }

    suspend fun replaceA4Buffer(arts: List<String>, details: Map<String, A4ItemDetails>) {
        val now = System.currentTimeMillis()
        dao.replaceA4Buffer(
            arts.distinct().take(10).mapIndexed { index, art ->
                val detail = details[art]
                A4BufferEntity(
                    art = art,
                    position = index,
                    priceRub = detail?.priceRub ?: 0.0,
                    totalMeters = detail?.totalMeters ?: 0.0,
                    updatedAt = now
                )
            }
        )
    }

    suspend fun upsertPendingProductEdit(edit: PendingProductEdit) {
        dao.deleteLegacyPendingProductEdit(edit.current.articul.trim())
        dao.upsertPendingProductEdit(
            PendingProductEditEntity(
                articul = pendingEditStorageKey(edit),
                baselineJson = JsonCodec.toJson(edit.baseline),
                currentJson = JsonCodec.toJson(edit.current),
                timestamp = edit.timestamp,
                editId = edit.editId,
                documentsCreated = edit.documentsCreated
            )
        )
    }

    suspend fun deletePendingProductEdit(editId: String) {
        dao.deletePendingProductEditById(editId)
    }

    suspend fun clearPendingProductEdits() {
        dao.clearPendingProductEdits()
    }
}

internal fun pendingEditStorageKey(edit: PendingProductEdit): String {
    val characteristic = edit.current.selectedCharacteristicUid.orEmpty().trim()
        .ifBlank { edit.current.selectedCharacteristicName.orEmpty().trim() }
        .ifBlank { "default" }
    return "${edit.current.articul.trim().uppercase()}|${characteristic.lowercase()}"
}
