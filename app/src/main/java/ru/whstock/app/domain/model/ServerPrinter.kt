package ru.whstock.app.domain.model

data class ServerPrinter(
    val name: String,
    val purpose: String = "",
    val type: String = "",
    val ip: String = "",
    val port: Int = 9100
)
