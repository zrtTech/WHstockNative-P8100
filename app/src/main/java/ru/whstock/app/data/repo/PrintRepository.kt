package ru.whstock.app.data.repo

import ru.whstock.app.data.api.PrintA4Request
import ru.whstock.app.data.api.PrintHangerRequest
import ru.whstock.app.data.api.PrintLabelRequest
import ru.whstock.app.data.api.PrintStockRowPayload
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.Product

class PrintRepository(
    private val apiFactory: ApiFactory,
    private val settingsRepository: SettingsRepository,
    private val logRepository: LogRepository
) {
    suspend fun printClientLabel(product: Product): Result<Unit> =
        printLabel("client", settingsRepository.getSettings().printerClient, product)

    suspend fun printWarehouseLabel(
        articul: String,
        brand: String,
        composition: String,
        width: String,
        density: String,
        priceRub: Double,
        ean13: String,
        charName: String,
        stockRows: List<PrintStockRowPayload>
    ): Result<Unit> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.isLocalPrintMode()) return@runCatching

        val api = apiFactory.create(settings)
            ?: error("Печать недоступна: URL сервера не настроен. Укажите сервер в настройках.")
        val response = api.printLabel(
            PrintLabelRequest(
                labelType = "warehouse",
                printerName = settings.printerWarehouse,
                articul = articul,
                brand = brand,
                composition = composition,
                width = width,
                density = density,
                priceRub = priceRub,
                ean13 = ean13,
                charName = charName,
                stockRows = stockRows
            )
        )
        if (!response.isSuccessful) {
            error("Печать недоступна: сервер печати не ответил (HTTP ${response.code()}). Проверьте связь и имя принтера.")
        }
    }.onFailure { logRepository.log("ERROR print warehouse: ${it.message}") }

    suspend fun printHanger(product: Product): Result<Unit> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.isLocalPrintMode()) return@runCatching
        val api = apiFactory.create(settings)
            ?: error("Печать недоступна: URL сервера не настроен.")
        val response = api.printHanger(
            PrintHangerRequest(
                articul = product.articul,
                uid = product.uid,
                printerName = settings.printerHanger
            )
        )
        if (!response.isSuccessful) {
            error("Печать недоступна: сервер печати не ответил (HTTP ${response.code()}).")
        }
    }.onFailure { logRepository.log("ERROR print hanger: ${it.message}") }

    suspend fun printA4(articuls: List<String>): Result<Unit> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.isLocalPrintMode()) return@runCatching
        val api = apiFactory.create(settings)
            ?: error("Печать недоступна: URL сервера не настроен.")
        val response = api.printA4(PrintA4Request(articuls.distinct().take(10), settings.printerA4))
        if (!response.isSuccessful) {
            error("Печать недоступна: сервер печати не ответил (HTTP ${response.code()}).")
        }
    }.onFailure { logRepository.log("ERROR print a4: ${it.message}") }

    private suspend fun printLabel(labelType: String, printer: String, product: Product): Result<Unit> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.isLocalPrintMode()) return@runCatching

        val api = apiFactory.create(settings)
            ?: error("Печать недоступна: URL сервера не настроен.")
        val response = api.printLabel(
            PrintLabelRequest(
                labelType = labelType,
                printerName = printer,
                articul = product.articul,
                brand = product.brand,
                composition = product.composition,
                width = product.width,
                density = product.density,
                priceRub = product.priceRub,
                ean13 = product.ean13.ifBlank { product.articul },
                charName = product.selectedCharacteristicName.orEmpty(),
                stockRows = product.stockRows.map {
                    PrintStockRowPayload(
                        warehouse = it.warehouse,
                        cell = it.cell,
                        meters = it.meters,
                        qty = it.meters
                    )
                }
            )
        )
        if (!response.isSuccessful) {
            error("Печать недоступна: сервер печати не ответил (HTTP ${response.code()}). Проверьте связь и имя принтера.")
        }
    }.onFailure { logRepository.log("ERROR print label: ${it.message}") }
}

private fun AppSettings.isLocalPrintMode(): Boolean =
    developerOfflineMode || kioskDemoMode
