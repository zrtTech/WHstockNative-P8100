package ru.whstock.app.ui.documents

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import ru.whstock.app.R
import ru.whstock.app.databinding.DialogCreateDocumentBinding
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.MainActivity
import ru.whstock.app.core.scanner.ScanConsumer
import ru.whstock.app.databinding.FragmentDocumentListBinding
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.adapter.DocumentAdapter
import ru.whstock.app.ui.appContainer
import ru.whstock.app.ui.keyboard.bindContextKeyboard

class DocumentListFragment : Fragment(), ScanConsumer {
    private var _binding: FragmentDocumentListBinding? = null
    private val binding get() = _binding!!

    private val mainViewModel by activityViewModels<MainViewModel> { MainViewModel.factory(appContainer) }
    private val viewModel by viewModels<DocumentListViewModel> { DocumentListViewModel.factory(appContainer) }
    private lateinit var adapter: DocumentAdapter
    private val dateFormat = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    private var createDocumentDialog: AlertDialog? = null
    private var managerSearchDialog: AlertDialog? = null
    private var managerSearchInFlight = false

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
        applySafeTopInset(view)

        adapter = DocumentAdapter(
            onClick = { document ->
                (requireActivity() as MainActivity).openDocumentEditor(
                    documentId = document.id,
                    documentName = document.name,
                    documentType = document.type
                )
            },
            onDelete = { document -> confirmDeleteDocument(document) }
        )
        binding.list.layoutManager = LinearLayoutManager(requireContext())
        binding.list.adapter = adapter

        binding.createButton.setSafeOnClickListener { showCreateDocumentDialog() }
        binding.managerSearchButton.setSafeOnClickListener { showManagerProductSearchDialog() }
        binding.sendAllButton.setSafeOnClickListener { sendAllDocuments() }
        binding.attentionBanner?.setSafeOnClickListener { (requireActivity() as MainActivity).openAttention() }
        binding.listLoading?.isVisible = true

        // Delegate search to ViewModel — filtering runs off main thread via flowOn(Dispatchers.Default)
        binding.searchInput.doAfterTextChanged { text ->
            viewModel.setSearchQuery(text?.toString().orEmpty())
        }

        // Single collector — ViewModel emits pre-filtered list
        var firstEmission = true
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.documents.collect { docs ->
                if (firstEmission) {
                    binding.listLoading?.isVisible = false
                    firstEmission = false
                }
                renderDocuments(docs)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.outboxCount.collect { count -> renderSendAllButton(count) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.attentionCount.collect { count -> renderAttentionBanner(count) }
        }
    }

