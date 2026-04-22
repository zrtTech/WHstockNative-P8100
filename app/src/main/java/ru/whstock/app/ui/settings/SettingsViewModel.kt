package ru.whstock.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.data.api.StatsResponse
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.ServerPrinter

enum class SettingsBusyAction {
    SAVE,
    TEST_CONNECTION,
    SYNC_WAREHOUSES_AND_CELLS,
    LOAD_PRINTERS,
    SERVER_SYNC,
    LOAD_STATS,
    SYNC_1C_REFS
}

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    val settings = container.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val logs = container.logRepository.observeLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _stats = MutableStateFlow<StatsResponse?>(null)
    val stats: StateFlow<StatsResponse?> = _stats.asStateFlow()

    private val _printers = MutableStateFlow<List<ServerPrinter>>(emptyList())
    val printers: StateFlow<List<ServerPrinter>> = _printers.asStateFlow()
    private val _busyAction = MutableStateFlow<SettingsBusyAction?>(null)
    val busyAction: StateFlow<SettingsBusyAction?> = _busyAction.asStateFlow()

    private suspend fun runBusy(
        action: SettingsBusyAction,
        block: suspend () -> Unit
    ) {
        if (_busyAction.value != null) return
        _busyAction.value = action
        try {
            block()
        } finally {
            _busyAction.value = null
        }
    }

    fun save(settings: AppSettings) {
        viewModelScope.launch {
            runBusy(SettingsBusyAction.SAVE) {
                container.settingsRepository.save(settings)
                _message.value = "Настройки сохранены"
            }
        }
    }

    fun testConnection() {
        viewModelScope.launch {
            runBusy(SettingsBusyAction.TEST_CONNECTION) {
                val result = container.referenceRepository.testConnection()
                _message.value = result.fold(
                    onSuccess = { "Связь с сервером: $it" },
                    onFailure = { it.message ?: "Ошибка" }
                )
            }
        }
    }

    /**
     * Загружает все справочники 1С: организации, ЕИ, виды цен, статьи списания.
     * Вызывается кнопкой «Загрузить из 1С» в настройках.
     * Автоматически применяет первую организацию и ЕИ "м" если они не заданы.
     */
    fun syncOneCReferences() {
        viewModelScope.launch {
            runBusy(SettingsBusyAction.SYNC_1C_REFS) {
                val result = container.referenceRepository.syncOneCReferences()
                result.onSuccess { refs ->
                    container.referenceRepository.applyReferencesToSettings(refs)
                    val parts = mutableListOf<String>()
                    if (refs.organizations.isNotEmpty()) parts += "организаций: ${refs.organizations.size}"
                    if (refs.unitsOfMeasure.isNotEmpty()) parts += "ЕИ: ${refs.unitsOfMeasure.size}"
                    if (refs.priceTypes.isNotEmpty()) parts += "видов цен: ${refs.priceTypes.size}"
                    if (refs.writeoffReasons.isNotEmpty()) parts += "статей списания: ${refs.writeoffReasons.size}"
                    _message.value = if (parts.isEmpty())
                        "Справочники не найдены (проверьте версию middleware)"
                    else
                        "Загружено из 1С: ${parts.joinToString(", ")}"
                }
                result.onFailure { _message.value = it.message ?: "Ошибка загрузки справочников" }
            }
        }
    }

    fun syncWarehousesAndCells() {
        viewModelScope.launch {
            runBusy(SettingsBusyAction.SYNC_WAREHOUSES_AND_CELLS) {
                val warehousesResult = container.referenceRepository.syncWarehouses()
                val cellsResult = container.referenceRepository.syncCells()
                val warehousesCount = warehousesResult.getOrNull()?.size
                val cellsCount = cellsResult.getOrNull()?.size
                val errorMessages = listOfNotNull(
                    warehousesResult.exceptionOrNull()?.message,
                    cellsResult.exceptionOrNull()?.message
                )
                _message.value = when {
                    errorMessages.isEmpty() -> "Синхронизировано: складов $warehousesCount, ячеек $cellsCount"
                    warehousesResult.isSuccess || cellsResult.isSuccess -> {
                        val w = warehousesCount?.toString() ?: "ошибка"
                        val c = cellsCount?.toString() ?: "ошибка"
                        "Частичная синхронизация: складов $w, ячеек $c"
                    }
                    else -> errorMessages.firstOrNull() ?: "Ошибка синхронизации складов и ячеек"
                }
            }
        }
    }

    fun loadPrinters() {
        viewModelScope.launch {
            runBusy(SettingsBusyAction.LOAD_PRINTERS) {
                val result = container.referenceRepository.loadPrinters()
                result.onSuccess { _printers.value = it }
                _message.value = result.fold(
                    onSuccess = { "Принтеров найдено: ${it.size}" },
                    onFailure = { it.message ?: "Ошибка загрузки принтеров" }
                )
            }
        }
    }

    fun refreshStats(showMessage: Boolean = true) {
        viewModelScope.launch {
            runBusy(SettingsBusyAction.LOAD_STATS) {
                val result = container.referenceRepository.loadStats()
                result.onSuccess { _stats.value = it }
                if (showMessage || result.isFailure) {
                    _message.value = result.fold(
                        onSuccess = { "Статистика обновлена" },
                        onFailure = { it.message ?: "Ошибка загрузки статистики" }
                    )
                }
            }
        }
    }

    fun triggerServerSync() {
        viewModelScope.launch {
            runBusy(SettingsBusyAction.SERVER_SYNC) {
                val result = container.referenceRepository.triggerServerSync()
                _message.value = result.fold(
                    onSuccess = { "Серверная синхронизация: $it" },
                    onFailure = { it.message ?: "Ошибка запуска синхронизации" }
                )
                if (result.isSuccess) {
                    container.referenceRepository.loadStats().onSuccess { _stats.value = it }
                }
            }
        }
    }

    fun changeManagerPassword(password: String) {
        viewModelScope.launch {
            container.settingsRepository.updateManagerPassword(password)
            _message.value = "Пароль менеджера обновлён"
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            container.logRepository.clear()
            _message.value = "Логи очищены"
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SettingsViewModel(container) as T
                }
            }
    }
}
