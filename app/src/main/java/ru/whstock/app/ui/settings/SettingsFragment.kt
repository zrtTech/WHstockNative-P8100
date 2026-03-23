package ru.whstock.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.launch
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.core.common.WarehouseNames
import ru.whstock.app.core.common.ZplDefaults
import ru.whstock.app.data.db.AppLogEntity
import ru.whstock.app.data.model.AppBackup
import ru.whstock.app.databinding.FragmentSettingsBinding
import ru.whstock.app.databinding.ItemSettingsWarehouseBinding
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.PrinterMethod
import ru.whstock.app.domain.model.ServerPrinter
import ru.whstock.app.ui.appContainer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsFragment : Fragment() {
    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private val viewModel by viewModels<SettingsViewModel> { SettingsViewModel.factory(appContainer) }
    private val dateFormat = SimpleDateFormat("dd.MM.yyyy", Locale.forLanguageTag("ru-RU"))
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.forLanguageTag("ru-RU"))
    private val printerMethodOptions = listOf(
        PrinterMethod.SERVER to "Сервер печати",
        PrinterMethod.PRINTNODE to "PrintNode API",
        PrinterMethod.RAWBT to "RawBT / локальная печать"
    )

    private var editableWarehouses: MutableList<String> = mutableListOf()
    private var loadedPrinters: List<ServerPrinter> = emptyList()
    private var currentLogs: List<AppLogEntity> = emptyList()
    private var selectedLogDate: String? = null
    private var pendingLogExport: Pair<String, String>? = null
    private var pendingBackupExport: Pair<String, String>? = null

    private val saveLogsToFile = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val export = pendingLogExport ?: return@registerForActivityResult
        pendingLogExport = null
        if (uri == null) return@registerForActivityResult
        runCatching {
            requireContext().contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { writer ->
                writer.write(export.second)
            } ?: error("Не удалось открыть файл")
        }.onSuccess {
            Toast.makeText(requireContext(), "Логи сохранены", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(requireContext(), it.message ?: "Не удалось сохранить файл", Toast.LENGTH_LONG).show()
        }
    }

    private val saveBackupToFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val export = pendingBackupExport ?: return@registerForActivityResult
        pendingBackupExport = null
        if (uri == null) return@registerForActivityResult
        writeTextToUri(
            uri = uri,
            text = export.second,
            successMessage = "Резервная копия сохранена",
            failureMessage = "Не удалось сохранить резервную копию"
        )
    }

    private val importBackupFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        importBackup(uri)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        setupStaticDropdowns()
        binding.saveButton.setOnClickListener { saveSettings() }
        binding.testConnectionButton.setOnClickListener { viewModel.testConnection() }
        binding.syncWarehousesButton.setOnClickListener { viewModel.syncWarehouses() }
        binding.syncCellsButton.setOnClickListener { viewModel.syncCells() }
        binding.loadPrintersButton.setOnClickListener { viewModel.loadPrinters() }
        binding.serverSyncButton.setOnClickListener { viewModel.triggerServerSync() }
        binding.loadStatsButton.setOnClickListener { viewModel.refreshStats() }
        binding.changePasswordButton.setOnClickListener { changePassword() }
        binding.clearLogsButton.setOnClickListener { viewModel.clearLogs() }
        binding.addWarehouseButton.setOnClickListener { addWarehouse() }
        binding.copyLogsButton.setOnClickListener { copyLogs() }
        binding.shareLogsButton.setOnClickListener { shareLogs() }
        binding.saveLogsButton.setOnClickListener { exportLogsToFile() }
        binding.exportDataButton.setOnClickListener { exportBackup() }
        binding.importDataButton.setOnClickListener { importBackupFile.launch(arrayOf("application/json", "text/plain")) }
        binding.resetZplClientButton.setOnClickListener { binding.zplClientInput.setText(ZplDefaults.client) }
        binding.resetZplWarehouseButton.setOnClickListener { binding.zplWarehouseInput.setText(ZplDefaults.warehouse) }

        // ── TabLayout: клик по вкладке прокручивает к нужной секции ──
        setupSettingsTabs()

        binding.printMethodInput.setOnItemClickListener { _, _, _, _ ->
            applyPrintMethodUi(readSelectedPrintMethod())
            renderInfoPanel(viewModel.settings.value)
        }
        binding.printMethodInput.setOnClickListener {
            binding.printMethodInput.showDropDown()
        }
        binding.logDateFilter.setOnItemClickListener { _, _, _, _ ->
            selectedLogDate = binding.logDateFilter.text?.toString()?.trim().orEmpty().ifBlank { null }
            renderLogs()
        }
        binding.logDateFilter.setOnClickListener {
            if (binding.logDateFilter.adapter?.count ?: 0 > 0) {
                binding.logDateFilter.showDropDown()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.collect { bindSettings(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.logs.collect { logs ->
                currentLogs = logs
                renderLogs()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.printers.collect { printers ->
                loadedPrinters = printers
                configurePrinterDropdowns(viewModel.settings.value)
                renderInfoPanel(viewModel.settings.value)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.stats.collect { stats ->
                binding.statsView.text = if (stats == null) {
                    "Статистика ещё не загружена"
                } else {
                    buildString {
                        appendLine("Документов всего: ${stats.total}")
                        appendLine("В очереди: ${stats.pending}")
                        appendLine("Проведено: ${stats.synced}")
                        appendLine("Ошибок: ${stats.errors}")
                        append("Товаров в кеше: ${stats.products}")
                    }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.message.collect { message ->
                message?.let {
                    Toast.makeText(requireContext(), it, Toast.LENGTH_LONG).show()
                    viewModel.consumeMessage()
                }
            }
        }

        viewModel.refreshStats(showMessage = false)
    }

    private fun bindSettings(settings: AppSettings) = with(binding) {
        serverUrlInput.setTextIfChanged(settings.serverUrl)
        apiKeyInput.setTextIfChanged(settings.apiKey)
        userInput.setTextIfChanged(settings.serverUser)
        passwordInput.setTextIfChanged(settings.serverPassword)
        prefixInput.setTextIfChanged(settings.prefix)
        nextNumberInput.setTextIfChanged(settings.nextNumber.toString())
        printNameDefaultInput.setTextIfChanged(settings.printNameDefault)
        knownCellsInput.setTextIfChanged(settings.knownCells.joinToString("\n"))
        sessionHoursInput.setTextIfChanged(settings.sessionHours.toString())
        printnodeKeyInput.setTextIfChanged(settings.printNodeKey)
        printnodePrinterInput.setTextIfChanged(settings.printNodePrinterId)
        zplClientInput.setTextIfChanged(settings.zplClientTemplate.ifBlank { ZplDefaults.client })
        zplWarehouseInput.setTextIfChanged(settings.zplWarehouseTemplate.ifBlank { ZplDefaults.warehouse })
        allowNewCellsCheck.isChecked = settings.allowNewCells
        kioskDemoCheck.isChecked = settings.kioskDemoMode
        offlineCheck.isChecked = settings.developerOfflineMode
        showWidthCheck.isChecked = settings.showWidth
        showDensityCheck.isChecked = settings.showDensity
        showBrandCheck.isChecked = settings.showBrand
        showCompositionCheck.isChecked = settings.showComposition
        showFullNameCheck.isChecked = settings.showFullName

        editableWarehouses = settings.warehouses.toMutableList()
        renderWarehouseList()

        val methodLabel = printerMethodOptions.firstOrNull { it.first == settings.printMethod }?.second
            ?: printerMethodOptions.first().second
        printMethodInput.setText(methodLabel, false)
        applyPrintMethodUi(settings.printMethod)
        configurePrinterDropdowns(settings)
        renderInfoPanel(settings)
    }

    private fun saveSettings() {
        val current = viewModel.settings.value
        val updated = current.copy(
            serverUrl = binding.serverUrlInput.text.toString().trim(),
            apiKey = binding.apiKeyInput.text.toString().trim(),
            serverUser = binding.userInput.text.toString().trim(),
            serverPassword = binding.passwordInput.text.toString().trim(),
            prefix = binding.prefixInput.text.toString().trim(),
            nextNumber = binding.nextNumberInput.text.toString().toIntOrNull() ?: 1,
            printNameDefault = binding.printNameDefaultInput.text.toString().trim(),
            warehouses = WarehouseNames.normalizeList(editableWarehouses),
            knownCells = binding.knownCellsInput.text.toString().lines().map { it.trim().uppercase() }.filter { it.isNotBlank() },
            sessionHours = binding.sessionHoursInput.text.toString().replace(',', '.').toFloatOrNull() ?: 8f,
            printerClient = binding.printerClientInput.text.toString().trim(),
            printerWarehouse = binding.printerWarehouseInput.text.toString().trim(),
            printerHanger = binding.printerHangerInput.text.toString().trim(),
            printerA4 = binding.printerA4Input.text.toString().trim(),
            printNodeKey = binding.printnodeKeyInput.text.toString().trim(),
            printNodePrinterId = binding.printnodePrinterInput.text.toString().trim(),
            zplClientTemplate = binding.zplClientInput.text.toString().trim().ifBlank { ZplDefaults.client },
            zplWarehouseTemplate = binding.zplWarehouseInput.text.toString().trim().ifBlank { ZplDefaults.warehouse },
            allowNewCells = binding.allowNewCellsCheck.isChecked,
            kioskDemoMode = binding.kioskDemoCheck.isChecked,
            developerOfflineMode = binding.offlineCheck.isChecked,
            showWidth = binding.showWidthCheck.isChecked,
            showDensity = binding.showDensityCheck.isChecked,
            showBrand = binding.showBrandCheck.isChecked,
            showComposition = binding.showCompositionCheck.isChecked,
            showFullName = binding.showFullNameCheck.isChecked,
            printMethod = readSelectedPrintMethod()
        )
        viewModel.save(updated)
    }

    private fun setupStaticDropdowns() {
        val methodLabels = printerMethodOptions.map { it.second }
        binding.printMethodInput.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, methodLabels))
        binding.printMethodInput.keyListener = null
        binding.printMethodInput.inputType = 0
        binding.printMethodInput.isCursorVisible = false

        binding.logDateFilter.keyListener = null
        binding.logDateFilter.inputType = 0
        binding.logDateFilter.isCursorVisible = false
    }

    private fun configurePrinterDropdowns(settings: AppSettings) {
        val names = loadedPrinters.map { it.name }.distinct()
        configurePrinterField(binding.printerClientInput, names, settings.printerClient)
        configurePrinterField(binding.printerWarehouseInput, names, settings.printerWarehouse)
        configurePrinterField(binding.printerHangerInput, names, settings.printerHanger)
        configurePrinterField(binding.printerA4Input, names, settings.printerA4)
    }

    private fun configurePrinterField(field: AutoCompleteTextView, options: List<String>, value: String) {
        field.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, options))
        field.threshold = 0
        field.setText(value, false)
        field.setOnClickListener {
            if (options.isNotEmpty()) {
                field.showDropDown()
            }
        }
    }

    private fun applyPrintMethodUi(method: PrinterMethod) = with(binding) {
        printnodeGroup.isVisible = method == PrinterMethod.PRINTNODE
        serverPrintersGroup.isVisible = method == PrinterMethod.SERVER
        rawbtHint.isVisible = method == PrinterMethod.RAWBT
    }

    /**
     * Настраивает TabLayout: клик по вкладке прокручивает ScrollView к соответствующей секции.
     * Секции: 0→1С, 1→Склады, 2→Печать, 3→Данные
     * (аналог 5 вкладок настроек в web-версии: 1С, Склады, Печать, Формы, Данные)
     */
    private fun setupSettingsTabs() {
        val tabs = binding.settingsTabs
        val scroll = binding.settingsScroll
        val anchors = listOf(
            binding.section1c,
            binding.sectionWarehouses,
            binding.sectionPrint,
            binding.sectionData
        )
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val anchor = anchors.getOrNull(tab.position) ?: return
                // Ждём отрисовки, затем плавно прокручиваем
                scroll.post {
                    val offsetY = anchor.top - 8
                    scroll.smoothScrollTo(0, offsetY.coerceAtLeast(0))
                }
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = onTabSelected(tab)
        })
    }

    private fun readSelectedPrintMethod(): PrinterMethod {
        val value = binding.printMethodInput.text?.toString()?.trim().orEmpty()
        return printerMethodOptions.firstOrNull { (_, label) ->
            label.equals(value, ignoreCase = true)
        }?.first ?: runCatching { PrinterMethod.valueOf(value.uppercase()) }.getOrDefault(PrinterMethod.SERVER)
    }

    private fun renderWarehouseList() {
        binding.warehousesList.removeAllViews()
        binding.warehousesCounter.text = "Складов: ${editableWarehouses.size}"
        editableWarehouses.forEachIndexed { index, warehouse ->
            val rowBinding = ItemSettingsWarehouseBinding.inflate(layoutInflater, binding.warehousesList, false)
            rowBinding.warehouseName.text = warehouse
            rowBinding.moveUpButton.isEnabled = index > 0
            rowBinding.moveDownButton.isEnabled = index < editableWarehouses.lastIndex
            rowBinding.moveUpButton.setOnClickListener { moveWarehouse(index, -1) }
            rowBinding.moveDownButton.setOnClickListener { moveWarehouse(index, 1) }
            rowBinding.removeWarehouseButton.setOnClickListener { confirmWarehouseDelete(warehouse) }
            binding.warehousesList.addView(rowBinding.root)
        }
    }

    private fun moveWarehouse(index: Int, direction: Int) {
        val targetIndex = index + direction
        if (targetIndex !in editableWarehouses.indices) return
        val current = editableWarehouses[index]
        editableWarehouses[index] = editableWarehouses[targetIndex]
        editableWarehouses[targetIndex] = current
        renderWarehouseList()
    }

    private fun addWarehouse() {
        val normalized = WarehouseNames.normalizeName(binding.newWarehouseInput.text?.toString().orEmpty())
        when {
            normalized.isBlank() -> {
                Toast.makeText(requireContext(), "Введите название склада", Toast.LENGTH_SHORT).show()
            }
            editableWarehouses.any { it.equals(normalized, ignoreCase = true) } -> {
                Toast.makeText(requireContext(), "Такой склад уже есть в списке", Toast.LENGTH_SHORT).show()
            }
            else -> {
                editableWarehouses.add(normalized)
                binding.newWarehouseInput.setText("")
                renderWarehouseList()
            }
        }
    }

    private fun confirmWarehouseDelete(warehouse: String) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Удалить склад?")
            .setMessage("Склад \"$warehouse\" будет удалён из настроек, если он не используется в документах.")
            .setPositiveButton("Удалить") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    if (appContainer.documentRepository.isWarehouseUsed(warehouse)) {
                        Toast.makeText(
                            requireContext(),
                            "Склад используется в документах и не может быть удалён",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        editableWarehouses.removeAll { it.equals(warehouse, ignoreCase = true) }
                        renderWarehouseList()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun renderInfoPanel(settings: AppSettings) {
        val serverMode = when {
            settings.developerOfflineMode -> "Оффлайн демо"
            settings.serverUrl.isBlank() -> "Сервер не указан"
            else -> settings.serverUrl
        }
        val methodLabel = printerMethodOptions.firstOrNull { it.first == readSelectedPrintMethod() }?.second
            ?: "Сервер печати"
        val printerInfo = if (loadedPrinters.isEmpty()) "принтеры не загружены" else "принтеров: ${loadedPrinters.size}"
        binding.settingsInfoPanel.text = "Сервер: $serverMode\nСклады: ${editableWarehouses.size} • Ячейки: ${settings.knownCells.size}\nПечать: $methodLabel • $printerInfo"
    }

    private fun renderLogs() {
        val dates = currentLogs.map { formatDate(it.timestamp) }.distinct()
        val today = formatDate(System.currentTimeMillis())
        if (selectedLogDate !in dates) {
            selectedLogDate = when {
                dates.contains(today) -> today
                dates.isNotEmpty() -> dates.first()
                else -> null
            }
        }
        binding.logDateFilter.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, dates))
        binding.logDateFilter.setText(selectedLogDate.orEmpty(), false)

        val filtered = currentLogs.filter { log ->
            selectedLogDate == null || formatDate(log.timestamp) == selectedLogDate
        }
        binding.logsView.text = if (filtered.isEmpty()) {
            if (currentLogs.isEmpty()) "Нет ошибок" else "Нет записей за эту дату"
        } else {
            filtered.joinToString("\n---\n") { log ->
                "[${formatTime(log.timestamp)}] ${log.text}"
            }
        }
    }

    private fun copyLogs() {
        val text = currentLogText() ?: return
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("logs", text))
        Toast.makeText(requireContext(), "Логи скопированы", Toast.LENGTH_SHORT).show()
    }

    private fun shareLogs() {
        val text = currentLogText() ?: return
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Журнал ошибок WHstock")
                    putExtra(Intent.EXTRA_TEXT, text)
                },
                "Отправить логи"
            )
        )
    }

    private fun exportLogsToFile() {
        val text = currentLogText() ?: return
        val date = selectedLogDate?.replace('.', '-') ?: "all"
        val fileName = "logs_$date.txt"
        pendingLogExport = fileName to text
        saveLogsToFile.launch(fileName)
    }

    private fun exportBackup() {
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val database = appContainer.database
                val backup = AppBackup(
                    settings = appContainer.settingsRepository.getSettings(),
                    documents = database.documentDao().getAllDocuments(),
                    items = database.documentDao().getAllItems(),
                    outbox = database.outboxDao().getAll(),
                    products = database.productDao().getAll(),
                    logs = database.logDao().getAll()
                )
                JsonCodec.toJson(backup)
            }.onSuccess { json ->
                val fileName = "whstock_backup_${dateFormat.format(Date())}.json"
                pendingBackupExport = fileName to json
                saveBackupToFile.launch(fileName)
            }.onFailure {
                Toast.makeText(requireContext(), it.message ?: "Не удалось собрать резервную копию", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun importBackup(uri: Uri) {
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                requireContext().contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: error("Не удалось открыть файл")
            }.onSuccess { raw ->
                val backup = JsonCodec.fromJson<AppBackup>(raw)
                    ?: run {
                        Toast.makeText(requireContext(), "Файл резервной копии пуст или повреждён", Toast.LENGTH_LONG).show()
                        return@onSuccess
                    }
                confirmBackupImport(backup)
            }.onFailure {
                Toast.makeText(requireContext(), it.message ?: "Не удалось прочитать файл", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmBackupImport(backup: AppBackup) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Импортировать данные?")
            .setMessage(
                buildString {
                    appendLine("Будут заменены настройки, документы, очередь синхронизации, кэш товаров и журнал ошибок.")
                    appendLine()
                    appendLine("Документов: ${backup.documents.size}")
                    appendLine("Строк: ${backup.items.size}")
                    appendLine("Кэш товаров: ${backup.products.size}")
                    append("Логов: ${backup.logs.size}")
                }
            )
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Импортировать") { _, _ ->
                applyBackup(backup)
            }
            .show()
    }

    private fun applyBackup(backup: AppBackup) {
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val database = appContainer.database
                database.withTransaction {
                    database.documentDao().clearAllItems()
                    database.documentDao().clearAllDocuments()
                    database.outboxDao().clear()
                    database.productDao().clear()
                    database.logDao().clear()

                    if (backup.documents.isNotEmpty()) {
                        database.documentDao().upsertDocuments(backup.documents)
                    }
                    if (backup.items.isNotEmpty()) {
                        database.documentDao().upsertItems(backup.items)
                    }
                    if (backup.outbox.isNotEmpty()) {
                        database.outboxDao().upsertAll(backup.outbox)
                    }
                    if (backup.products.isNotEmpty()) {
                        database.productDao().upsertAll(backup.products)
                    }
                    if (backup.logs.isNotEmpty()) {
                        database.logDao().insertAll(backup.logs)
                    }
                }
                appContainer.settingsRepository.save(backup.settings.copy(sessionExpiresAt = 0L))
            }.onSuccess {
                viewModel.refreshStats(showMessage = false)
                Toast.makeText(requireContext(), "Резервная копия импортирована", Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(requireContext(), it.message ?: "Не удалось импортировать резервную копию", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun currentLogText(): String? {
        val text = binding.logsView.text?.toString().orEmpty().trim()
        return if (text.isBlank() || text == "Нет ошибок" || text == "Нет записей за эту дату") {
            Toast.makeText(requireContext(), "Нет записей для этого действия", Toast.LENGTH_SHORT).show()
            null
        } else {
            text
        }
    }

    private fun formatDate(timestamp: Long): String = dateFormat.format(Date(timestamp))

    private fun formatTime(timestamp: Long): String = timeFormat.format(Date(timestamp))

    private fun changePassword() {
        val input = android.widget.EditText(requireContext()).apply {
            hint = "Новый пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Сменить пароль менеджера")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotBlank()) {
                    viewModel.changeManagerPassword(value)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun writeTextToUri(uri: Uri, text: String, successMessage: String, failureMessage: String) {
        runCatching {
            requireContext().contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { writer ->
                writer.write(text)
            } ?: error("Не удалось открыть файл")
        }.onSuccess {
            Toast.makeText(requireContext(), successMessage, Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(requireContext(), it.message ?: failureMessage, Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

private fun android.widget.EditText.setTextIfChanged(value: String) {
    if (text?.toString() != value) {
        setText(value)
    }
}
