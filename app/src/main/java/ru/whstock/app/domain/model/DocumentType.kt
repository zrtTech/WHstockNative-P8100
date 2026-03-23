package ru.whstock.app.domain.model

enum class DocumentType(val serverType: String, val title: String) {
    RECEIVE("RECEIVE", "Приёмка"),
    MOVE("MOVE", "Перемещение"),
    WRITEOFF("WRITEOFF", "Списание"),
    STOCKIN("STOCKIN", "Оприходование"),
    PRICE("PRICE", "Цены");

    companion object {
        fun fromName(raw: String?): DocumentType = entries.firstOrNull {
            it.name.equals(raw, ignoreCase = true) || it.serverType.equals(raw, ignoreCase = true)
        } ?: RECEIVE
    }
}
