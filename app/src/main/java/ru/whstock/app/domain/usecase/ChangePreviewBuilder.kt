package ru.whstock.app.domain.usecase

import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.StockRow
import kotlin.math.abs

/**
 * Строит человекочитаемое превью изменений товара, которое будет показано
 * менеджеру перед синхронизацией с 1С.
 *
 * Логика расчёта изменений остатков **полностью совпадает** с [AutoDocumentGenerator]
 * — это превью того же набора документов, который потом реально создастся.
 */
object ChangePreviewBuilder {

    data class Preview(
        val priceLine: String?,           // null если цена не менялась
        val stockLines: List<String>,     // строки изменений остатков (Перемещение/Списание/Оприходование)
        val metadataLines: List<String>,  // изменённые поля карточки (название, ширина, состав…)
        val photoChanged: Boolean
    ) {
        val isEmpty: Boolean
            get() = priceLine == null && stockLines.isEmpty() && metadataLines.isEmpty() && !photoChanged

        val totalDocsCount: Int
            get() = stockLines.size + (if (priceLine != null) 1 else 0)
    }

    fun build(baseline: Product?, current: Product): Preview {
        if (baseline == null) {
            return Preview(null, emptyList(), emptyList(), current.pendingPhotoBase64 != null)
        }
        return Preview(
            priceLine = priceLine(baseline, current),
            stockLines = stockLines(baseline.stockRows, current.stockRows),
            metadataLines = metadataLines(baseline, current),
            photoChanged = current.pendingPhotoBase64 != null
        )
    }

    private fun priceLine(old: Product, new: Product): String? {
        val diff = abs(new.priceRub - old.priceRub)
        if (diff <= 0.001 || new.priceRub <= 0.0) return null
        return "Цена: %.2f ₽ → %.2f ₽".format(old.priceRub, new.priceRub)
    }

    /**
     * Строит человекочитаемое описание изменений остатков.
     * Алгоритм идентичен [AutoDocumentGenerator.generate].
     */
    private fun stockLines(oldRows: List<StockRow>, newRows: List<StockRow>): List<String> {
        val lines = mutableListOf<String>()
        val oldByKey = oldRows.associateBy { rowKey(it) }
        val newByKey = newRows.associateBy { rowKey(it) }
        val consumedAsMoveTargets = mutableSetOf<String>()

        // Шаг 1: удалённые строки
        for ((key, oldRow) in oldByKey) {
            if (key in newByKey || oldRow.meters <= 0.0) continue

            val candidates = newByKey.values.filter { rowKey(it) !in oldByKey && it.meters > 0.0 }
            val sameWh = candidates.firstOrNull {
                it.warehouse.equals(oldRow.warehouse, ignoreCase = true) &&
                    !it.cell.equals(oldRow.cell, ignoreCase = true)
            }
            val crossWh = if (sameWh == null) {
                candidates.firstOrNull { c ->
                    !c.warehouse.equals(oldRow.warehouse, ignoreCase = true) &&
                        rowKey(c) !in consumedAsMoveTargets &&
                        abs(c.meters - oldRow.meters) / oldRow.meters.coerceAtLeast(0.001) < 0.01
                }
            } else null
            val moveTo = sameWh ?: crossWh

            if (moveTo != null) {
                consumedAsMoveTargets.add(rowKey(moveTo))
                lines += "Перемещение: ${formatLoc(oldRow)} → ${formatLoc(moveTo)} (${formatM(minOf(oldRow.meters, moveTo.meters))})"
            } else {
                lines += "Списание: ${formatLoc(oldRow)} (${formatM(oldRow.meters)})"
            }
        }

        // Шаг 2: новые строки (не использованные как target перемещения)
        for ((key, newRow) in newByKey) {
            if (key in oldByKey || newRow.meters <= 0.0) continue
            if (rowKey(newRow) in consumedAsMoveTargets) continue
            lines += "Оприходование: ${formatLoc(newRow)} (${formatM(newRow.meters)})"
        }

        // Шаг 3: изменения метража по тому же ключу
        for ((key, oldRow) in oldByKey) {
            val newRow = newByKey[key] ?: continue
            val diff = newRow.meters - oldRow.meters
            if (abs(diff) <= 0.001) continue
            lines += if (diff < 0) {
                "Списание: ${formatLoc(oldRow)} (${formatM(-diff)})"
            } else {
                "Оприходование: ${formatLoc(newRow)} (${formatM(diff)})"
            }
        }

        return lines
    }

    private fun metadataLines(old: Product, new: Product): List<String> {
        val changes = mutableListOf<String>()
        if (old.name != new.name) changes += "название"
        if (old.namePrint != new.namePrint) changes += "наименование для печати"
        if (old.fullName != new.fullName) changes += "полное наименование"
        if (old.width != new.width) changes += "ширина"
        if (old.density != new.density) changes += "плотность"
        if (old.brand != new.brand) changes += "бренд"
        if (old.composition != new.composition) changes += "состав"
        return changes
    }

    private fun rowKey(row: StockRow): String =
        "${row.warehouse.trim().lowercase()}|${row.cell.trim().lowercase()}"

    private fun formatLoc(row: StockRow): String {
        val wh = row.warehouse.ifBlank { "—" }
        val cell = row.cell.ifBlank { "—" }
        return "$wh / $cell"
    }

    private fun formatM(m: Double): String = "%.2f м".format(m)
}
