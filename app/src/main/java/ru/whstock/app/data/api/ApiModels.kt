package ru.whstock.app.data.api

import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName

data class HealthResponse(
    val status: String = "",
    val time: String = ""
)

data class StatsResponse(
    val total: Int = 0,
    val pending: Int = 0,
    val synced: Int = 0,
    val errors: Int = 0,
    val products: Int = 0
)

data class StockRowDto(
    val warehouse: String? = null,
    val wh: String? = null,
    val cell: String? = null,
    val shelf: String? = null,
    val meters: Double? = null,
    val m: Double? = null,
    val qty: Double? = null
)

data class CharacteristicDto(
    val uid: String? = null,
    val name: String? = null,
    val priceRub: Double? = null,
    val stockRows: List<StockRowDto>? = null
)

data class ProductDto(
    val uid: String? = null,
    val id: String? = null,
    val articul: String? = null,
    val article: String? = null,
    val name: String? = null,
    val printName: String? = null,
    val namePrint: String? = null,
    val fullName: String? = null,
    val fullname: String? = null,
    val priceRub: Double? = null,
    val price: Double? = null,
    val priceUe: Double? = null,
    val width: String? = null,
    val composition: String? = null,
    val brand: String? = null,
    val density: String? = null,
    val dens: String? = null,
    val qty: Double? = null,
    val ean13: String? = null,
    val images: List<String>? = null,
    val photos: List<String>? = null,
    val gallery: List<String>? = null,
    val stockRows: List<StockRowDto>? = null,
    val stocks: List<StockRowDto>? = null,
    val characteristics: List<CharacteristicDto>? = null
)

data class PrinterDto(
    val name: String = "",
    val purpose: String = "",
    val type: String = "",
    val ip: String = "",
    val port: Int = 9100
)

data class PrintersResponse(
    val printers: List<PrinterDto> = emptyList()
)

data class SimpleResult(
    val ok: Boolean? = null,
    val status: String = "",
    val message: String = "",
    /** Legacy servers return a string; newer middleware returns an object. */
    val error: JsonElement? = null,
    val printer: String = "",
    val jobId: String = "",
    val details: String = "",
    val queued: Boolean = false,
    val correlationId: String = "",
    /**
     * GUID проведённого документа в 1С УНФ.
     * Middleware возвращает его после успешного POST /post-document.
     * Используется для отмены документа через POST /cancel-document.
     */
    val oneCRef: String? = null
) {
    fun errorMessage(): String = when {
        error == null || error.isJsonNull -> ""
        error.isJsonPrimitive -> error.asJsonPrimitive.asString
        error.isJsonObject -> {
            val obj = error.asJsonObject
            obj.get("message")?.takeIf { !it.isJsonNull }?.asString
                ?: obj.get("code")?.takeIf { !it.isJsonNull }?.asString
                ?: error.toString()
        }
        else -> error.toString()
    }

    fun errorCode(): String = error
        ?.takeIf { it.isJsonObject }
        ?.asJsonObject
        ?.get("code")
        ?.takeIf { !it.isJsonNull }
        ?.asString
        .orEmpty()

    fun errorSource(): String = error
        ?.takeIf { it.isJsonObject }
        ?.asJsonObject
        ?.get("source")
        ?.takeIf { !it.isJsonNull }
        ?.asString
        .orEmpty()

    fun errorRetryable(): Boolean? = error
        ?.takeIf { it.isJsonObject }
        ?.asJsonObject
        ?.get("retryable")
        ?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
        ?.asBoolean
}

/**
 * Запрос на отмену (Отмена проведения) документа в 1С УНФ.
 * [docId] — локальный UUID документа (для логов на сервере).
 * [oneCRef] — GUID документа в 1С, полученный при проводке.
 */
data class CancelDocumentRequest(
    val docId: String,
    val oneCRef: String
)

data class TriggerSyncResponse(
    val ok: Boolean = false,
    val sent: Int = 0,
    val errors: Int = 0,
    val logs: List<String> = emptyList()
)

/**
 * Обновление метаданных товара в 1С/middleware.
 *
 * ВАЖНО: stockRows и qty УДАЛЕНЫ намеренно.
 * Остатки по складам управляются ТОЛЬКО через документы (WRITEOFF/STOCKIN/MOVE),
 * которые создаёт AutoDocumentGenerator. Если бы middleware обновлял остатки ещё
 * и здесь — возникал бы двойной учёт в 1С.
 *
 * Это поле обновляет в 1С только:
 * - Номенклатура.НаименованиеДляПечати
 * - Номенклатура.Артикул
 * - Номенклатура.Цена (в регистре цен)
 * - Пользовательские реквизиты: состав, ширина, плотность, бренд
 * - Фото
 */
data class UpdateProductRequest(
    val uid: String,
    val articul: String,
    val priceRub: Double,
    val namePrint: String,
    val fullName: String,
    val newPhoto: String?,
    val width: String,
    val composition: String,
    val brand: String,
    val density: String
    // stockRows и qty удалены — остатки только через документы
)

/**
 * Запрос на проводку документа в 1С УНФ.
 *
 * [type] — серверный код типа документа (см. [ru.whstock.app.domain.model.DocumentType.serverType]).
 * [data] — типизированный payload (см. [DocumentPayload]). Middleware опирается на
 *   [type] как на discriminator, а затем парсит [data] по правилам своего типа:
 *     RECEIVE_STOCKIN / STOCKIN → ОприходованиеТоваров
 *     MOVE                     → ПеремещениеТоваров
 *     WRITEOFF                 → СписаниеТоваров
 *     PRICE                    → УстановкаЦенНоменклатуры
 */
data class PostDocumentRequest(
    val type: String,
    val data: DocumentPayload
)

data class PrintStockRowPayload(
    val warehouse: String,
    val cell: String,
    val meters: Double,
    val qty: Double
)

data class PrintLabelRequest(
    val labelType: String,
    val printerName: String,
    val articul: String,
    val brand: String,
    val composition: String,
    val width: String,
    val density: String,
    val priceRub: Double,
    val ean13: String,
    val charName: String,
    val stockRows: List<PrintStockRowPayload>
)

data class PrintA4Request(
    val articuls: List<String>,
    val printerName: String
)

data class PrintHangerRequest(
    val articul: String,
    val uid: String,
    val printerName: String
)

data class OneCReference(
    val name: String = "",
    val guid: String = "",
    val code: String = ""
)

data class OneCReferencesResponse(
    val organizations: List<OneCReference> = emptyList(),
    @SerializedName(value = "unitsOfMeasure", alternate = ["uoms"])
    val unitsOfMeasure: List<OneCReference> = emptyList(),
    val priceTypes: List<OneCReference> = emptyList(),
    val writeoffReasons: List<OneCReference> = emptyList(),
    val brands: List<OneCReference> = emptyList(),
    val rubPerAccountingUnit: JsonElement? = null,
    val accountingCurrency: String = ""
) {
    fun rubPerAccountingUnitValue(): Double {
        val value = rubPerAccountingUnit ?: return 0.0
        return runCatching {
            when {
                value.isJsonPrimitive && value.asJsonPrimitive.isNumber -> value.asDouble
                value.isJsonPrimitive && value.asJsonPrimitive.isString ->
                    value.asString.replace(',', '.').trim().toDoubleOrNull() ?: 0.0
                else -> 0.0
            }
        }.getOrDefault(0.0)
    }
}