    private fun applySafeTopInset(view: View) {
        val initialLeft = view.paddingLeft
        val initialTop = view.paddingTop
        val initialRight = view.paddingRight
        val initialBottom = view.paddingBottom
        val comfortGap = resources.getDimensionPixelSize(R.dimen.space_4)
        ViewCompat.setOnApplyWindowInsetsListener(view) { target, insets ->
            val statusTop = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            target.setPadding(initialLeft, initialTop + statusTop + comfortGap, initialRight, initialBottom)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    override fun onResume() {
        super.onResume()
        _binding?.searchInput?.post {
            _binding?.searchInput?.requestFocus()
        }
    }

    override fun onScan(code: String) {
        lifecycleScope.launch {
            val result = appContainer.productRepository.searchProductByCode(code)
            result.onSuccess {
                mainViewModel.openProduct(it)
                (requireActivity() as MainActivity).openProductCard()
            }.onFailure {
                Toast.makeText(requireContext(), it.message ?: getString(R.string.error_product_not_found), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun renderDocuments(docs: List<WarehouseDocument>) {
        val currentType = viewModel.type.value
        val activeCount = docs.count { it.status == DocumentStatus.ACTIVE }
        val closedCount = docs.size - activeCount
        val pendingCount = docs.count {
            it.syncState == SyncState.PENDING ||
                it.syncState == SyncState.QUEUED_ON_SERVER ||
                it.syncState == SyncState.ERROR
        }
        val sectionColor = ContextCompat.getColor(requireContext(), getSectionColor(currentType))

        binding.headerCard?.setCardBackgroundColor(
            ContextCompat.getColor(requireContext(), R.color.surface)
        )

        binding.sectionTitle.text = currentType.title
        binding.sectionTitle.setTextColor(sectionColor)
        binding.summaryText.text = "Актив: $activeCount • Закрыт: $closedCount • Очередь: $pendingCount"
        renderSendAllButton(mainViewModel.outboxCount.value)
        adapter.submitList(docs)
        binding.emptyView.visibility = if (docs.isEmpty()) View.VISIBLE else View.GONE
        if (docs.isEmpty()) {
            binding.emptyView.text = "Нет документов типа «${currentType.title}».\nНажмите «Создать», чтобы начать."
        }
    }

    private fun getSectionColor(type: DocumentType): Int = when (type) {
        DocumentType.RECEIVE  -> R.color.secondary
        DocumentType.MOVE     -> R.color.warning
        DocumentType.WRITEOFF -> R.color.danger
        DocumentType.STOCKIN  -> R.color.primary
        DocumentType.PRICE    -> R.color.success
    }

    private fun sectionIcon(type: DocumentType): Int = when (type) {
        DocumentType.RECEIVE  -> R.drawable.ic_nav_receive
        DocumentType.MOVE     -> R.drawable.ic_nav_move
        DocumentType.WRITEOFF -> R.drawable.ic_nav_writeoff
        DocumentType.STOCKIN  -> R.drawable.ic_nav_stockin
        DocumentType.PRICE    -> R.drawable.ic_nav_price
    }

    private fun renderSendAllButton(outboxCount: Int) {
        if (_binding == null) return
        binding.sendAllButton.isEnabled = outboxCount > 0
        binding.sendAllButton.text = if (outboxCount > 0) "Отправить всё ($outboxCount)" else "Отправить всё"
    }

    private fun renderAttentionBanner(attentionCount: Int) {
        if (_binding == null) return
        binding.attentionBanner?.isVisible = attentionCount > 0
        binding.attentionBannerText?.text = if (attentionCount == 1) {
            "Не ушёл в 1С: 1 документ"
        } else {
            "Не ушли в 1С: $attentionCount документов"
        }
    }

    private fun sendAllDocuments() {
        val outboxCount = mainViewModel.outboxCount.value
        if (outboxCount <= 0) {
            Toast.makeText(requireContext(), "Нет документов для отправки", Toast.LENGTH_SHORT).show()
            return
        }
        binding.sendAllButton.isEnabled = false
        binding.sendAllButton.text = "Отправка..."
        binding.listLoading?.isVisible = true
        mainViewModel.flushOutbox { result ->
            if (_binding == null) return@flushOutbox
            binding.listLoading?.isVisible = false
            val message = result.fold(
                onSuccess = { (sent, errors) ->
                    when {
                        sent > 0 && errors == 0 -> "Отправлено документов: $sent"
                        sent > 0 && errors > 0 -> "Отправлено: $sent, ошибок: $errors"
                        errors > 0 -> "Ошибка отправки документов: $errors"
                        else -> "Документы приняты сервером или уже ожидают отправки"
                    }
                },
                onFailure = { "Ошибка отправки: ${it.message ?: "неизвестно"}" }
            )
            Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
            renderSendAllButton(mainViewModel.outboxCount.value)
        }
    }

    private fun confirmDeleteDocument(document: WarehouseDocument) {
        if (document.syncState == SyncState.SENT || !document.oneCRef.isNullOrBlank()) {
            Toast.makeText(requireContext(), "Документ уже проведён в 1С", Toast.LENGTH_LONG).show()
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Удалить документ?")
            .setMessage("${document.type.title}: ${document.name.ifBlank { document.id }}\nСтрок: ${document.items.size}")
            .setPositiveButton("Удалить") { _, _ ->
                viewModel.deleteDocument(document) { message ->
                    if (_binding != null) Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showCreateDocumentDialog() {
        if (createDocumentDialog?.isShowing == true) return
        val type = viewModel.type.value
        val dialogBinding = DialogCreateDocumentBinding.inflate(layoutInflater)

        // Chip: цвет и иконка соответствуют разделу
        val white = ContextCompat.getColor(requireContext(), android.R.color.white)
        dialogBinding.typeChip.text = type.title
        dialogBinding.typeChip.setChipBackgroundColorResource(getSectionColor(type))
        dialogBinding.typeChip.setTextColor(white)
        dialogBinding.typeChip.chipIcon = ContextCompat.getDrawable(requireContext(), sectionIcon(type))
        dialogBinding.typeChip.chipIconTint = android.content.res.ColorStateList.valueOf(white)

        // Предзаполняем название и выделяем текст для быстрой замены
        val defaultName = "${type.title} ${dateFormat.format(Date())}"
        dialogBinding.docNameInput.setText(defaultName)
        dialogBinding.docNameInput.post { dialogBinding.docNameInput.selectAll() }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Новый документ")
            .setView(dialogBinding.root)
            .setPositiveButton("Создать") { _, _ ->
                val name = dialogBinding.docNameInput.text.toString().trim()
                if (name.isNotBlank()) {
                    viewModel.createDocument(name) { id ->
                        (requireActivity() as MainActivity).openDocumentEditor(
                            documentId = id,
                            documentName = name,
                            documentType = type
                        )
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
        createDocumentDialog = dialog
        bindContextKeyboard(dialog.window?.decorView)
        dialog.setOnDismissListener { createDocumentDialog = null }

        // Открываем клавиатуру сразу — поле уже выделено
        dialogBinding.docNameInput.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    private fun showManagerProductSearchDialog() {
        if (managerSearchDialog?.isShowing == true) return
        val input = EditText(requireContext()).apply {
            hint = "Артикул или штрихкод"
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            isSingleLine = true
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Поиск товара")
            .setView(input)
            .setPositiveButton("Найти", null)
            .setNegativeButton("Отмена", null)
            .create()
        managerSearchDialog = dialog
        dialog.setOnShowListener {
            val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE) as? MaterialButton
            val submit = submit@{
                if (managerSearchInFlight) return@submit
                val value = input.text.toString().trim()
                if (value.isBlank()) {
                    input.error = "Введите артикул или штрихкод"
                    return@submit
                }
                managerSearchInFlight = true
                positiveButton?.isEnabled = false
                positiveButton?.text = "Поиск..."
                lifecycleScope.launch {
                    val result = appContainer.productRepository.searchProductByCode(
                        value,
                        explicitType = if (value.contains("-")) null else "articul"
                    )
                    result.onSuccess {
                        dialog.dismiss()
                        mainViewModel.openProduct(it)
                        (requireActivity() as MainActivity).openProductCard()
                    }.onFailure {
                        Toast.makeText(
                            requireContext(),
                            it.message ?: getString(R.string.error_product_not_found),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    managerSearchInFlight = false
                    positiveButton?.isEnabled = true
                    positiveButton?.text = "Найти"
                }
            }
            positiveButton?.setOnClickListener { submit() }
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    submit()
                    true
                } else {
                    false
                }
            }
            input.setOnKeyListener { _, keyCode, event ->
                val submitKey = keyCode == KeyEvent.KEYCODE_ENTER ||
                    keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                if (submitKey && event.action == KeyEvent.ACTION_DOWN) {
                    submit()
                    true
                } else {
                    false
                }
            }
            input.requestFocus()
        }
        dialog.setOnDismissListener {
            managerSearchDialog = null
            managerSearchInFlight = false
        }
        dialog.show()
        bindContextKeyboard(dialog.window?.decorView)
    }

    override fun onDestroyView() {
        createDocumentDialog?.dismiss()
        managerSearchDialog?.dismiss()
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
