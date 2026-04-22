package ru.whstock.app.core.common

object ZplDefaults {
    val client = """
        ^XA
        ^CI28
        ^FO30,20^A0N,28,28^FD{{BRAND}}^FS
        ^FO30,60^A0N,46,46^FD{{ARTICUL}}^FS
        ^FO30,110^A0N,24,24^FD{{COMPOSITION}}^FS
        ^FO30,140^A0N,24,24^FD{{WIDTH}} / {{DENSITY}}^FS
        ^FO30,180^A0N,34,34^FD{{PRICE}} RUB^FS
        ^FO30,220^A0N,20,20^FDцена указана на {{DATE}}^FS
        ^FO30,248^BY2
        ^BEN,70,Y,N
        ^FD{{EAN13}}^FS
        ^XZ
    """.trimIndent()

    val warehouse = """
        ^XA
        ^CI28
        ^FO30,30^A0N,46,46^FD{{ARTICUL}}^FS
        ^FO30,90^A0N,24,24^FD{{STOCK_LINES}}^FS
        ^FO30,180^BY2
        ^BEN,70,Y,N
        ^FD{{EAN13}}^FS
        ^XZ
    """.trimIndent()

    /** Доступные переменные для ZPL-шаблонов */
    val availableVariables = listOf(
        "ARTICUL" to "Артикул товара",
        "BRAND" to "Бренд",
        "COMPOSITION" to "Состав",
        "WIDTH" to "Ширина",
        "DENSITY" to "Плотность",
        "PRICE" to "Цена (руб.)",
        "NAME" to "Наименование",
        "EAN13" to "Штрихкод EAN-13",
        "CHAR_NAME" to "Характеристика",
        "DATE" to "Дата печати",
        "STOCK_LINES" to "Остатки (склад/ячейка/метры)"
    )

    /** Подставляет переменные вида {{KEY}} в шаблон */
    fun render(template: String, vars: Map<String, String>): String {
        var result = template
        for ((key, value) in vars) {
            result = result.replace("{{$key}}", value)
        }
        return result
    }
}
