package ru.whstock.app.domain.model

data class Product(
    val uid: String = "",
    val articul: String = "",
    val name: String = "",
    val namePrint: String = "",
    val fullName: String = "",
    val priceRub: Double = 0.0,
    val priceUe: Double = 0.0,
    val width: String = "",
    val composition: String = "",
    val brand: String = "",
    val density: String = "",
    val qty: Double = 0.0,
    val ean13: String = "",
    val images: List<String> = emptyList(),
    val stockRows: List<StockRow> = emptyList(),
    val characteristics: List<ProductCharacteristic> = emptyList(),
    val selectedCharacteristicUid: String? = null,
    val selectedCharacteristicName: String? = null,
    val pendingPhotoBase64: String? = null
)
