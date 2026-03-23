package ru.whstock.app.domain.model

import ru.whstock.app.core.common.WarehouseNames
import ru.whstock.app.core.common.ZplDefaults

data class AppSettings(
    val serverUrl: String = "",
    val serverUser: String = "",
    val serverPassword: String = "",
    val apiKey: String = "",
    val managerPasswordHash: String = "",
    val managerPasswordRaw: String = "1234",
    val sessionHours: Float = 8f,
    val prefix: String = "R26",
    val nextNumber: Int = 1,
    val printNameDefault: String = "",
    val warehouses: List<String> = DEFAULT_WAREHOUSES,
    val knownCells: List<String> = emptyList(),
    val allowNewCells: Boolean = false,
    val showWidth: Boolean = true,
    val showDensity: Boolean = true,
    val showBrand: Boolean = true,
    val showComposition: Boolean = true,
    val showFullName: Boolean = false,
    val kioskDemoMode: Boolean = false,
    val developerOfflineMode: Boolean = false,
    val printMethod: PrinterMethod = PrinterMethod.SERVER,
    val printerClient: String = "",
    val printerWarehouse: String = "",
    val printerHanger: String = "",
    val printerA4: String = "",
    val printNodeKey: String = "",
    val printNodePrinterId: String = "",
    val zplClientTemplate: String = ZplDefaults.client,
    val zplWarehouseTemplate: String = ZplDefaults.warehouse,
    val sessionExpiresAt: Long = 0L
) {
    companion object {
        val DEFAULT_WAREHOUSES = WarehouseNames.defaults
    }
}
