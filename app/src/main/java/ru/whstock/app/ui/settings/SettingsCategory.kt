package ru.whstock.app.ui.settings

import androidx.annotation.DrawableRes
import androidx.fragment.app.Fragment
import ru.whstock.app.R

/**
 * Категории настроек для мастер-панели (two-pane). Каждая категория = отдельный фокусный
 * дочерний фрагмент в деталь-панели. Реорганизация прежних 4 смешанных вкладок в 6 фокусных.
 */
enum class SettingsCategory(
    val title: String,
    val subtitle: String,
    @DrawableRes val icon: Int
) {
    CONNECTION(
        title = "Подключение и 1С",
        subtitle = "Сервер, доступ, реквизиты 1С",
        icon = R.drawable.ic_lock
    ),
    WAREHOUSES(
        title = "Склады и документы",
        subtitle = "Список складов, нумерация",
        icon = R.drawable.ic_warehouse_box
    ),
    DISPLAY(
        title = "Отображение карточки",
        subtitle = "Какие поля видны менеджеру",
        icon = R.drawable.ic_document_outline
    ),
    PRINTING(
        title = "Печать",
        subtitle = "Принтеры и шаблоны этикеток",
        icon = R.drawable.ic_print
    ),
    SCANNER(
        title = "Сканер",
        subtitle = "Звук, тайминги, serial",
        icon = R.drawable.ic_scan_ring
    ),
    DATA(
        title = "Данные и режимы",
        subtitle = "Режимы, бэкап, диагностика",
        icon = R.drawable.ic_settings
    );

    fun createFragment(): Fragment = when (this) {
        CONNECTION -> ConnectionSettingsFragment()
        WAREHOUSES -> WarehousesSettingsFragment()
        DISPLAY -> DisplaySettingsFragment()
        PRINTING -> PrintingSettingsFragment()
        SCANNER -> ScannerSettingsFragment()
        DATA -> DataSettingsFragment()
    }

    companion object {
        fun fromName(name: String?): SettingsCategory =
            entries.firstOrNull { it.name == name } ?: CONNECTION
    }
}
