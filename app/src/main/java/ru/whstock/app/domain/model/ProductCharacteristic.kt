package ru.whstock.app.domain.model

data class ProductCharacteristic(
    val uid: String = "",
    val name: String = "",
    val priceRub: Double = 0.0,
    val stockRows: List<StockRow> = emptyList()
)
