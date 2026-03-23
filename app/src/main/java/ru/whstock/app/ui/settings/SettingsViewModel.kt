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

    fun save(settings: AppSettings) {
        viewModelScope.launch {
            container.settingsRepository.save(settings)
            _message.value = "Настройки сохранены"
        }
    }

    fun testConnection() {
        viewModelScope.launch {
            val result = container.referenceRepository.testConnection()
            _message.value = result.fold(
                onSuccess = { "Связь с сервером: $it" },
                onFailure = { it.message ?: "Ошибка" }
            )
        }
    }

    fun syncWarehouses() {
        viewModelScope.launch {
            val result = container.referenceRepository.syncWarehouses()
            _message.value = result.fold(
                onSuccess = { "Складов загружено: ${it.size}" },
                onFailure = { it.message ?: "Ошибка загрузки складов" }
            )
        }
    }

    fun syncCells() {
        viewModelScope.launch {
            val result = container.referenceRepository.syncCells()
            _message.value = result.fold(
                onSuccess = { "Ячеек загружено: ${it.size}" },
                onFailure = { it.message ?: "Ошибка загрузки ячеек" }
            )
        }
    }

    fun loadPrinters() {
        viewModelScope.launch {
            val result = container.referenceRepository.loadPrinters()
            result.onSuccess { _printers.value = it }
            _message.value = result.fold(
                onSuccess = { "Принтеров найдено: ${it.size}" },
                onFailure = { it.message ?: "Ошибка загрузки принтеров" }
            )
        }
    }

    fun refreshStats(showMessage: Boolean = true) {
        viewModelScope.launch {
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

    fun triggerServerSync() {
        viewModelScope.launch {
            val result = container.referenceRepository.triggerServerSync()
            _message.value = result.fold(
                onSuccess = { "Серверная синхронизация: $it" },
                onFailure = { it.message ?: "Ошибка запуска синхронизации" }
            )
            if (result.isSuccess) {
                refreshStats(showMessage = false)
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
