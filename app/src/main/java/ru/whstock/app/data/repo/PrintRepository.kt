package ru.whstock.app.data.repo

import com.google.gson.JsonParser
import retrofit2.Response
import ru.whstock.app.data.api.PrintA4Request
import ru.whstock.app.data.api.PrintHangerRequest
import ru.whstock.app.data.api.PrintLabelRequest
import ru.whstock.app.data.api.PrintStockRowPayload
import ru.whstock.app.data.api.SimpleResult
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.PrintResult
import ru.whstock.app.domain.model.PrintStatus
import ru.whstock.app.domain.model.Product

class PrintRepository(
    private val apiFactory: ApiFactory,
    private val settingsRepository: SettingsRepository,
    private val logRepository: LogRepository
) {
    suspend fun printClientLabel(product: Product): Result<PrintResult> =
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
    ): Result<PrintResult> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.isLocalPrintMode()) {
            return@runCatching PrintResponseMapper.localMode("Складская этикетка")
        }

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
        PrintResponseMapper.requireSuccess(response, "Складская этикетка")
    }.onSuccess {
        logRepository.log("PRINT warehouse status=${it.status} printer=${it.printerName} message=${it.message}")
    }.onFailure {
        logRepository.log("ERROR print warehouse: ${it.message}")
    }

    suspend fun printHanger(product: Product): Result<PrintResult> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.isLocalPrintMode()) {
            return@runCatching PrintResponseMapper.localMode("Хангер")
        }
        val api = apiFactory.create(settings)
            ?: error("Печать недоступна: URL сервера не настроен.")
        val response = api.printHanger(
            PrintHangerRequest(
                articul = product.articul,
                uid = product.uid,
                printerName = settings.printerHanger
            )
        )
        PrintResponseMapper.requireSuccess(response, "Хангер")
    }.onSuccess {
        logRepository.log("PRINT hanger art=${product.articul} status=${it.status} printer=${it.printerName} message=${it.message}")
    }.onFailure {
        logRepository.log("ERROR print hanger art=${product.articul}: ${it.message}")
    }

    suspend fun printA4(articuls: List<String>): Result<PrintResult> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.isLocalPrintMode()) {
            return@runCatching PrintResponseMapper.localMode("A4")
        }
        val api = apiFactory.create(settings)
            ?: error("Печать недоступна: URL сервера не настроен.")
        val response = api.printA4(PrintA4Request(articuls.distinct().take(10), settings.printerA4))
        PrintResponseMapper.requireSuccess(response, "A4")
    }.onSuccess {
        logRepository.log("PRINT a4 count=${articuls.distinct().take(10).size} status=${it.status} printer=${it.printerName} message=${it.message}")
    }.onFailure {
        logRepository.log("ERROR print a4: ${it.message}")
    }

    private suspend fun printLabel(labelType: String, printer: String, product: Product): Result<PrintResult> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.isLocalPrintMode()) {
            return@runCatching PrintResponseMapper.localMode("Этикетка")
        }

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
        PrintResponseMapper.requireSuccess(response, "Этикетка")
    }.onSuccess {
        logRepository.log("PRINT label art=${product.articul} status=${it.status} printer=${it.printerName} message=${it.message}")
    }.onFailure {
        logRepository.log("ERROR print label art=${product.articul}: ${it.message}")
    }
}

object PrintResponseMapper {
    fun localMode(label: String): PrintResult = PrintResult(
        status = PrintStatus.QUEUED_OR_ACCEPTED,
        message = "$label: демо/оффлайн режим, запрос печати пропущен",
        source = "LOCAL"
    )

    fun requireSuccess(response: Response<SimpleResult>, defaultLabel: String): PrintResult {
        if (!response.isSuccessful) {
            error(httpErrorMessage(response, defaultLabel))
        }

        val body = response.body()
        if (body?.ok == false) {
            error(body.errorMessage().ifBlank { body.message.ifBlank { "$defaultLabel: сервер вернул отказ печати" } })
        }

        val status = parseStatus(body?.status, body?.queued == true)
        return PrintResult(
            status = status,
            message = body?.message?.takeIf { it.isNotBlank() }
                ?: defaultSuccessMessage(defaultLabel, status, body?.printer.orEmpty()),
            printerName = body?.printer.orEmpty(),
            jobId = body?.jobId?.ifBlank { body.correlationId }.orEmpty(),
            source = "MIDDLEWARE"
        )
    }

    private fun parseStatus(raw: String?, queued: Boolean): PrintStatus {
        val normalized = raw.orEmpty().uppercase()
        return when {
            normalized == "SENT_TO_SERVER" -> PrintStatus.SENT_TO_SERVER
            normalized == "QUEUED_OR_ACCEPTED" || normalized == "QUEUED" || queued -> PrintStatus.QUEUED_OR_ACCEPTED
            normalized == "FAILED" -> PrintStatus.FAILED
            else -> PrintStatus.QUEUED_OR_ACCEPTED
        }
    }

    private fun defaultSuccessMessage(label: String, status: PrintStatus, printer: String): String {
        val target = printer.ifBlank { "принтер" }
        return when (status) {
            PrintStatus.SENT_TO_SERVER -> "$label: данные отправлены на $target"
            PrintStatus.QUEUED_OR_ACCEPTED -> "$label: задание передано в очередь $target"
            PrintStatus.FAILED -> "$label: печать не выполнена"
        }
    }

    private fun httpErrorMessage(response: Response<SimpleResult>, defaultLabel: String): String {
        val raw = response.errorBody()?.string().orEmpty()
        val parsed = parseErrorMessage(raw)
        return parsed.ifBlank { "$defaultLabel: сервер печати не ответил (HTTP ${response.code()})" }
    }

    private fun parseErrorMessage(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            val json = JsonParser.parseString(raw)
            when {
                json.isJsonObject -> {
                    val obj = json.asJsonObject
                    val error = obj.get("error")
                    when {
                        error == null || error.isJsonNull -> obj.get("message")?.asString.orEmpty()
                        error.isJsonPrimitive -> error.asString
                        error.isJsonObject -> error.asJsonObject.get("message")?.asString
                            ?: error.asJsonObject.get("code")?.asString
                            ?: error.toString()
                        else -> error.toString()
                    }
                }
                json.isJsonPrimitive -> json.asString
                else -> raw
            }
        }.getOrDefault(raw)
    }
}

private fun AppSettings.isLocalPrintMode(): Boolean =
    developerOfflineMode || kioskDemoMode
