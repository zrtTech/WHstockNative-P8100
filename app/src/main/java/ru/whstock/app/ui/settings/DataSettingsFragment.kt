package ru.whstock.app.ui.settings

import android.content.ClipData
import android.content.res.ColorStateList
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import ru.whstock.app.R
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.data.db.AppLogEntity
import ru.whstock.app.data.model.AppBackup
import ru.whstock.app.databinding.FragmentSettingsDataBinding
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.ui.appContainer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Категория «Данные и режимы»: режимы, синхронизация, бэкап, диагностика (логи). */
class DataSettingsFragment : BaseSettingsCategoryFragment() {
    private var _binding: FragmentSettingsDataBinding? = null
    private val binding get() = _binding!!

    private val dateFormat = SimpleDateFormat("dd.MM.yyyy", Locale.forLanguageTag("ru-RU"))
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.forLanguageTag("ru-RU"))
    private var currentLogs: List<AppLogEntity> = emptyList()
    private var selectedLogDate: String? = null
    private var pendingLogExport: Pair<String, String>? = null
    private var pendingBackupExport: Pair<String, String>? = null

    private val saveLogsToFile = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val export = pendingLogExport ?: return@registerForActivityResult
        pendingLogExport = null
        if (uri == null) return@registerForActivityResult
        writeTextToUri(uri, export.second, "Логи сохранены", "Не удалось сохранить файл")
    }

    private val saveBackupToFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val export = pendingBackupExport ?: return@registerForActivityResult
        pendingBackupExport = null
        if (uri == null) return@registerForActivityResult
        writeTextToUri(uri, export.second, "Резервная копия сохранена", "Не удалось сохранить резервную копию")
    }

    private val importBackupFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        importBackup(uri)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsDataBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        setupExpander(binding.advancedHeader, binding.advancedContent, binding.advancedChevron)
        setupSectionTabs()
        binding.logsView.movementMethod = ScrollingMovementMethod.getInstance()

        binding.saveButton.setSafeOnClickListener { save() }
        binding.serverSyncButton.setSafeOnClickListener { viewModel.triggerServerSync() }
        binding.loadStatsButton.setSafeOnClickListener { viewModel.refreshStats() }
        binding.exportDataButton.setSafeOnClickListener { exportBackup() }
        binding.importDataButton.setSafeOnClickListener { importBackupFile.launch(arrayOf("application/json", "text/plain")) }
        binding.copyLogsButton.setSafeOnClickListener { copyLogs() }
        binding.shareLogsButton.setSafeOnClickListener { shareLogs() }
        binding.saveLogsButton.setSafeOnClickListener { exportLogsToFile() }
        binding.clearLogsButton.setSafeOnClickListener { viewModel.clearLogs() }

        binding.logDateFilter.setOnItemClickListener { _, _, _, _ ->
            selectedLogDate = binding.logDateFilter.text?.toString()?.trim().orEmpty().ifBlank { null }
            renderLogs()
        }
        binding.logDocIdFilter.doAfterTextChanged { renderLogs() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.collect { bind(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.logs.collect { logs ->
                currentLogs = logs
                renderLogs()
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
            viewModel.busyAction.collect { renderBusy(it) }
        }
    }

    private fun setupSectionTabs() {
        val buttons = listOf(binding.dataModesTab, binding.dataSyncTab, binding.dataServiceTab)
        val panels = listOf(binding.dataModesPanel, binding.dataSyncPanel, binding.dataServicePanel)
        val selectedColor = ContextCompat.getColor(requireContext(), R.color.primary)
        val selectedText = ContextCompat.getColor(requireContext(), R.color.on_primary)
        val normalColor = ContextCompat.getColor(requireContext(), R.color.surface)
        val normalText = ContextCompat.getColor(requireContext(), R.color.primary)
        fun select(index: Int) {
            panels.forEachIndexed { panelIndex, panel -> panel.isVisible = panelIndex == index }
            buttons.forEachIndexed { buttonIndex, button ->
                val selected = buttonIndex == index
                button.backgroundTintList = ColorStateList.valueOf(if (selected) selectedColor else normalColor)
                button.setTextColor(if (selected) selectedText else normalText)
                button.isSelected = selected
            }
        }
        buttons.forEachIndexed { index, button -> button.setSafeOnClickListener { select(index) } }
        select(0)
    }

    private fun bind(settings: AppSettings) = with(binding) {
        kioskDemoCheck.isChecked = settings.kioskDemoMode
        offlineCheck.isChecked = settings.developerOfflineMode
        accumulativeModeCheck.isChecked = settings.accumulativeMode
    }

    private fun save() {
        val updated = viewModel.settings.value.copy(
            kioskDemoMode = binding.kioskDemoCheck.isChecked,
            developerOfflineMode = binding.offlineCheck.isChecked,
            accumulativeMode = binding.accumulativeModeCheck.isChecked
        )
        viewModel.save(updated)
    }

    private fun renderBusy(action: SettingsBusyAction?) = with(binding) {
        setBusy(saveButton, "Сохранить", action == SettingsBusyAction.SAVE, "Сохранение...")
        setBusy(serverSyncButton, "Серверная синхронизация", action == SettingsBusyAction.SERVER_SYNC, "Запуск...")
        setBusy(loadStatsButton, "Обновить статистику", action == SettingsBusyAction.LOAD_STATS, "Обновление...")
    }

    private fun setBusy(button: MaterialButton, normal: String, busy: Boolean, busyText: String) {
        button.isEnabled = !busy
        button.text = if (busy) busyText else normal
    }

    // ── Логи ──────────────────────────────────────────────────────────────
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

        val docFilter = binding.logDocIdFilter.text?.toString()?.trim().orEmpty()
        val filtered = currentLogs.filter { log ->
            (selectedLogDate == null || formatDate(log.timestamp) == selectedLogDate) &&
                (docFilter.isBlank() || log.text.contains(docFilter, ignoreCase = true))
        }
        binding.logsView.text = if (filtered.isEmpty()) {
            if (currentLogs.isEmpty()) "Нет ошибок" else "Нет записей за выбранные фильтры"
        } else {
            filtered.joinToString("\n---\n") { log ->
                "[${formatTime(log.timestamp)}] ${formatLogLineForDisplay(log.text)}"
            }
        }
    }

    private fun formatLogLineForDisplay(text: String): String = when {
        text.startsWith("FLOW ") -> "[FLOW] ${text.removePrefix("FLOW ").trim()}"
        text.startsWith("WARN ") -> "[WARN] ${text.removePrefix("WARN ").trim()}"
        text.startsWith("ERROR ") -> "[ERROR] ${text.removePrefix("ERROR ").trim()}"
        else -> text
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

    private fun currentLogText(): String? {
        val text = binding.logsView.text?.toString().orEmpty().trim()
        return if (text.isBlank() || text == "Нет ошибок" || text == "Нет записей за выбранные фильтры") {
            Toast.makeText(requireContext(), "Нет записей для этого действия", Toast.LENGTH_SHORT).show()
            null
        } else {
            text
        }
    }

    // ── Бэкап ─────────────────────────────────────────────────────────────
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
                val backup = JsonCodec.fromJson<AppBackup>(raw) ?: run {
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
        if (isBackupSuspicious(backup)) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.backup_integrity_warning_title))
                .setMessage(getString(R.string.backup_integrity_warning_message, backup.documents.size, backup.items.size))
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Продолжить") { _, _ -> showBackupImportConfirmation(backup) }
                .show()
            return
        }
        showBackupImportConfirmation(backup)
    }

    private fun showBackupImportConfirmation(backup: AppBackup) {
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
            .setPositiveButton("Импортировать") { _, _ -> applyBackup(backup) }
            .show()
    }

    private fun isBackupSuspicious(backup: AppBackup): Boolean {
        if (backup.documents.isEmpty()) return false
        val ratio = backup.items.size.toDouble() / backup.documents.size.toDouble()
        return backup.items.isEmpty() || ratio < 0.25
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

                    if (backup.documents.isNotEmpty()) database.documentDao().upsertDocuments(backup.documents)
                    if (backup.items.isNotEmpty()) database.documentDao().upsertItems(backup.items)
                    if (backup.outbox.isNotEmpty()) database.outboxDao().upsertAll(backup.outbox)
                    if (backup.products.isNotEmpty()) database.productDao().upsertAll(backup.products)
                    if (backup.logs.isNotEmpty()) database.logDao().insertAll(backup.logs)
                }
                appContainer.settingsRepository.save(backup.settings.copy(sessionExpiresAt = 0L))
            }.onSuccess {
                viewModel.refreshStats(showMessage = false)
                Toast.makeText(
                    requireContext(),
                    getString(R.string.backup_import_result, backup.documents.size, backup.items.size),
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure {
                Toast.makeText(requireContext(), it.message ?: "Не удалось импортировать резервную копию", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun writeTextToUri(uri: Uri, text: String, successMessage: String, failureMessage: String) {
        runCatching {
            requireContext().contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(text) }
                ?: error("Не удалось открыть файл")
        }.onSuccess {
            Toast.makeText(requireContext(), successMessage, Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(requireContext(), it.message ?: failureMessage, Toast.LENGTH_LONG).show()
        }
    }

    private fun formatDate(timestamp: Long): String = dateFormat.format(Date(timestamp))
    private fun formatTime(timestamp: Long): String = timeFormat.format(Date(timestamp))

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
