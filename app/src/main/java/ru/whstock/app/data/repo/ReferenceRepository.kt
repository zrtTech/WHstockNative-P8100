package ru.whstock.app.data.repo

import ru.whstock.app.core.common.WarehouseNames
import ru.whstock.app.data.api.StatsResponse
import ru.whstock.app.domain.model.ServerPrinter

class ReferenceRepository(
    private val apiFactory: ApiFactory,
    private val settingsRepository: SettingsRepository,
    private val logRepository: LogRepository
) {
    suspend fun testConnection(): Result<String> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.developerOfflineMode || settings.kioskDemoMode) {
            return@runCatching "DEV-режим: связь с 1С не требуется"
        }
        val api = apiFactory.apiOrNull() ?: error("URL сервера не настроен")
        val response = api.health()
        require(response.isSuccessful) { "HTTP ${response.code()}" }
        response.body()?.status ?: "ok"
    }.onFailure { logRepository.log("health: ${it.message}") }

    suspend fun syncWarehouses(): Result<List<String>> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.developerOfflineMode || settings.kioskDemoMode) {
            return@runCatching settings.warehouses.ifEmpty { WarehouseNames.defaults }
        }
        val api = apiFactory.apiOrNull() ?: error("URL сервера не настроен")
        val response = api.warehouses()
        require(response.isSuccessful) { "HTTP ${response.code()}" }
        val warehouses = WarehouseNames.normalizeList(response.body().orEmpty())
        settingsRepository.update { it.copy(warehouses = warehouses) }
        warehouses
    }.onFailure { logRepository.log("warehouses: ${it.message}") }

    suspend fun syncCells(): Result<List<String>> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.developerOfflineMode || settings.kioskDemoMode) {
            return@runCatching settings.knownCells
        }
        val api = apiFactory.apiOrNull() ?: error("URL сервера не настроен")
        val response = api.cells()
        require(response.isSuccessful) { "HTTP ${response.code()}" }
        val cells = response.body().orEmpty().map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().sorted()
        settingsRepository.update { it.copy(knownCells = cells) }
        cells
    }.onFailure { logRepository.log("cells: ${it.message}") }

    suspend fun loadPrinters(): Result<List<ServerPrinter>> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.developerOfflineMode || settings.kioskDemoMode) {
            return@runCatching emptyList()
        }
        val api = apiFactory.apiOrNull() ?: error("URL сервера не настроен")
        val response = api.printers()
        require(response.isSuccessful) { "HTTP ${response.code()}" }
        response.body()?.printers.orEmpty().map {
            ServerPrinter(
                name = it.name,
                purpose = it.purpose,
                type = it.type,
                ip = it.ip,
                port = it.port
            )
        }
    }.onFailure { logRepository.log("printers: ${it.message}") }

    suspend fun loadStats(): Result<StatsResponse> = runCatching {
        val api = apiFactory.apiOrNull() ?: error("URL сервера не настроен")
        val response = api.stats()
        require(response.isSuccessful) { "HTTP ${response.code()}" }
        response.body() ?: error("Пустой ответ статистики")
    }.onFailure { logRepository.log("stats: ${it.message}") }

    suspend fun triggerServerSync(): Result<String> = runCatching {
        val api = apiFactory.apiOrNull() ?: error("URL сервера не настроен")
        val response = api.triggerSync()
        require(response.isSuccessful) { "HTTP ${response.code()}" }
        val body = response.body() ?: error("Пустой ответ синхронизации")
        "Отправлено: ${body.sent}, ошибок: ${body.errors}"
    }.onFailure { logRepository.log("trigger-sync: ${it.message}") }
}
