package ru.whstock.app.ui.settings

import android.os.Bundle
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.databinding.FragmentSettingsScannerBinding
import ru.whstock.app.domain.model.AppSettings

/** Категория «Сканер»: звук, мин. длина; тайминги и serial под «Дополнительно». */
class ScannerSettingsFragment : BaseSettingsCategoryFragment() {
    private var _binding: FragmentSettingsScannerBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsScannerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        setupTabs()
        binding.saveButton.setSafeOnClickListener { save() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.collect { bind(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.busyAction.collect { action ->
                val busy = action == SettingsBusyAction.SAVE
                (binding.saveButton as MaterialButton).isEnabled = !busy
                binding.saveButton.text = if (busy) "Сохранение..." else "Сохранить"
            }
        }
    }

    private fun setupTabs() {
        val buttons = listOf(binding.scannerBasicTab, binding.scannerAdvancedTab)
        val panels = listOf(binding.scannerBasicPanel, binding.scannerAdvancedPanel)
        val selectedColor = ContextCompat.getColor(requireContext(), ru.whstock.app.R.color.primary)
        val selectedText = ContextCompat.getColor(requireContext(), ru.whstock.app.R.color.on_primary)
        val normalColor = ContextCompat.getColor(requireContext(), ru.whstock.app.R.color.surface)
        val normalText = ContextCompat.getColor(requireContext(), ru.whstock.app.R.color.primary)
        fun select(index: Int) {
            panels.forEachIndexed { i, panel -> panel.isVisible = i == index }
            buttons.forEachIndexed { i, button ->
                val selected = i == index
                button.backgroundTintList = ColorStateList.valueOf(if (selected) selectedColor else normalColor)
                button.setTextColor(if (selected) selectedText else normalText)
            }
        }
        buttons.forEachIndexed { index, button -> button.setSafeOnClickListener { select(index) } }
        select(0)
    }

    private fun bind(settings: AppSettings) = with(binding) {
        scanSoundCheck.isChecked = settings.enableScanSound
        scanMinLengthInput.setTextIfChanged(settings.scanMinCodeLength.toString())
        scanBufferTimeoutInput.setTextIfChanged(settings.scanBufferTimeoutMs.toString())
        scanNumpadEnterCheck.isChecked = settings.scanTreatNumpadEnter
        scanCrCharCheck.isChecked = settings.scanTreatCrChar
        scanEscapeSuffixCheck.isChecked = settings.scanTreatEscapeSuffix
        scanClipboardOnFocusCheck.isChecked = settings.scanPasteFromClipboardOnFocus
        scanSerialEnabledCheck.isChecked = settings.scanSerialEnabled
        scanSerialBaudInput.setTextIfChanged(settings.scanSerialBaudRate.toString())
    }

    private fun save() {
        val updated = viewModel.settings.value.copy(
            enableScanSound = binding.scanSoundCheck.isChecked,
            scanMinCodeLength = binding.scanMinLengthInput.text.toString().trim().toIntOrNull()?.coerceIn(1..64) ?: 3,
            scanBufferTimeoutMs = binding.scanBufferTimeoutInput.text.toString().trim().toLongOrNull()?.coerceIn(100L..3000L) ?: 500L,
            scanTreatNumpadEnter = binding.scanNumpadEnterCheck.isChecked,
            scanTreatCrChar = binding.scanCrCharCheck.isChecked,
            scanTreatEscapeSuffix = binding.scanEscapeSuffixCheck.isChecked,
            scanPasteFromClipboardOnFocus = binding.scanClipboardOnFocusCheck.isChecked,
            scanSerialEnabled = binding.scanSerialEnabledCheck.isChecked,
            scanSerialBaudRate = binding.scanSerialBaudInput.text.toString().trim().toIntOrNull()?.coerceIn(1200..921_600) ?: 9600
        )
        viewModel.save(updated)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
