package ru.whstock.app.domain.usecase

import java.util.UUID
import ru.whstock.app.data.repo.DocumentRepository
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.StockRow

/**
 * Генерирует авто-документы (WRITEOFF, STOCKIN, MOVE) при изменении строк остатков
 * в карточке товара менеджером.
 *
 * Соответствие документов 1С УНФ:
 *   WRITEOFF → СписаниеТоваров
 *   STOCKIN  → ОприходованиеТоваров
 *   MOVE     → ПеремещениеТоваров  (между складами ИЛИ ячейками)
 *
 * Правила сопоставления строк до/после:
 *   1. Ключ строки = склад + ячейка (lowercase).
 *   2. Строка пропала → ищем "куда" перемещение:
 *        a. Тот же склад, другая ячейка (новая строка) → MOVE
 *        b. Другой склад, схожий метраж (новая строка) → MOVE (кросс-складское перемещение)
 *        c. Иначе → WRITEOFF
 *   3. Строка появилась, не является "to" для шага 2 → STOCKIN
 *   4. Ключ строки совпал, метраж изменился:
 *        уменьшился → WRITEOFF на разницу
 *        увеличился → STOCKIN на разницу
 */
class AutoDocumentGenerator(
    private val documentRepository: DocumentRepository
) {
    data class AutoDocResult(
        val writeoffCount: Int = 0,
        val stockinCount: Int = 0,
        val moveCount: Int = 0
    ) {
        val totalCount get() = writeoffCount + stockinCount + moveCount
    }

    suspend fun generate(
        articul: String,
        uid: String?,
        oldRows: List<StockRow>,
        newRows: List<StockRow>
    ): AutoDocResult {
        var writeoffs = 0
        var stockins = 0
        var moves = 0

        val oldByKey = oldRows.associateBy { rowKey(it) }
        val newByKey = newRows.associateBy { rowKey(it) }

        // Ключи строк, уже обработанных как "to" для перемещения — не создаём STOCKIN повторно
        val consumedAsMoveTargets = mutableSetOf<String>()

        // ── Шаг 1: удалённые строки (ключ исчез) ──────────────────────────────
        for ((key, oldRow) in oldByKey) {
            if (key in newByKey || oldRow.meters <= 0.0) continue

            val newCandidates = newByKey.values.filter { rowKey(it) !in oldByKey && it.meters > 0.0 }

            // a) Тот же склад, другая ячейка → внутрисклад. перемещение
            val sameWarehouseMove = newCandidates.firstOrNull {
                it.warehouse.equals(oldRow.warehouse, ignoreCase = true) &&
                !it.cell.equals(oldRow.cell, ignoreCase = true)
            }

            // b) Другой склад, метраж совпадает в пределах 1% → кросс-складское перемещение
            val crossWarehouseMove = if (sameWarehouseMove == null) {
                newCandidates.firstOrNull { candidate ->
                    !candidate.warehouse.equals(oldRow.warehouse, ignoreCase = true) &&
                    !consumedAsMoveTargets.contains(rowKey(candidate)) &&
                    kotlin.math.abs(candidate.meters - oldRow.meters) / oldRow.meters.coerceAtLeast(0.001) < 0.01
                }
            } else null

            val moveTo = sameWarehouseMove ?: crossWarehouseMove

            if (moveTo != null) {
                val docId = documentRepository.createDocument(
                    DocumentType.MOVE, "Авто-перемещение $articul"
                )
                documentRepository.saveItem(docId, DocumentItem(
                    id = UUID.randomUUID().toString(),
                    art = articul, uid = uid,
                    timestamp = System.currentTimeMillis(),
                    fromWarehouse = oldRow.warehouse, fromCell = oldRow.cell,
                    toWarehouse = moveTo.warehouse, toCell = moveTo.cell,
                    meters = minOf(oldRow.meters, moveTo.meters)
                ))
                documentRepository.closeAndQueueSync(docId, DocumentType.MOVE)
                consumedAsMoveTargets.add(rowKey(moveTo))
                moves++
            } else {
                // Строка просто удалена → Списание
                val docId = documentRepository.createDocument(
                    DocumentType.WRITEOFF, "Авто-списание $articul"
                )
                documentRepository.saveItem(docId, DocumentItem(
                    id = UUID.randomUUID().toString(),
                    art = articul, uid = uid,
                    timestamp = System.currentTimeMillis(),
                    warehouse = oldRow.warehouse, cell = oldRow.cell,
                    meters = oldRow.meters
                ))
                documentRepository.closeAndQueueSync(docId, DocumentType.WRITEOFF)
                writeoffs++
            }
        }

        // ── Шаг 2: новые строки, не являющиеся целью перемещения ──────────────
        for ((key, newRow) in newByKey) {
            if (key in oldByKey || newRow.meters <= 0.0) continue
            if (rowKey(newRow) in consumedAsMoveTargets) continue

            val docId = documentRepository.createDocument(
                DocumentType.STOCKIN, "Авто-оприходование $articul"
            )
            documentRepository.saveItem(docId, DocumentItem(
                id = UUID.randomUUID().toString(),
                art = articul, uid = uid,
                timestamp = System.currentTimeMillis(),
                warehouse = newRow.warehouse, cell = newRow.cell,
                meters = newRow.meters
            ))
            documentRepository.closeAndQueueSync(docId, DocumentType.STOCKIN)
            stockins++
        }

        // ── Шаг 3: строки с тем же ключом, но изменённым метражом ─────────────
        for ((key, oldRow) in oldByKey) {
            val newRow = newByKey[key] ?: continue
            val diff = newRow.meters - oldRow.meters
            if (kotlin.math.abs(diff) <= 0.001) continue

            if (diff < 0) {
                // Метраж уменьшился → Списание на разницу
                val docId = documentRepository.createDocument(
                    DocumentType.WRITEOFF, "Авто-списание $articul"
                )
                documentRepository.saveItem(docId, DocumentItem(
                    id = UUID.randomUUID().toString(),
                    art = articul, uid = uid,
                    timestamp = System.currentTimeMillis(),
                    warehouse = oldRow.warehouse, cell = oldRow.cell,
                    meters = -diff
                ))
                documentRepository.closeAndQueueSync(docId, DocumentType.WRITEOFF)
                writeoffs++
            } else {
                // Метраж вырос → Оприходование на разницу
                val docId = documentRepository.createDocument(
                    DocumentType.STOCKIN, "Авто-оприходование $articul"
                )
                documentRepository.saveItem(docId, DocumentItem(
                    id = UUID.randomUUID().toString(),
                    art = articul, uid = uid,
                    timestamp = System.currentTimeMillis(),
                    warehouse = newRow.warehouse, cell = newRow.cell,
                    meters = diff
                ))
                documentRepository.closeAndQueueSync(docId, DocumentType.STOCKIN)
                stockins++
            }
        }

        return AutoDocResult(writeoffs, stockins, moves)
    }

    private fun rowKey(row: StockRow): String =
        "${row.warehouse.trim().lowercase()}|${row.cell.trim().lowercase()}"
}
