package ru.whstock.app.data.repo

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.core.common.PasswordHasher
import ru.whstock.app.core.common.WarehouseNames
import ru.whstock.app.core.common.ZplDefaults
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.PrinterMethod

private val Context.settingsDataStore by preferencesDataStore(name = "whstock_settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val serverUrl = stringPreferencesKey("server_url")
        val serverUser = stringPreferencesKey("server_user")
        val serverPassword = stringPreferencesKey("server_password")
        val apiKey = stringPreferencesKey("api_key")
        val managerPasswordHash = stringPreferencesKey("manager_hash")
        val managerPasswordRaw = stringPreferencesKey("manager_raw")
        val sessionHours = floatPreferencesKey("session_hours")
        val prefix = stringPreferencesKey("prefix")
        val nextNumber = intPreferencesKey("next_number")
        val printNameDefault = stringPreferencesKey("print_name_default")
        val warehousesJson = stringPreferencesKey("warehouses_json")
        val knownCellsJson = stringPreferencesKey("known_cells_json")
        val allowNewCells = booleanPreferencesKey("allow_new_cells")
        val showWidth = booleanPreferencesKey("show_width")
        val showDensity = booleanPreferencesKey("show_density")
        val showBrand = booleanPreferencesKey("show_brand")
        val showComposition = booleanPreferencesKey("show_composition")
        val showFullName = booleanPreferencesKey("show_full_name")
        val kioskDemo = booleanPreferencesKey("kiosk_demo")
        val devOffline = booleanPreferencesKey("dev_offline")
        val printMethod = stringPreferencesKey("print_method")
        val printerClient = stringPreferencesKey("printer_client")
        val printerWarehouse = stringPreferencesKey("printer_warehouse")
        val printerHanger = stringPreferencesKey("printer_hanger")
        val printerA4 = stringPreferencesKey("printer_a4")
        val printNodeKey = stringPreferencesKey("printnode_key")
        val printNodePrinterId = stringPreferencesKey("printnode_printer")
        val zplClient = stringPreferencesKey("zpl_client")
        val zplWarehouse = stringPreferencesKey("zpl_warehouse")
        val sessionExpiresAt = longPreferencesKey("session_expires_at")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map(::toSettings)

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun save(settings: AppSettings) {
        val warehouses = WarehouseNames.normalizeList(settings.warehouses)
        val knownCells = settings.knownCells.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().sorted()
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.serverUrl] = settings.serverUrl
            prefs[Keys.serverUser] = settings.serverUser
            prefs[Keys.serverPassword] = settings.serverPassword
            prefs[Keys.apiKey] = settings.apiKey
            prefs[Keys.managerPasswordHash] = settings.managerPasswordHash
            prefs[Keys.managerPasswordRaw] = settings.managerPasswordRaw
            prefs[Keys.sessionHours] = settings.sessionHours
            prefs[Keys.prefix] = settings.prefix
            prefs[Keys.nextNumber] = settings.nextNumber
            prefs[Keys.printNameDefault] = settings.printNameDefault
            prefs[Keys.warehousesJson] = JsonCodec.toJson(warehouses)
            prefs[Keys.knownCellsJson] = JsonCodec.toJson(knownCells)
            prefs[Keys.allowNewCells] = settings.allowNewCells
            prefs[Keys.showWidth] = settings.showWidth
            prefs[Keys.showDensity] = settings.showDensity
            prefs[Keys.showBrand] = settings.showBrand
            prefs[Keys.showComposition] = settings.showComposition
            prefs[Keys.showFullName] = settings.showFullName
            prefs[Keys.kioskDemo] = settings.kioskDemoMode
            prefs[Keys.devOffline] = settings.developerOfflineMode
            prefs[Keys.printMethod] = settings.printMethod.name
            prefs[Keys.printerClient] = settings.printerClient
            prefs[Keys.printerWarehouse] = settings.printerWarehouse
            prefs[Keys.printerHanger] = settings.printerHanger
            prefs[Keys.printerA4] = settings.printerA4
            prefs[Keys.printNodeKey] = settings.printNodeKey
            prefs[Keys.printNodePrinterId] = settings.printNodePrinterId
            prefs[Keys.zplClient] = settings.zplClientTemplate.ifBlank { ZplDefaults.client }
            prefs[Keys.zplWarehouse] = settings.zplWarehouseTemplate.ifBlank { ZplDefaults.warehouse }
            prefs[Keys.sessionExpiresAt] = settings.sessionExpiresAt
        }
    }

    suspend fun update(block: (AppSettings) -> AppSettings) {
        save(block(getSettings()))
    }

    suspend fun verifyManagerPassword(password: String): Boolean {
        val settings = getSettings()
        return when {
            settings.managerPasswordHash.isNotBlank() ->
                settings.managerPasswordHash.equals(PasswordHasher.sha256Hex(password), ignoreCase = true)

            else -> settings.managerPasswordRaw == password
        }
    }

    suspend fun updateManagerPassword(password: String) {
        update {
            it.copy(
                managerPasswordHash = PasswordHasher.sha256Hex(password),
                managerPasswordRaw = password
            )
        }
    }

    suspend fun login() {
        val settings = getSettings()
        val expiresAt = System.currentTimeMillis() + (settings.sessionHours * 3600_000L).toLong()
        update { it.copy(sessionExpiresAt = expiresAt) }
    }

    suspend fun logout() {
        update { it.copy(sessionExpiresAt = 0L) }
    }

    suspend fun isLoggedIn(): Boolean = getSettings().sessionExpiresAt > System.currentTimeMillis()

    private fun toSettings(prefs: Preferences): AppSettings = AppSettings(
        serverUrl = prefs[Keys.serverUrl].orEmpty(),
        serverUser = prefs[Keys.serverUser].orEmpty(),
        serverPassword = prefs[Keys.serverPassword].orEmpty(),
        apiKey = prefs[Keys.apiKey].orEmpty(),
        managerPasswordHash = prefs[Keys.managerPasswordHash].orEmpty(),
        managerPasswordRaw = prefs[Keys.managerPasswordRaw] ?: "1234",
        sessionHours = prefs[Keys.sessionHours] ?: 8f,
        prefix = prefs[Keys.prefix] ?: "R26",
        nextNumber = prefs[Keys.nextNumber] ?: 1,
        printNameDefault = prefs[Keys.printNameDefault].orEmpty(),
        warehouses = WarehouseNames.normalizeList(JsonCodec.fromJson<List<String>>(prefs[Keys.warehousesJson]).orEmpty()),
        knownCells = JsonCodec.fromJson<List<String>>(prefs[Keys.knownCellsJson]).orEmpty()
            .map { it.trim().uppercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted(),
        allowNewCells = prefs[Keys.allowNewCells] ?: false,
        showWidth = prefs[Keys.showWidth] ?: true,
        showDensity = prefs[Keys.showDensity] ?: true,
        showBrand = prefs[Keys.showBrand] ?: true,
        showComposition = prefs[Keys.showComposition] ?: true,
        showFullName = prefs[Keys.showFullName] ?: false,
        kioskDemoMode = prefs[Keys.kioskDemo] ?: false,
        developerOfflineMode = prefs[Keys.devOffline] ?: false,
        printMethod = runCatching { PrinterMethod.valueOf(prefs[Keys.printMethod] ?: PrinterMethod.SERVER.name) }
            .getOrDefault(PrinterMethod.SERVER),
        printerClient = prefs[Keys.printerClient].orEmpty(),
        printerWarehouse = prefs[Keys.printerWarehouse].orEmpty(),
        printerHanger = prefs[Keys.printerHanger].orEmpty(),
        printerA4 = prefs[Keys.printerA4].orEmpty(),
        printNodeKey = prefs[Keys.printNodeKey].orEmpty(),
        printNodePrinterId = prefs[Keys.printNodePrinterId].orEmpty(),
        zplClientTemplate = prefs[Keys.zplClient].takeUnless { it.isNullOrBlank() } ?: ZplDefaults.client,
        zplWarehouseTemplate = prefs[Keys.zplWarehouse].takeUnless { it.isNullOrBlank() } ?: ZplDefaults.warehouse,
        sessionExpiresAt = prefs[Keys.sessionExpiresAt] ?: 0L
    )
}
