package ru.whstock.app.domain.model

import ru.whstock.app.core.common.WarehouseNames
import ru.whstock.app.core.common.ZplDefaults

data class AppSettings(
    val serverUrl: String = "",
    val serverUser: String = "",
    val serverPassword: String = "",
    val apiKey: String = "",
    val managerPasswordHash: String = "",
    // managerPasswordRaw removed — only SHA-256 hash is stored (security fix)
    val sessionHours: Float = 8f,

    // ── 1С УНФ интеграция ──────────────────────────────────────────────────
    // Все поля обязательны для корректной проводки документов в 1С.
    // Организация — обязательна во всех документах 1С УНФ
    val oneCOrganization: String = "",
    // Единица измерения по умолчанию (для ткани: "м", "метр", или GUID из 1С)
    val oneCDefaultUom: String = "м",
    // Валюта (по умолчанию RUB; для ценовых документов)
    val oneCCurrency: String = "RUB",
    /** Код валюты учёта в 1С для установки цен (например UE / усл.ед.). */
    val oneCAccountingCurrency: String = "UE",
    /** Сколько рублей за 1 единицу учёта (У.Е.); цена в У.Е. = цена_руб / курс. Должно быть > 0 для документов цен. */
    val rubPerAccountingUnit: Double = 0.0,
    /** true если курс был загружен из справочников 1С; false — ручной fallback в настройках. */
    val rubPerAccountingUnitFromOneC: Boolean = false,
    // Поставщик не нужен — Приёмка создаёт Оприходование запасов, не Поступление
    // val oneCDefaultSupplier: String = "",  // удалено
    // Статья списания по умолчанию для документов Списания
    val oneCDefaultWriteoffReason: String = "",
    // Вид цены по умолчанию для документов Установки цен
    val oneCDefaultPriceType: String = "",
    // Договор не нужен — Приёмка без поставщика
    // val oneCDefaultContract: String = "",  // удалено
    // ──────────────────────────────────────────────────────────────────────
    val prefix: String = "R26",
    val nextNumber: Int = 1,
    val printNameDefault: String = "",
    val warehouses: List<String> = DEFAULT_WAREHOUSES,
    val knownCells: List<String> = emptyList(),
    val knownBrands: List<String> = emptyList(),
    val allowNewCells: Boolean = false,
    val allowNewBrands: Boolean = false,
    val showWidth: Boolean = true,
    val showDensity: Boolean = true,
    val showBrand: Boolean = true,
    val showComposition: Boolean = true,
    val showFullName: Boolean = false,
    /** Контекстная клавиатура приложения вместо системной экранной клавиатуры. */
    val useContextKeyboard: Boolean = true,
    val kioskDemoMode: Boolean = false,
    val developerOfflineMode: Boolean = false,
    /** Накопительный режим менеджера: правки копятся в очередь и отправляются одной пачкой. */
    val accumulativeMode: Boolean = false,
    val printMethod: PrinterMethod = PrinterMethod.SERVER,
    val printerClient: String = "",
    val printerWarehouse: String = "",
    val printerHanger: String = "",
    val printerA4: String = "",
    val printNodeKey: String = "",
    val printNodePrinterId: String = "",
    val zplClientTemplate: String = ZplDefaults.client,
    val zplWarehouseTemplate: String = ZplDefaults.warehouse,
    val sessionExpiresAt: Long = 0L,
    val enableScanSound: Boolean = true,
    /** HID-сканер: пауза между символами одного скана (мс). */
    val scanBufferTimeoutMs: Long = 500L,
    /** Минимальная длина штрихкода/кода после обрезки пробелов. */
    val scanMinCodeLength: Int = 3,
    /** Суффикс NumPad Enter завершает скан. */
    val scanTreatNumpadEnter: Boolean = true,
    /** Символ CR (\\r) завершает скан без добавления в буфер. */
    val scanTreatCrChar: Boolean = true,
    /** Клавиша Escape завершает скан (если в буфере уже есть символы). */
    val scanTreatEscapeSuffix: Boolean = false,
    /** При возврате фокуса на киоск читать текст из буфера обмена как код (Android 10+ ограничения). */
    val scanPasteFromClipboardOnFocus: Boolean = false,
    /** USB CDC / serial сканер (опционально). */
    val scanSerialEnabled: Boolean = false,
    val scanSerialBaudRate: Int = 9600,
    // Сотрудники для идентификации автора документов (локально, офлайн)
    val employees: List<EmployeeIdentity> = emptyList(),
    val employeeSessionHours: Float = 8f,
    val employeeSessionId: String = "",
    val employeeSessionName: String = "",
    val employeeSessionExpiresAt: Long = 0L
) {
    companion object {
        val DEFAULT_WAREHOUSES = WarehouseNames.defaults
    }
}
