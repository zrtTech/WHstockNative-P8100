package ru.whstock.app.data.api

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
    val ok: Boolean = false,
    val message: String = "",
    val error: String = ""
)

data class TriggerSyncResponse(
    val ok: Boolean = false,
    val sent: Int = 0,
    val errors: Int = 0,
    val logs: List<String> = emptyList()
)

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
    val density: String,
    val qty: Double,
    val stockRows: List<PrintStockRowPayload>
)

data class PostDocumentRequest(
    val type: String,
    val data: Map<String, Any?>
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
