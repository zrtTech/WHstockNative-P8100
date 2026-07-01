package ru.whstock.app.domain.usecase

import java.nio.charset.StandardCharsets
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
        newRows: List<StockRow>,
        operationId: String? = null,
        scheduleSync: Boolean = true,
        operationTimestamp: Long = System.currentTimeMillis()
    ): AutoDocResult {
        var writeoffs = 0
        var stockins = 0
        var moves = 0
        var operationIndex = 0

        val oldByKey = oldRows.sortedBy { rowKey(it) }.associateBy { rowKey(it) }
        val newByKey = newRows.sortedBy { rowKey(it) }.associateBy { rowKey(it) }

        // Сколько метров новой строки уже покрыто перемещениями из старых строк.
        // Остаток новой строки должен стать STOCKIN, а не потеряться.
        val movedIntoTargets = mutableMapOf<String, Double>()

        fun remainingTargetMeters(row: StockRow): Double =
            (row.meters - movedIntoTargets.getOrDefault(rowKey(row), 0.0)).coerceAtLeast(0.0)

        suspend fun createAutoDocument(type: DocumentType, name: String, item: DocumentItem) {
            val stableKey = operationId?.let { "$it:${type.name}:${operationIndex++}" }
            if (stableKey == null) {
                val docId = documentRepository.createDocument(type, name)
                documentRepository.saveItem(docId, item.copy(id = UUID.randomUUID().toString()))
                documentRepository.closeAndQueueSync(docId, type)
            } else {
                documentRepository.ensureAutoDocumentQueued(
                    docId = stableUuid("auto-doc:$stableKey"),
                    type = type,
                    name = name,
                    item = item.copy(id = stableUuid("auto-item:$stableKey")),
                    idempotencyKey = "auto-doc:$stableKey",
                    scheduleSync = scheduleSync,
                    createdAt = operationTimestamp
                )
            }
        }

        // ── Шаг 1: удалённые строки (ключ исчез) ──────────────────────────────
        for ((key, oldRow) in oldByKey) {
            if (key in newByKey || oldRow.meters <= 0.0) continue

            val newCandidates = newByKey.values
                .filter { rowKey(it) !in oldByKey && remainingTargetMeters(it) > 0.001 }
                .sortedBy { rowKey(it) }

            // a) Тот же склад, другая ячейка → внутрисклад. перемещение
            val sameWarehouseMove = newCandidates.firstOrNull {
                it.warehouse.equals(oldRow.warehouse, ignoreCase = true) &&
                !it.cell.equals(oldRow.cell, ignoreCase = true)
            }

            // b) Другой склад, метраж совпадает в пределах 1% → кросс-складское перемещение
            val crossWarehouseMove = if (sameWarehouseMove == null) {
                newCandidates.firstOrNull { candidate ->
                    !candidate.warehouse.equals(oldRow.warehouse, ignoreCase = true) &&
                    kotlin.math.abs(remainingTargetMeters(candidate) - oldRow.meters) /
                        oldRow.meters.coerceAtLeast(0.001) < 0.01
                }
            } else null

            val moveTo = sameWarehouseMove ?: crossWarehouseMove

            if (moveTo != null) {
                val moveMeters = minOf(oldRow.meters, remainingTargetMeters(moveTo))
                createAutoDocument(
                    DocumentType.MOVE,
                    "Авто-перемещение $articul",
                    DocumentItem(
                        id = "",
                        art = articul, uid = uid,
                        timestamp = operationTimestamp,
                        fromWarehouse = oldRow.warehouse, fromCell = oldRow.cell,
                        toWarehouse = moveTo.warehouse, toCell = moveTo.cell,
                        meters = moveMeters
                    )
                )
                movedIntoTargets[rowKey(moveTo)] =
                    movedIntoTargets.getOrDefault(rowKey(moveTo), 0.0) + moveMeters
                moves++

                val writeoffRemainder = oldRow.meters - moveMeters
                if (writeoffRemainder > 0.001) {
                    createAutoDocument(
                        DocumentType.WRITEOFF,
                        "Авто-списание $articul",
                        DocumentItem(
                            id = "",
                            art = articul, uid = uid,
                            timestamp = operationTimestamp,
                            warehouse = oldRow.warehouse, cell = oldRow.cell,
                            meters = writeoffRemainder
                        )
                    )
                    writeoffs++
                }
            } else {
                // Строка просто удалена → Списание
                createAutoDocument(
                    DocumentType.WRITEOFF,
                    "Авто-списание $articul",
                    DocumentItem(
                        id = "",
                        art = articul, uid = uid,
                        timestamp = operationTimestamp,
                        warehouse = oldRow.warehouse, cell = oldRow.cell,
                        meters = oldRow.meters
                    )
                )
                writeoffs++
            }
        }

        // ── Шаг 2: новые строки, не являющиеся целью перемещения ──────────────
        for ((key, newRow) in newByKey) {
            if (key in oldByKey || newRow.meters <= 0.0) continue
            val stockinMeters = remainingTargetMeters(newRow)
            if (stockinMeters <= 0.001) continue

            createAutoDocument(
                DocumentType.STOCKIN,
                "Авто-оприходование $articul",
                DocumentItem(
                    id = "",
                    art = articul, uid = uid,
                    timestamp = operationTimestamp,
                    warehouse = newRow.warehouse, cell = newRow.cell,
                    meters = stockinMeters
                )
            )
            stockins++
        }

        // ── Шаг 3: строки с тем же ключом, но изменённым метражом ─────────────
        for ((key, oldRow) in oldByKey) {
            val newRow = newByKey[key] ?: continue
            val diff = newRow.meters - oldRow.meters
            if (kotlin.math.abs(diff) <= 0.001) continue

            if (diff < 0) {
                // Метраж уменьшился → Списание на разницу
                createAutoDocument(
                    DocumentType.WRITEOFF,
                    "Авто-списание $articul",
                    DocumentItem(
                        id = "",
                        art = articul, uid = uid,
                        timestamp = operationTimestamp,
                        warehouse = oldRow.warehouse, cell = oldRow.cell,
                        meters = -diff
                    )
                )
                writeoffs++
            } else {
                // Метраж вырос → Оприходование на разницу
                createAutoDocument(
                    DocumentType.STOCKIN,
                    "Авто-оприходование $articul",
                    DocumentItem(
                        id = "",
                        art = articul, uid = uid,
                        timestamp = operationTimestamp,
                        warehouse = newRow.warehouse, cell = newRow.cell,
                        meters = diff
                    )
                )
                stockins++
            }
        }

        return AutoDocResult(writeoffs, stockins, moves)
    }

    private fun rowKey(row: StockRow): String =
        "${row.warehouse.trim().lowercase()}|${row.cell.trim().lowercase()}"

    private fun stableUuid(seed: String): String =
        UUID.nameUUIDFromBytes(seed.toByteArray(StandardCharsets.UTF_8)).toString()
}
