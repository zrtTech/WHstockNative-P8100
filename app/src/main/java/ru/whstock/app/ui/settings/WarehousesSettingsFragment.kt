package ru.whstock.app.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import ru.whstock.app.core.common.WarehouseNames
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.databinding.FragmentSettingsWarehousesBinding
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.ui.appContainer

/** Категория «Склады и документы»: список складов (RecyclerView), синхронизация, нумерация. */
class WarehousesSettingsFragment : BaseSettingsCategoryFragment() {
    private var _binding: FragmentSettingsWarehousesBinding? = null
    private val binding get() = _binding!!

    private val editableWarehouses = mutableListOf<String>()
    private lateinit var adapter: WarehouseAdapter
    private var knownCellsCount = 0

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsWarehousesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = WarehouseAdapter(
            onMoveUp = { pos -> moveWarehouse(pos, -1) },
            onMoveDown = { pos -> moveWarehouse(pos, 1) },
            onDelete = { name -> confirmDelete(name) }
        )
        binding.warehousesList.layoutManager = LinearLayoutManager(requireContext())
        binding.warehousesList.adapter = adapter

        binding.addWarehouseButton.setSafeOnClickListener { addWarehouse() }
        binding.syncWarehousesButton.setSafeOnClickListener { viewModel.syncWarehousesAndCells() }
        binding.saveButton.setSafeOnClickListener { save() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.collect { bind(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.busyAction.collect { renderBusy(it) }
        }
    }

    private fun bind(settings: AppSettings) = with(binding) {
        editableWarehouses.clear()
        editableWarehouses.addAll(settings.warehouses)
        knownCellsCount = settings.knownCells.size
        prefixInput.setTextIfChanged(settings.prefix)
        nextNumberInput.setTextIfChanged(settings.nextNumber.toString())
        printNameDefaultInput.setTextIfChanged(settings.printNameDefault)
        renderList()
    }

    private fun renderList() {
        adapter.submitList(editableWarehouses.toList())
        binding.warehousesCounter.text = "Складов: ${editableWarehouses.size}"
        binding.syncWarehousesStatus.text = if (editableWarehouses.isEmpty()) {
            "Склады: не синхронизированы"
        } else {
            "Склады: ${editableWarehouses.size}"
        }
        binding.syncCellsStatus.text = if (knownCellsCount == 0) {
            "Ячейки: не синхронизированы"
        } else {
            "Ячейки: $knownCellsCount"
        }
    }

    private fun moveWarehouse(index: Int, direction: Int) {
        val target = index + direction
        if (index !in editableWarehouses.indices || target !in editableWarehouses.indices) return
        val tmp = editableWarehouses[index]
        editableWarehouses[index] = editableWarehouses[target]
        editableWarehouses[target] = tmp
        renderList()
    }

    private fun addWarehouse() {
        val normalized = WarehouseNames.normalizeName(binding.newWarehouseInput.text?.toString().orEmpty())
        when {
            normalized.isBlank() ->
                Toast.makeText(requireContext(), "Введите название склада", Toast.LENGTH_SHORT).show()
            editableWarehouses.any { it.equals(normalized, ignoreCase = true) } ->
                Toast.makeText(requireContext(), "Такой склад уже есть в списке", Toast.LENGTH_SHORT).show()
            else -> {
                editableWarehouses.add(normalized)
                binding.newWarehouseInput.setText("")
                renderList()
            }
        }
    }

    private fun confirmDelete(warehouse: String) {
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
                        renderList()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun save() {
        val current = viewModel.settings.value
        val updated = current.copy(
            warehouses = WarehouseNames.normalizeList(editableWarehouses),
            prefix = binding.prefixInput.text.toString().trim(),
            nextNumber = binding.nextNumberInput.text.toString().toIntOrNull() ?: 1,
            printNameDefault = binding.printNameDefaultInput.text.toString().trim(),
            allowNewCells = false
        )
        viewModel.save(updated)
    }

    private fun renderBusy(action: SettingsBusyAction?) = with(binding) {
        setBusy(saveButton, "Сохранить", action == SettingsBusyAction.SAVE, "Сохранение...")
        setBusy(
            syncWarehousesButton,
            "Синхронизировать склады и ячейки",
            action == SettingsBusyAction.SYNC_WAREHOUSES_AND_CELLS,
            "Синхронизация..."
        )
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
