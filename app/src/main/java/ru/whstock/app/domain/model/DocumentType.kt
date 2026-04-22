package ru.whstock.app.domain.model

enum class DocumentType(val serverType: String, val title: String) {
    /**
     * Приёмка ткани (с отрезами, фото, свойствами).
     * → 1С УНФ: "Оприходование запасов" (ОприходованиеТоваров).
     * НЕ "Поступление от поставщика" — поставщик не нужен.
     * Middleware отличает этот тип от STOCKIN по serverType = "RECEIVE_STOCKIN".
     */
    RECEIVE("RECEIVE_STOCKIN", "Приёмка"),
    MOVE("MOVE", "Перемещение"),
    WRITEOFF("WRITEOFF", "Списание"),
    /** Простое оприходование: одна строка, один склад, без отрезов → тоже ОприходованиеТоваров */
    STOCKIN("STOCKIN", "Оприходование"),
    PRICE("PRICE", "Цены");

    companion object {
        fun fromName(raw: String?): DocumentType = entries.firstOrNull {
            it.name.equals(raw, ignoreCase = true) || it.serverType.equals(raw, ignoreCase = true)
        } ?: RECEIVE
    }
}
