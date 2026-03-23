package ru.whstock.app.domain.model

data class ReceiveCut(
    val warehouse: String = "",
    val meters: Double = 0.0,
    val cell: String = ""
)
