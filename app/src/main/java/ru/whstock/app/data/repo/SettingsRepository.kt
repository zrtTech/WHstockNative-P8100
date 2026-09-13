package ru.whstock.app.data.repo

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.whstock.app.core.common.BrandRules
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.core.common.PasswordHasher
import ru.whstock.app.core.common.WarehouseNames
import ru.whstock.app.core.common.ZplDefaults
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.EmployeeIdentity
import ru.whstock.app.domain.model.EmployeeSession
import ru.whstock.app.domain.model.PrinterMethod

private val Context.settingsDataStore by preferencesDataStore(name = "whstock_settings")

class SettingsRepository(private val context: Context) {
    private val mutationMutex = Mutex()

    private object Keys {
        val serverUrl = stringPreferencesKey("server_url")
        val serverUser = stringPreferencesKey("server_user")
        val serverPassword = stringPreferencesKey("server_password")
        val apiKey = stringPreferencesKey("api_key")
        val managerPasswordHash = stringPreferencesKey("manager_hash")
        // manager_raw key kept for migration read-then-delete only; never written again
        val sessionHours = floatPreferencesKey("session_hours")
        val prefix = stringPreferencesKey("prefix")
        val nextNumber = intPreferencesKey("next_number")
        val printNameDefault = stringPreferencesKey("print_name_default")
        val warehousesJson = stringPreferencesKey("warehouses_json")
        val knownCellsJson = stringPreferencesKey("known_cells_json")
        val knownBrandsJson = stringPreferencesKey("known_brands_json")
        val allowNewCells = booleanPreferencesKey("allow_new_cells")
        val allowNewBrands = booleanPreferencesKey("allow_new_brands")
        val showWidth = booleanPreferencesKey("show_width")
        val showDensity = booleanPreferencesKey("show_density")
        val showBrand = booleanPreferencesKey("show_brand")
        val showComposition = booleanPreferencesKey("show_composition")
        val showFullName = booleanPreferencesKey("show_full_name")
        val useContextKeyboard = booleanPreferencesKey("use_context_keyboard")
        val kioskDemo = booleanPreferencesKey("kiosk_demo")
        val devOffline = booleanPreferencesKey("dev_offline")
        val accumulativeMode = booleanPreferencesKey("accumulative_mode")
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
        val enableScanSound = booleanPreferencesKey("enable_scan_sound")
        val scanBufferTimeoutMs = longPreferencesKey("scan_buffer_timeout_ms")
        val scanMinCodeLength = intPreferencesKey("scan_min_code_length")
        val scanTreatNumpadEnter = booleanPreferencesKey("scan_treat_numpad_enter")
        val scanTreatCrChar = booleanPreferencesKey("scan_treat_cr_char")
        val scanTreatEscapeSuffix = booleanPreferencesKey("scan_treat_escape_suffix")
        val scanPasteFromClipboardOnFocus = booleanPreferencesKey("scan_paste_clipboard_on_focus")
        val scanSerialEnabled = booleanPreferencesKey("scan_serial_enabled")
        val scanSerialBaudRate = intPreferencesKey("scan_serial_baud_rate")
        val employeesJson = stringPreferencesKey("employees_json")
        val employeeSessionHours = floatPreferencesKey("employee_session_hours")
        val employeeSessionId = stringPreferencesKey("employee_session_id")
        val employeeSessionName = stringPreferencesKey("employee_session_name")
        val employeeSessionExpiresAt = longPreferencesKey("employee_session_expires_at")
        // 1С УНФ интеграция
        val oneCOrganization = stringPreferencesKey("onec_organization")
        val oneCDefaultUom = stringPreferencesKey("onec_default_uom")
        val oneCCurrency = stringPreferencesKey("onec_currency")
        val oneCAccountingCurrency = stringPreferencesKey("onec_accounting_currency")
        val rubPerAccountingUnit = doublePreferencesKey("rub_per_accounting_unit")
        val rubPerAccountingUnitFromOneC = booleanPreferencesKey("rub_per_accounting_unit_from_onec")
        // onec_default_supplier удалён — Приёмка → Оприходование, поставщик не нужен
        val oneCDefaultWriteoffReason = stringPreferencesKey("onec_writeoff_reason")
        val oneCDefaultPriceType = stringPreferencesKey("onec_price_type")
        // onec_default_contract удалён вместе с поставщиком
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map(::toSettings)

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun save(settings: AppSettings) = mutationMutex.withLock {
        saveUnlocked(settings)
    }

