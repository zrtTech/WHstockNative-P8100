package ru.whstock.app.ui.settings

import android.os.Bundle
import android.content.res.ColorStateList
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.databinding.FragmentSettingsConnectionBinding
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.ui.keyboard.bindContextKeyboard

/** Категория «Подключение и 1С»: сервер, доступ, реквизиты 1С УНФ. */
class ConnectionSettingsFragment : BaseSettingsCategoryFragment() {
    private var _binding: FragmentSettingsConnectionBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsConnectionBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        setupExpander(binding.advancedHeader, binding.advancedContent, binding.advancedChevron)
        setupSectionTabs()

        binding.saveButton.setSafeOnClickListener { save() }
        binding.testConnectionButton.setSafeOnClickListener { viewModel.testConnection() }
        binding.syncOnecReferencesButton.setSafeOnClickListener { viewModel.syncOneCReferences() }
        binding.changePasswordButton.setSafeOnClickListener { changePassword() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.collect { bind(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.busyAction.collect { renderBusy(it) }
        }
    }

    private fun setupSectionTabs() {
        val buttons = listOf(binding.connectionServerTab, binding.connectionOnecTab, binding.connectionAccessTab)
        val panels = listOf(binding.connectionServerPanel, binding.connectionOnecPanel, binding.connectionAccessPanel)
        val selectedColor = ContextCompat.getColor(requireContext(), ru.whstock.app.R.color.primary)
        val selectedText = ContextCompat.getColor(requireContext(), ru.whstock.app.R.color.on_primary)
        val normalColor = ContextCompat.getColor(requireContext(), ru.whstock.app.R.color.surface)
        val normalText = ContextCompat.getColor(requireContext(), ru.whstock.app.R.color.primary)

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
        serverUrlInput.setTextIfChanged(settings.serverUrl)
        userInput.setTextIfChanged(settings.serverUser)
        passwordInput.setTextIfChanged(settings.serverPassword)
        sessionHoursInput.setTextIfChanged(settings.sessionHours.toString())
        onecOrganizationInput.setTextIfChanged(settings.oneCOrganization)
        onecUomInput.setTextIfChanged(settings.oneCDefaultUom.ifBlank { "м" })
        rubPerAccountingUnitInput.setTextIfChanged(
            if (settings.rubPerAccountingUnit > 0.0) settings.rubPerAccountingUnit.toString() else ""
        )
        rubPerUnitWarning.isVisible = settings.rubPerAccountingUnit <= 0.0
        onecWriteoffReasonInput.setTextIfChanged(settings.oneCDefaultWriteoffReason)
        onecPriceTypeInput.setTextIfChanged(settings.oneCDefaultPriceType)
        apiKeyInput.setTextIfChanged(settings.apiKey)
        onecCurrencyInput.setTextIfChanged(settings.oneCCurrency.ifBlank { "RUB" })
        onecAccountingCurrencyInput.setTextIfChanged(settings.oneCAccountingCurrency.ifBlank { "UE" })
    }

    private fun save() {
        val current = viewModel.settings.value
        val enteredRate = binding.rubPerAccountingUnitInput.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.0
        if (enteredRate < 0.0) {
            Toast.makeText(requireContext(), "Курс руб./ед.учёта не может быть отрицательным", Toast.LENGTH_LONG).show()
            return
        }
        val priceType = binding.onecPriceTypeInput.text.toString().trim()
        if (enteredRate == 0.0 && priceType.isNotBlank()) {
            Toast.makeText(
                requireContext(),
                "Для документов установки цен укажите курс > 0 (руб за 1 ед. учёта в 1С).",
                Toast.LENGTH_LONG
            ).show()
        }
        // Курс изменён вручную → флаг «из 1С» сбрасываем; иначе сохраняем прежний.
        val rateChanged = enteredRate != current.rubPerAccountingUnit
        val updated = current.copy(
            serverUrl = binding.serverUrlInput.text.toString().trim(),
            serverUser = binding.userInput.text.toString().trim(),
            serverPassword = binding.passwordInput.text.toString().trim(),
            sessionHours = binding.sessionHoursInput.text.toString().replace(',', '.').toFloatOrNull() ?: 8f,
            oneCOrganization = binding.onecOrganizationInput.text.toString().trim(),
            oneCDefaultUom = binding.onecUomInput.text.toString().trim().ifBlank { "м" },
            rubPerAccountingUnit = enteredRate,
            rubPerAccountingUnitFromOneC = if (rateChanged) false else current.rubPerAccountingUnitFromOneC,
            oneCDefaultWriteoffReason = binding.onecWriteoffReasonInput.text.toString().trim(),
            oneCDefaultPriceType = priceType,
            apiKey = binding.apiKeyInput.text.toString().trim(),
            oneCCurrency = binding.onecCurrencyInput.text.toString().trim().ifBlank { "RUB" },
            oneCAccountingCurrency = binding.onecAccountingCurrencyInput.text.toString().trim().ifBlank { "UE" }
        )
        viewModel.save(updated)
    }

    private fun renderBusy(action: SettingsBusyAction?) = with(binding) {
        setBusy(saveButton, "Сохранить", action == SettingsBusyAction.SAVE, "Сохранение...")
        setBusy(testConnectionButton, "Проверить связь", action == SettingsBusyAction.TEST_CONNECTION, "Проверка...")
        setBusy(syncOnecReferencesButton, "Загрузить справочники из 1С", action == SettingsBusyAction.SYNC_1C_REFS, "Загрузка...")
    }

    private fun setBusy(button: MaterialButton, normal: String, busy: Boolean, busyText: String) {
        button.isEnabled = !busy
        button.text = if (busy) busyText else normal
    }

    private fun changePassword() {
        val input = EditText(requireContext()).apply {
            hint = "Новый пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Сменить пароль менеджера")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotBlank()) viewModel.changeManagerPassword(value)
            }
            .setNegativeButton("Отмена", null)
            .show()
        bindContextKeyboard(dialog.window?.decorView)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
