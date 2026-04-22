package ru.whstock.app.domain.model

data class DocumentItem(
    val id: String,
    val art: String,
    val uid: String? = null,
    val charUid: String? = null,
    val charName: String? = null,
    val timestamp: Long,
    val namePrint: String = "",
    val fullName: String = "",
    val width: String = "",
    val density: String = "",
    val brand: String = "",
    val composition: String = "",
    val images: List<String> = emptyList(),
    val cuts: List<ReceiveCut> = emptyList(),
    val fromWarehouse: String = "",
    val fromCell: String = "",
    val toWarehouse: String = "",
    val toCell: String = "",
    val warehouse: String = "",
    val cell: String = "",
    val meters: Double = 0.0,
    val newPrice: String = "",
    val oldPrice: String = "",
    /** 1С document/line currency code for price payload (e.g. UE), fixed when line is saved. */
    val priceDocCurrency: String = "",
    /** RUB per 1 accounting unit at line save time (string for stable JSON). */
    val priceFxRate: String = "",
    /** New price in RUB snapshot. */
    val priceRubSnapshot: String = "",
    /** New price in accounting units for middleware/1С. */
    val priceUeSnapshot: String = "",
    val priceOldRubSnapshot: String = "",
    val priceOldUeSnapshot: String = ""
)
