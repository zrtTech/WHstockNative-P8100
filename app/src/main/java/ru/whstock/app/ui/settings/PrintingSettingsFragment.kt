package ru.whstock.app.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch
import ru.whstock.app.core.common.ZplDefaults
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.databinding.FragmentSettingsPrintingBinding
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.PrinterMethod
import ru.whstock.app.domain.model.ServerPrinter

/** Категория «Печать»: серверные принтеры, ZPL-шаблоны и PrintNode под «Дополнительно». */
class PrintingSettingsFragment : BaseSettingsCategoryFragment() {
    private var _binding: FragmentSettingsPrintingBinding? = null
    private val binding get() = _binding!!

    private var loadedPrinters: List<ServerPrinter> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsPrintingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        setupExpander(binding.advancedHeader, binding.advancedContent, binding.advancedChevron)

        binding.loadPrintersButton.setSafeOnClickListener { viewModel.loadPrinters() }
        binding.resetZplClientButton.setSafeOnClickListener { binding.zplClientInput.setText(ZplDefaults.client) }
        binding.resetZplWarehouseButton.setSafeOnClickListener { binding.zplWarehouseInput.setText(ZplDefaults.warehouse) }
        binding.saveButton.setSafeOnClickListener { save() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.collect { bind(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.printers.collect { printers ->
                loadedPrinters = printers
                configureDropdowns(viewModel.settings.value)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.busyAction.collect { renderBusy(it) }
        }
    }

    private fun bind(settings: AppSettings) = with(binding) {
        zplClientInput.setTextIfChanged(settings.zplClientTemplate.ifBlank { ZplDefaults.client })
        zplWarehouseInput.setTextIfChanged(settings.zplWarehouseTemplate.ifBlank { ZplDefaults.warehouse })
        printnodeKeyInput.setTextIfChanged(settings.printNodeKey)
        printnodePrinterInput.setTextIfChanged(settings.printNodePrinterId)
        configureDropdowns(settings)
    }

    private fun configureDropdowns(settings: AppSettings) {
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
        field.setOnClickListener { if (options.isNotEmpty()) field.showDropDown() }
    }

    private fun save() {
        val updated = viewModel.settings.value.copy(
            printMethod = PrinterMethod.SERVER,
            printerClient = binding.printerClientInput.text.toString().trim(),
            printerWarehouse = binding.printerWarehouseInput.text.toString().trim(),
            printerHanger = binding.printerHangerInput.text.toString().trim(),
            printerA4 = binding.printerA4Input.text.toString().trim(),
            printNodeKey = binding.printnodeKeyInput.text.toString().trim(),
            printNodePrinterId = binding.printnodePrinterInput.text.toString().trim(),
            zplClientTemplate = binding.zplClientInput.text.toString().trim().ifBlank { ZplDefaults.client },
            zplWarehouseTemplate = binding.zplWarehouseInput.text.toString().trim().ifBlank { ZplDefaults.warehouse }
        )
        viewModel.save(updated)
    }

    private fun renderBusy(action: SettingsBusyAction?) = with(binding) {
        setBusy(saveButton, "Сохранить", action == SettingsBusyAction.SAVE, "Сохранение...")
        setBusy(loadPrintersButton, "Загрузить принтеры", action == SettingsBusyAction.LOAD_PRINTERS, "Загрузка...")
    }

    private fun setBusy(button: MaterialButton, normal: String, busy: Boolean, busyText: String) {
        button.isEnabled = !busy
        button.text = if (busy) busyText else normal
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
