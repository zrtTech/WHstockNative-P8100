package ru.whstock.app.ui.documents

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import ru.whstock.app.MainActivity
import ru.whstock.app.core.scanner.ScanConsumer
import ru.whstock.app.databinding.FragmentDocumentListBinding
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.WarehouseDocument
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.adapter.DocumentAdapter
import ru.whstock.app.ui.appContainer

class DocumentListFragment : Fragment(), ScanConsumer {
    private var _binding: FragmentDocumentListBinding? = null
    private val binding get() = _binding!!

    private val mainViewModel by activityViewModels<MainViewModel> { MainViewModel.factory(appContainer) }
    private val viewModel by viewModels<DocumentListViewModel> { DocumentListViewModel.factory(appContainer) }
    private lateinit var adapter: DocumentAdapter
    private val dateFormat = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    private var allDocuments: List<WarehouseDocument> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val type = DocumentType.fromName(requireArguments().getString(ARG_TYPE))
        viewModel.setType(type)
        mainViewModel.setSelectedType(type)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDocumentListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = DocumentAdapter { document ->
            (requireActivity() as MainActivity).openDocumentEditor(document.id)
        }
        binding.list.layoutManager = LinearLayoutManager(requireContext())
        binding.list.adapter = adapter

        binding.createButton.setOnClickListener { showCreateDocumentDialog() }
        binding.managerSearchButton.setOnClickListener { showManagerProductSearchDialog() }
        binding.searchInput.doAfterTextChanged { renderDocuments() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.documents.collect { docs ->
                allDocuments = docs
                renderDocuments()
            }
        }
    }

    override fun onScan(code: String) {
        lifecycleScope.launch {
            val result = appContainer.productRepository.searchProductByCode(code)
            result.onSuccess {
                mainViewModel.openProduct(it)
                (requireActivity() as MainActivity).openProductCard()
            }.onFailure {
                Toast.makeText(requireContext(), it.message ?: "Товар не найден", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun renderDocuments() {
        val query = binding.searchInput.text?.toString()?.trim().orEmpty().lowercase()
        val filtered = if (query.isBlank()) {
            allDocuments
        } else {
            allDocuments.filter { document ->
                document.name.lowercase().contains(query) ||
                    dateFormat.format(Date(document.createdAt)).contains(query) ||
                    document.items.any { item -> item.art.lowercase().contains(query) }
            }
        }
        val activeCount = filtered.count { it.status.name == "ACTIVE" }
        val closedCount = filtered.size - activeCount
        binding.summaryText.text = "Активных: $activeCount • Завершённых: $closedCount"
        adapter.submitList(filtered)
        binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showCreateDocumentDialog() {
        val input = EditText(requireContext()).apply {
            hint = "Название документа"
            inputType = InputType.TYPE_CLASS_TEXT
            setText("${viewModel.type.value.title} ${dateFormat.format(Date())}")
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Новый документ")
            .setView(input)
            .setPositiveButton("Создать") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotBlank()) {
                    viewModel.createDocument(name) { id ->
                        (requireActivity() as MainActivity).openDocumentEditor(id)
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showManagerProductSearchDialog() {
        val input = EditText(requireContext()).apply {
            hint = "Артикул или штрихкод"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Поиск товара")
            .setView(input)
            .setPositiveButton("Найти") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isBlank()) return@setPositiveButton
                lifecycleScope.launch {
                    val result = appContainer.productRepository.searchProductByCode(
                        value,
                        explicitType = if (value.contains("-")) null else "articul"
                    )
                    result.onSuccess {
                        mainViewModel.openProduct(it)
                        (requireActivity() as MainActivity).openProductCard()
                    }.onFailure {
                        Toast.makeText(requireContext(), it.message ?: "Товар не найден", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_TYPE = "arg_type"

        fun newInstance(type: String) = DocumentListFragment().apply {
            arguments = Bundle().apply { putString(ARG_TYPE, type) }
        }
    }
}
