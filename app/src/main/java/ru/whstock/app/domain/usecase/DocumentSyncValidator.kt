package ru.whstock.app.domain.usecase

import ru.whstock.app.domain.model.AppErrorInfo
import ru.whstock.app.domain.model.AppErrorSeverity
import ru.whstock.app.domain.model.AppErrorSource
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.WarehouseDocument

object DocumentSyncValidator {
    fun validate(
        document: WarehouseDocument,
        settings: AppSettings,
        idempotencyKey: String,
        correlationId: String
    ): AppErrorInfo? {
        val errors = mutableListOf<String>()
        if (document.items.isEmpty()) errors += "Документ не содержит строк"
        if (settings.oneCOrganization.isBlank()) errors += "Не выбрана организация 1С"

        when (document.type) {
            DocumentType.RECEIVE -> validateReceive(document, errors)
            DocumentType.MOVE -> validateMove(document, errors)
            DocumentType.WRITEOFF -> validateWriteoff(document, settings, errors)
            DocumentType.STOCKIN -> validateStockin(document, errors)
            DocumentType.PRICE -> validatePrice(document, settings, errors)
        }

        return if (errors.isEmpty()) null else AppErrorInfo(
            source = AppErrorSource.VALIDATION,
            operation = "post-document",
            severity = AppErrorSeverity.WARN,
            retryable = false,
            serverCode = "VALIDATION_FAILED",
            message = errors.first(),
            details = errors.joinToString("\n"),
            docId = document.id,
            docType = document.type.name,
            idempotencyKey = idempotencyKey,
            correlationId = correlationId
        )
    }

    private fun validateReceive(document: WarehouseDocument, errors: MutableList<String>) {
        document.items.forEachIndexed { index, item ->
            if (item.cuts.isEmpty() && item.meters <= 0.0) errors += "Строка ${index + 1}: укажите метраж"
            item.cuts.forEachIndexed { cutIndex, cut ->
                if (cut.meters <= 0.0) errors += "Строка ${index + 1}, отрез ${cutIndex + 1}: метраж должен быть больше 0"
                if (cut.warehouse.isBlank()) errors += "Строка ${index + 1}, отрез ${cutIndex + 1}: выберите склад"
            }
        }
    }

    private fun validateMove(document: WarehouseDocument, errors: MutableList<String>) {
        document.items.forEachIndexed { index, item ->
            if (item.meters <= 0.0) errors += "Строка ${index + 1}: укажите метраж"
            if (item.fromWarehouse.isBlank()) errors += "Строка ${index + 1}: выберите склад откуда"
            if (item.toWarehouse.isBlank()) errors += "Строка ${index + 1}: выберите склад куда"
        }
    }

    private fun validateWriteoff(
        document: WarehouseDocument,
        settings: AppSettings,
        errors: MutableList<String>
    ) {
        if (settings.oneCDefaultWriteoffReason.isBlank()) errors += "Не выбрана причина списания 1С"
        document.items.forEachIndexed { index, item ->
            if (item.meters <= 0.0) errors += "Строка ${index + 1}: укажите метраж"
            if (item.warehouse.isBlank()) errors += "Строка ${index + 1}: выберите склад"
        }
    }

    private fun validateStockin(document: WarehouseDocument, errors: MutableList<String>) {
        document.items.forEachIndexed { index, item ->
            if (item.meters <= 0.0) errors += "Строка ${index + 1}: укажите метраж"
            if (item.warehouse.isBlank()) errors += "Строка ${index + 1}: выберите склад"
        }
    }

    private fun validatePrice(
        document: WarehouseDocument,
        settings: AppSettings,
        errors: MutableList<String>
    ) {
        if (settings.oneCDefaultPriceType.isBlank()) errors += "Не выбран вид цены 1С"
        val currency = document.items.firstOrNull { it.priceDocCurrency.isNotBlank() }?.priceDocCurrency
            ?: settings.oneCAccountingCurrency
        if (currency.isBlank()) errors += "Не выбрана валюта документа цен"
        document.items.forEachIndexed { index, item ->
            val price = item.priceUeSnapshot.ifBlank { item.newPrice }
            if (price.isBlank()) errors += "Строка ${index + 1}: укажите новую цену"
        }
    }
}
