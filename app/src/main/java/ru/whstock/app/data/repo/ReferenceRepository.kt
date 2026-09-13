package ru.whstock.app.data.repo

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser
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

    suspend fun syncCells(warehouse: String? = null): Result<List<String>> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.developerOfflineMode || settings.kioskDemoMode) {
            return@runCatching settings.knownCells
        }
        val api = apiFactory.apiOrNull() ?: error("URL сервера не настроен")
        val response = api.cells(warehouse?.takeIf { it.isNotBlank() })
        require(response.isSuccessful) { "HTTP ${response.code()}" }
        val cells = response.body()?.useAndParseCells() ?: emptyList()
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

    /**
     * Загружает справочники 1С УНФ с сервера и сохраняет их в настройки.
     *
     * Что загружается автоматически:
     * - Организации  → пользователь выбирает из списка, не вводит вручную
     * - Единицы измерения → выбирается нужная (обычно "м" для ткани)
     * - Виды цен → для документа "Установка цен"
     * - Статьи списания → для документа "Списание"
     *
     * Если сервер не поддерживает /references (старый middleware) —
     * возвращает успех с пустыми списками, не крашит приложение.
     */
    suspend fun syncOneCReferences(): Result<ru.whstock.app.data.api.OneCReferencesResponse> = runCatching {
        val settings = settingsRepository.getSettings()
        if (settings.developerOfflineMode || settings.kioskDemoMode) {
            return@runCatching ru.whstock.app.data.api.OneCReferencesResponse()
        }
        val api = apiFactory.apiOrNull() ?: error("URL сервера не настроен")
        val response = api.references()
        // 404 = старый middleware без этого эндпоинта — не ошибка
        if (response.code() == 404) return@runCatching ru.whstock.app.data.api.OneCReferencesResponse()
        require(response.isSuccessful) { "HTTP ${response.code()}" }
        response.body() ?: ru.whstock.app.data.api.OneCReferencesResponse()
    }.onFailure { logRepository.log("references: ${it.message}") }

    /**
     * Автоматически применяет загруженные справочники в настройки.
     * Устанавливает первую организацию и ЕИ "м" (или "метр") если они ещё не заданы.
     */
    suspend fun applyReferencesToSettings(refs: ru.whstock.app.data.api.OneCReferencesResponse) {
        if (refs.organizations.isEmpty() &&
            refs.unitsOfMeasure.isEmpty() &&
            refs.brands.isEmpty() &&
            refs.accountingCurrency.isBlank() &&
            refs.rubPerAccountingUnitValue() <= 0.0
        ) return
        settingsRepository.update { current ->
            OneCReferenceSettingsApplier.apply(current, refs)
    }
}

private fun okhttp3.ResponseBody.useAndParseCells(): List<String> {
    use { body ->
        val raw = body.string().trim()
        if (raw.isBlank()) return emptyList()
        val json = JsonParser.parseString(raw)
        return when {
            json.isJsonArray -> json.asJsonArray.mapNotNull { it.cellLabel() }.normalizeCells()
            json.isJsonObject && json.asJsonObject.has("cells") -> json.asJsonObject["cells"]
                ?.takeIf { it.isJsonArray }
                ?.asJsonArray
                ?.mapNotNull { it.cellLabel() }
                .orEmpty()
                .normalizeCells()
            else -> emptyList()
        }
    }
}

private fun JsonElement.cellLabel(): String? = when {
    isJsonPrimitive -> asString
    isJsonObject -> {
        val obj = asJsonObject
        sequenceOf("name", "cell", "ref", "title")
            .mapNotNull { key -> obj.get(key)?.takeIf { !it.isJsonNull }?.takeIf { it.isJsonPrimitive }?.asString }
            .firstOrNull()
    }
    else -> null
}

private fun List<String>.normalizeCells(): List<String> =
    map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().sorted()

    suspend fun triggerServerSync(): Result<String> = runCatching {
        val api = apiFactory.apiOrNull() ?: error("URL сервера не настроен")
        val response = api.triggerSync()
        require(response.isSuccessful) { "HTTP ${response.code()}" }
        val body = response.body() ?: error("Пустой ответ синхронизации")
        "Отправлено: ${body.sent}, ошибок: ${body.errors}"
    }.onFailure { logRepository.log("trigger-sync: ${it.message}") }
}
