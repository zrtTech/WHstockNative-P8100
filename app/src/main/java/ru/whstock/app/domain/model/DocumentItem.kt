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
    val meters: String = "",
    val newPrice: String = "",
    val oldPrice: String = ""
)