    private suspend fun saveUnlocked(settings: AppSettings) {
        val warehouses = WarehouseNames.normalizeList(settings.warehouses)
        val knownCells = settings.knownCells.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().sorted()
        val knownBrands = BrandRules.normalizeList(settings.knownBrands)
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.serverUrl] = settings.serverUrl
            prefs[Keys.serverUser] = settings.serverUser
            prefs[Keys.serverPassword] = settings.serverPassword
            prefs[Keys.apiKey] = settings.apiKey
            prefs[Keys.managerPasswordHash] = settings.managerPasswordHash
            // Erase any legacy plaintext password on every save (migration path)
            prefs.remove(stringPreferencesKey("manager_raw"))
            prefs[Keys.sessionHours] = settings.sessionHours
            prefs[Keys.prefix] = settings.prefix
            prefs[Keys.nextNumber] = settings.nextNumber
            prefs[Keys.printNameDefault] = settings.printNameDefault
            prefs[Keys.warehousesJson] = JsonCodec.toJson(warehouses)
            prefs[Keys.knownCellsJson] = JsonCodec.toJson(knownCells)
            prefs[Keys.knownBrandsJson] = JsonCodec.toJson(knownBrands)
            prefs[Keys.allowNewCells] = false
            prefs[Keys.allowNewBrands] = settings.allowNewBrands
            prefs[Keys.showWidth] = settings.showWidth
            prefs[Keys.showDensity] = settings.showDensity
            prefs[Keys.showBrand] = settings.showBrand
            prefs[Keys.showComposition] = settings.showComposition
            prefs[Keys.showFullName] = settings.showFullName
            prefs[Keys.useContextKeyboard] = settings.useContextKeyboard
            prefs[Keys.kioskDemo] = settings.kioskDemoMode
            prefs[Keys.devOffline] = settings.developerOfflineMode
            prefs[Keys.accumulativeMode] = settings.accumulativeMode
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
            prefs[Keys.enableScanSound] = settings.enableScanSound
            prefs[Keys.scanBufferTimeoutMs] = settings.scanBufferTimeoutMs
            prefs[Keys.scanMinCodeLength] = settings.scanMinCodeLength
            prefs[Keys.scanTreatNumpadEnter] = settings.scanTreatNumpadEnter
            prefs[Keys.scanTreatCrChar] = settings.scanTreatCrChar
            prefs[Keys.scanTreatEscapeSuffix] = settings.scanTreatEscapeSuffix
            prefs[Keys.scanPasteFromClipboardOnFocus] = settings.scanPasteFromClipboardOnFocus
            prefs[Keys.scanSerialEnabled] = settings.scanSerialEnabled
            prefs[Keys.scanSerialBaudRate] = settings.scanSerialBaudRate
            prefs[Keys.employeesJson] = JsonCodec.toJson(settings.employees)
            prefs[Keys.employeeSessionHours] = settings.employeeSessionHours
            prefs[Keys.employeeSessionId] = settings.employeeSessionId
            prefs[Keys.employeeSessionName] = settings.employeeSessionName
            prefs[Keys.employeeSessionExpiresAt] = settings.employeeSessionExpiresAt
            // 1С УНФ
            prefs[Keys.oneCOrganization] = settings.oneCOrganization
            prefs[Keys.oneCDefaultUom] = settings.oneCDefaultUom
            prefs[Keys.oneCCurrency] = settings.oneCCurrency
            prefs[Keys.oneCAccountingCurrency] = settings.oneCAccountingCurrency
            prefs[Keys.rubPerAccountingUnit] = settings.rubPerAccountingUnit
            prefs[Keys.rubPerAccountingUnitFromOneC] = settings.rubPerAccountingUnitFromOneC
            prefs[Keys.oneCDefaultWriteoffReason] = settings.oneCDefaultWriteoffReason
            prefs[Keys.oneCDefaultPriceType] = settings.oneCDefaultPriceType
        }
    }

    suspend fun update(block: (AppSettings) -> AppSettings) = mutationMutex.withLock {
        saveUnlocked(block(getSettings()))
    }

    suspend fun verifyManagerPassword(password: String): Boolean {
        val settings = getSettings()
        val candidates = passwordCandidates(password)
        return when {
            // Есть хеш — сверяем только по нему
            settings.managerPasswordHash.isNotBlank() ->
                candidates.any {
                    settings.managerPasswordHash.equals(PasswordHasher.sha256Hex(it), ignoreCase = true)
                }

            else -> {
                // Хеша нет. Проверяем legacy-ключ manager_raw (старые устройства).
                val rawKey = stringPreferencesKey("manager_raw")
                val rawValue = context.settingsDataStore.data.first()[rawKey]

                val correctPassword = when {
                    !rawValue.isNullOrBlank() -> rawValue  // есть сырой пароль из старой версии
                    else -> "1234"                          // дефолт для новых установок
                }

                if (candidates.any { it == correctPassword }) {
                    // Успех — мигрируем на хеш, удаляем сырой пароль
                    updateManagerPassword(correctPassword)
                    true
                } else false
            }
        }
    }

    suspend fun updateManagerPassword(password: String) {
        update { it.copy(managerPasswordHash = PasswordHasher.sha256Hex(password)) }
        // Erase legacy plaintext key if it exists
        context.settingsDataStore.edit { prefs -> prefs.remove(stringPreferencesKey("manager_raw")) }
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

    suspend fun activeEmployeeSession(): EmployeeSession? {
        val settings = getSettings()
        if (settings.employeeSessionExpiresAt <= System.currentTimeMillis()) return null
        if (settings.employeeSessionId.isBlank() || settings.employeeSessionName.isBlank()) return null
        return EmployeeSession(
            employeeId = settings.employeeSessionId,
            employeeName = settings.employeeSessionName,
            expiresAt = settings.employeeSessionExpiresAt
        )
    }

    suspend fun isEmployeeLoggedIn(): Boolean = activeEmployeeSession() != null

    suspend fun verifyEmployeeByPinOrQr(inputRaw: String): EmployeeIdentity? {
        val input = inputRaw.trim()
        if (input.isBlank()) return null
        val settings = getSettings()
        val employees = settings.employees.filter { it.active }
        val normalized = input.uppercase()

        val byQr = when {
            normalized.startsWith("EMP_PIN:") -> {
                val token = input.substringAfter("EMP_PIN:", "").trim()
                employees.firstOrNull { it.qrToken.equals(token, ignoreCase = true) }
            }
            normalized.startsWith("EMP:") -> {
                val employeeId = input.split(":").getOrNull(1)?.trim().orEmpty()
                employees.firstOrNull { it.id.equals(employeeId, ignoreCase = true) }
            }
            normalized.startsWith("LOGIN:") ||
                normalized.startsWith("MANAGER:") ||
                normalized.startsWith("WHMGR:") -> {
                val token = input.substringAfter(':', "").trim()
                employees.firstOrNull {
                    it.qrToken.equals(token, ignoreCase = true) ||
                        it.id.equals(token, ignoreCase = true)
                }
            }
            else -> employees.firstOrNull { it.qrToken.isNotBlank() && it.qrToken.equals(input, ignoreCase = true) }
        }
        if (byQr != null) return byQr

        val pinCandidates = passwordCandidates(input)
        val byPin = employees.firstOrNull { employee ->
            pinCandidates.any { candidate ->
                employee.pinHash.equals(PasswordHasher.sha256Hex(candidate), ignoreCase = true)
            }
        }
        if (byPin != null) return byPin

        // Fallback: if employee directory is not configured yet, manager PIN opens as "Менеджер".
        val managerPinOk = pinCandidates.any { verifyManagerPassword(it) }
        return if (managerPinOk && settings.employees.isEmpty()) {
            EmployeeIdentity(
                id = "manager",
                name = "Менеджер",
                pinHash = PasswordHasher.sha256Hex(pinCandidates.first()),
                qrToken = "",
                active = true
            )
        } else null
    }

    private fun passwordCandidates(inputRaw: String): List<String> {
        val input = inputRaw.trim()
        val digitsOnly = input.filter { it.isDigit() }
        return listOf(input, digitsOnly)
            .filter { it.isNotBlank() }
            .distinct()
    }

    suspend fun loginEmployee(identity: EmployeeIdentity) {
        val settings = getSettings()
        val expiresAt = System.currentTimeMillis() + (settings.employeeSessionHours * 3600_000L).toLong()
        update {
            it.copy(
                employeeSessionId = identity.id,
                employeeSessionName = identity.name,
                employeeSessionExpiresAt = expiresAt
            )
        }
    }

    suspend fun logoutEmployee() {
        update {
            it.copy(
                employeeSessionId = "",
                employeeSessionName = "",
                employeeSessionExpiresAt = 0L
            )
        }
    }

    private fun toSettings(prefs: Preferences): AppSettings = AppSettings(
        serverUrl = prefs[Keys.serverUrl].orEmpty(),
        serverUser = prefs[Keys.serverUser].orEmpty(),
        serverPassword = prefs[Keys.serverPassword].orEmpty(),
        apiKey = prefs[Keys.apiKey].orEmpty(),
        managerPasswordHash = prefs[Keys.managerPasswordHash].orEmpty(),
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
        knownBrands = JsonCodec.fromJson<List<String>>(prefs[Keys.knownBrandsJson]).orEmpty()
            .let(BrandRules::normalizeList),
        allowNewCells = false,
        allowNewBrands = prefs[Keys.allowNewBrands] ?: false,
        showWidth = prefs[Keys.showWidth] ?: true,
        showDensity = prefs[Keys.showDensity] ?: true,
        showBrand = prefs[Keys.showBrand] ?: true,
        showComposition = prefs[Keys.showComposition] ?: true,
        showFullName = prefs[Keys.showFullName] ?: false,
        useContextKeyboard = prefs[Keys.useContextKeyboard] ?: true,
        kioskDemoMode = prefs[Keys.kioskDemo] ?: false,
        developerOfflineMode = prefs[Keys.devOffline] ?: false,
        accumulativeMode = prefs[Keys.accumulativeMode] ?: false,
        printMethod = prefs[Keys.printMethod]?.let { raw ->
            runCatching { PrinterMethod.valueOf(raw) }.getOrNull()
        } ?: PrinterMethod.SERVER,
        printerClient = prefs[Keys.printerClient].orEmpty(),
        printerWarehouse = prefs[Keys.printerWarehouse].orEmpty(),
        printerHanger = prefs[Keys.printerHanger].orEmpty(),
        printerA4 = prefs[Keys.printerA4].orEmpty(),
        printNodeKey = prefs[Keys.printNodeKey].orEmpty(),
        printNodePrinterId = prefs[Keys.printNodePrinterId].orEmpty(),
        zplClientTemplate = prefs[Keys.zplClient].takeUnless { it.isNullOrBlank() } ?: ZplDefaults.client,
        zplWarehouseTemplate = prefs[Keys.zplWarehouse].takeUnless { it.isNullOrBlank() } ?: ZplDefaults.warehouse,
        sessionExpiresAt = prefs[Keys.sessionExpiresAt] ?: 0L,
        enableScanSound = prefs[Keys.enableScanSound] ?: true,
        scanBufferTimeoutMs = prefs[Keys.scanBufferTimeoutMs] ?: 500L,
        scanMinCodeLength = prefs[Keys.scanMinCodeLength] ?: 3,
        scanTreatNumpadEnter = prefs[Keys.scanTreatNumpadEnter] ?: true,
        scanTreatCrChar = prefs[Keys.scanTreatCrChar] ?: true,
        scanTreatEscapeSuffix = prefs[Keys.scanTreatEscapeSuffix] ?: false,
        scanPasteFromClipboardOnFocus = prefs[Keys.scanPasteFromClipboardOnFocus] ?: false,
        scanSerialEnabled = prefs[Keys.scanSerialEnabled] ?: false,
        scanSerialBaudRate = prefs[Keys.scanSerialBaudRate] ?: 9600,
        employees = JsonCodec.fromJson<List<EmployeeIdentity>>(prefs[Keys.employeesJson]).orEmpty(),
        employeeSessionHours = prefs[Keys.employeeSessionHours] ?: 8f,
        employeeSessionId = prefs[Keys.employeeSessionId].orEmpty(),
        employeeSessionName = prefs[Keys.employeeSessionName].orEmpty(),
        employeeSessionExpiresAt = prefs[Keys.employeeSessionExpiresAt] ?: 0L,
        // 1С УНФ интеграция
        oneCOrganization = prefs[Keys.oneCOrganization].orEmpty(),
        oneCDefaultUom = prefs[Keys.oneCDefaultUom].takeUnless { it.isNullOrBlank() } ?: "м",
        oneCCurrency = prefs[Keys.oneCCurrency].takeUnless { it.isNullOrBlank() } ?: "RUB",
        oneCAccountingCurrency = prefs[Keys.oneCAccountingCurrency].takeUnless { it.isNullOrBlank() } ?: "UE",
        rubPerAccountingUnit = prefs[Keys.rubPerAccountingUnit] ?: 0.0,
        rubPerAccountingUnitFromOneC = prefs[Keys.rubPerAccountingUnitFromOneC] ?: false,
        oneCDefaultWriteoffReason = prefs[Keys.oneCDefaultWriteoffReason].orEmpty(),
        oneCDefaultPriceType = prefs[Keys.oneCDefaultPriceType].orEmpty()
    )
}
