package ru.whstock.app.ui.documents

import android.Manifest
import android.content.res.ColorStateList
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.ListPopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import ru.whstock.app.R
import ru.whstock.app.MainActivity
import ru.whstock.app.ui.showCharacteristicPicker
import ru.whstock.app.core.common.BrandRules
import ru.whstock.app.core.common.CompositionValidator
import ru.whstock.app.core.common.DemoReferenceResolver
import ru.whstock.app.core.common.ImagePayloads
import ru.whstock.app.core.common.TextNormalizers
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.data.api.PrintStockRowPayload
import ru.whstock.app.databinding.FragmentDocumentEditorBinding
import ru.whstock.app.databinding.ItemReceiveCutInputBinding
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.PriceLineSnapshots
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.ReceiveCut
import ru.whstock.app.domain.model.StockRow
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument
import ru.whstock.app.domain.model.editorHeaderTitle
import ru.whstock.app.ui.BrandFieldHelper
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.adapter.DocumentItemAdapter
import ru.whstock.app.ui.adapter.StockRowAdapter
import ru.whstock.app.ui.appContainer
import ru.whstock.app.core.scanner.ScanConsumer

class DocumentEditorFragment : Fragment(), ScanConsumer {
    private var _binding: FragmentDocumentEditorBinding? = null
    private val binding get() = _binding!!
    private val brandInput: AutoCompleteTextView
        get() = binding.brandInput as AutoCompleteTextView

    private val mainViewModel by activityViewModels<MainViewModel> { MainViewModel.factory(appContainer) }
    private val viewModel by viewModels<DocumentEditorViewModel> { DocumentEditorViewModel.factory(appContainer) }

    private var previewProduct: Product? = null
    private var editingItem: DocumentItem? = null
    private var receiveImages: List<String> = emptyList()
    private lateinit var stockPreviewAdapter: StockRowAdapter
    private val cutBindings = mutableListOf<ItemReceiveCutInputBinding>()
    private var itemAdapter: DocumentItemAdapter? = null
    private var receivePhotoJob: Job? = null
    private var currentSettings: AppSettings = AppSettings()
    private var documentEditable: Boolean = true
    // Backing map for cell dropdown data — allows updating cells without re-adding listeners
    private val cellDropdownData = mutableMapOf<Int, List<String>>()
    // Tracks which fields already have a cell popup listener attached
    private val cellDropdownConfigured = mutableSetOf<Int>()
    private var brandDropdownConfigured = false
    private var lastMoveFromWarehouse: String = ""
    private var lastMoveFromCell: String = ""
    private var lastMoveToWarehouse: String = ""
    private var lastWriteoffCell: String = ""
    private var lastFlowDocStatus: Pair<String, DocumentStatus>? = null
    private var formattingComposition = false
    private val auditDateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault())
    private val defaultActionTitles = mutableMapOf<View, CharSequence>()

    private val takeReceivePhoto = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        bitmap ?: return@registerForActivityResult
        lifecycleScope.launch {
            runCatching { ImagePayloads.saveToFile(requireContext(), bitmap) }
                .onSuccess { applyReceivePhoto(it) }
                .onFailure {
                    Toast.makeText(requireContext(), it.message ?: "Не удалось подготовить фото", Toast.LENGTH_LONG).show()
                }
        }
    }
    private val requestReceiveCameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchReceiveCamera()
        else Toast.makeText(requireContext(), "Разрешите камеру, чтобы добавить фото приёмки", Toast.LENGTH_LONG).show()
    }

    private val pickReceivePhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        lifecycleScope.launch {
            runCatching { ImagePayloads.saveToFile(requireContext(), uri) }
                .onSuccess { applyReceivePhoto(it) }
                .onFailure {
                    Toast.makeText(requireContext(), it.message ?: "Не удалось загрузить фото", Toast.LENGTH_LONG).show()
                }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.setDocumentId(requireArguments().getString(ARG_DOC_ID).orEmpty())
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDocumentEditorBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        stockPreviewAdapter = StockRowAdapter { row -> applyStockSelection(row) }
        binding.stockPreviewList.layoutManager = LinearLayoutManager(requireContext())
        binding.stockPreviewList.adapter = stockPreviewAdapter
        binding.stockPreviewList.isVisible = false
        binding.itemsList.layoutManager = LinearLayoutManager(requireContext())

        val argDocId = requireArguments().getString(ARG_DOC_ID).orEmpty()
        if (argDocId.isNotBlank()) {
            appContainer.logAppFlow("doc_editor_fragment_attach docId=$argDocId")
        }

        // Кнопка «← К списку» — всегда видима. На планшете это единственный способ вернуться:
        // тулбар отсутствует, bottom nav скрыт, системная кнопка Back может быть недоступна.
        binding.docBackButton.isVisible = true
        binding.docBackButton.setSafeOnClickListener {
            viewModel.document.value?.let { d ->
                appContainer.logAppFlow(
                    "doc_back_pressed docId=${d.id} type=${d.type.name} status=${d.status.name}"
                )
            }
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }

        binding.searchProductButton.setSafeOnClickListener { searchCurrentArt() }
        binding.addCutButton.setSafeOnClickListener { addCutRow() }
        setupReceiveSectionNavigation()
        binding.saveItemButton.setSafeOnClickListener { saveItem() }
        binding.cancelEditButton.setSafeOnClickListener { cancelEdit() }
        binding.completeDocButton.setSafeOnClickListener { viewModel.closeOrReopen() }
        binding.syncDocButton.setSafeOnClickListener { viewModel.queueSync() }
        binding.cancel1cButton.setSafeOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Отменить проведение в 1С?")
                .setMessage("Документ будет переведён в статус «Черновик». Остатки в 1С будут скорректированы.")
                .setPositiveButton("Отменить проведение") { _, _ -> viewModel.cancelInOneC() }
                .setNegativeButton("Назад", null)
                .show()
        }
        binding.deleteDocButton.setSafeOnClickListener {
            // Защита от случайного нажатия: показываем тип документа и количество строк,
            // что бы кладовщик понимал масштаб того, что он собирается удалить.
            val doc = viewModel.document.value
            val typeTitle = doc?.type?.title ?: "Документ"
            val docTitle = doc?.editorHeaderTitle() ?: typeTitle
            val rowsCount = doc?.items?.size ?: 0
            val rowsLine = if (rowsCount > 0) "\nВ документе $rowsCount строк." else ""
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Удалить документ?")
                .setMessage("$typeTitle «$docTitle» будет удалён без возможности восстановления.$rowsLine\n\nЕсли документ ещё не отправлен в 1С — данные будут потеряны.")
                .setPositiveButton("Удалить") { _, _ ->
                    viewModel.deleteDocument { requireActivity().onBackPressedDispatcher.onBackPressed() }
                }
                .setNegativeButton("Отмена", null)
                .show()
        }
        binding.receivePhotoCameraButton.setSafeOnClickListener { openReceiveCamera() }
        binding.receivePhotoFileButton.setSafeOnClickListener { pickReceivePhoto.launch("image/*") }
        binding.clearReceivePhotoButton.setSafeOnClickListener { clearReceivePhoto() }
        binding.writeoffAllButton?.setSafeOnClickListener { writeoffAllItems() }
        binding.docStatus.setSafeOnClickListener { showAuditDialog() }
        binding.docTypeChip.setOnLongClickListener {
            showAuditDialog()
            true
        }
        rememberActionButtonTexts()
        // Визуальная иерархия action-кнопок: «Удалить» — красная рамка/текст,
        // что бы кладовщик не путал её с «Завершить» / «В 1С».
        applyDeleteDocButtonDangerStyle()

        // Tap on a meters field selects all content for quick overwrite
        listOf(binding.writeoffMetersInput, binding.moveMetersInput, binding.stockinMetersInput).forEach { et ->
            et.setSelectAllOnFocus(true)
            et.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) et.post { et.selectAll() } }
        }

        moveCompositionHintUnderField()
        setupCompositionFormatting()
        setupEditorShortcuts()

        renderReceivePhoto()

        viewLifecycleOwner.lifecycleScope.launch {
            appContainer.settingsRepository.settingsFlow.collect {
                currentSettings = it
                applySettingsFieldVisibility(it)
                configureWarehouseDropdowns()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.document.collect { document ->
                document?.let { renderDocument(it) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isSyncing.collect { syncing ->
                binding.syncDocButton.isEnabled = !syncing
                binding.cancel1cButton.isEnabled = !syncing
                if (syncing) binding.syncDocButton.text = "Отправка..."
                else binding.syncDocButton.text = getString(R.string.btn_send_to_1c)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.events.collect { message ->
                com.google.android.material.snackbar.Snackbar
                    .make(binding.root, message, com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                    .show()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.busyAction.collect { action -> renderBusyAction(action) }
        }

        binding.newPriceInput.doAfterTextChanged { updatePriceUeHint() }
        // Начальная отрисовка шапки режима (по умолчанию — EMPTY до загрузки документа)
        renderEditorModeHeader()
    }

    /**
     * On the landscape tablet the long receiving form is split into three fixed panels.
     * The document rows and document actions remain visible while the operator switches
     * only the input panel, so the screen itself never needs to be scrolled.
     */
    private fun setupReceiveSectionNavigation() {
        val mainButton = binding.root.findViewById<MaterialButton>(R.id.receive_section_main_button)
            ?: return
        val specsButton = binding.root.findViewById<MaterialButton>(R.id.receive_section_specs_button)
        val mediaButton = binding.root.findViewById<MaterialButton>(R.id.receive_section_media_button)
        val coreSection = binding.root.findViewById<View>(R.id.receive_core_section)
        val specsSection = binding.root.findViewById<View>(R.id.receive_specs_section)
        val mediaSection = binding.root.findViewById<View>(R.id.receive_media_section)
        val buttons = listOf(mainButton, specsButton, mediaButton)
        val sections = listOf(coreSection, specsSection, mediaSection)
        val selectedColor = ContextCompat.getColor(requireContext(), R.color.primary)
        val selectedTextColor = ContextCompat.getColor(requireContext(), R.color.on_primary)
        val normalColor = ContextCompat.getColor(requireContext(), R.color.surface)
        val normalTextColor = ContextCompat.getColor(requireContext(), R.color.primary)

        fun select(index: Int) {
            sections.forEachIndexed { sectionIndex, section ->
                section.isVisible = sectionIndex == index
            }
            buttons.forEachIndexed { buttonIndex, button ->
                val selected = buttonIndex == index
                button.backgroundTintList = ColorStateList.valueOf(if (selected) selectedColor else normalColor)
                button.setTextColor(if (selected) selectedTextColor else normalTextColor)
                button.isSelected = selected
            }
        }

        buttons.forEachIndexed { index, button ->
            button.setSafeOnClickListener { select(index) }
        }
        select(0)
    }

    private fun updatePriceUeHint() {
        if (!binding.priceGroup.isVisible) return
        val rate = currentSettings.rubPerAccountingUnit
        if (rate <= 0.0) {
            binding.priceUeHint.isVisible = true
            binding.priceUeHint.text = "Укажите курс ₽/ед.учёта в Настройки → 1С"
            return
        }
        val newRub = TextNormalizers.toDouble(binding.newPriceInput.text.toString().replace(',', '.'))
        if (newRub <= 0.0) {
            binding.priceUeHint.isVisible = false
            return
        }
        val ue = newRub / rate
        val code = currentSettings.oneCAccountingCurrency.trim().ifBlank { "UE" }
        binding.priceUeHint.isVisible = true
        binding.priceUeHint.text = String.format(
            Locale.getDefault(),
            "≈ %.6f %s (курс %.4f ₽/%s)",
            ue,
            code,
            rate,
            code
        )
    }

    private fun rememberActionButtonTexts() = with(binding) {
        listOf(
            saveItemButton,
            completeDocButton,
            syncDocButton,
            cancel1cButton,
            deleteDocButton
        ).forEach { defaultActionTitles[it] = it.text }
    }

    private fun renderBusyAction(action: DocumentEditorBusyAction?) = with(binding) {
        setBusyState(saveItemButton, action == DocumentEditorBusyAction.SAVE_ITEM, "Сохранение...")
        setBusyState(completeDocButton, action == DocumentEditorBusyAction.TOGGLE_DOCUMENT_STATE, "Выполнение...")
        setBusyState(deleteDocButton, action == DocumentEditorBusyAction.DELETE_DOCUMENT, "Удаление...")
        setBusyState(syncDocButton, action == DocumentEditorBusyAction.QUEUE_SYNC, "Отправка...")
        setBusyState(cancel1cButton, action == DocumentEditorBusyAction.CANCEL_1C, "Отмена...")
    }

    private fun setBusyState(view: View, busy: Boolean, busyText: String) {
        val button = view as? com.google.android.material.button.MaterialButton ?: return
        val normal = when (button) {
            binding.completeDocButton -> {
                val doc = viewModel.document.value
                if (doc?.status == DocumentStatus.ACTIVE) "Завершить" else "Открыть"
            }
            else -> defaultActionTitles[button] ?: button.text
        }
        button.isEnabled = !busy
        button.text = if (busy) busyText else normal
    }

    /** Called by MainActivity to update the toolbar title with the actual document name. */
    fun currentDocument() = viewModel.document.value

    override fun onScan(code: String) {
        if (!documentEditable) {
            Toast.makeText(requireContext(), "Откройте документ, чтобы добавлять строки", Toast.LENGTH_SHORT).show()
            return
        }
        flashScanInput()
        binding.artInput.setText(code)
        searchCurrentArt()
    }

    private fun flashScanInput() {
        val field = binding.artInput
        val original = field.background
        field.background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_scan_active_field)
        field.postDelayed({ field.background = original }, 600)
    }

    private fun renderDocument(document: WarehouseDocument) {
        lastFlowDocStatus?.let { (id, st) ->
            if (id == document.id && st != document.status) {
                appContainer.logAppFlow(
                    "doc_state_changed docId=${document.id} type=${document.type.name} from=${st.name} to=${document.status.name}"
                )
            }
        }
        lastFlowDocStatus = document.id to document.status

        documentEditable = document.status == DocumentStatus.ACTIVE
        binding.docName.text = document.editorHeaderTitle()
        binding.docTypeChip.text = document.type.title.uppercase(Locale.getDefault())
        binding.docTypeChip.setChipBackgroundColorResource(getSectionColor(document.type))
        binding.docTypeChip.setTextColor(ContextCompat.getColor(requireContext(), android.R.color.white))
        binding.docStatus.text = buildStatusText(document)
        binding.docMeta.text = buildMetaText(document)
        binding.docMeta.isVisible = binding.docMeta.text.isNotBlank()
        binding.docCounter.text = formatRowsCount(document.items.size)
        binding.itemsEmptyView.isVisible = document.items.isEmpty()
        binding.completeDocButton.text = if (documentEditable) "Завершить" else "Открыть"
        renderGroups(document.type)
        if (itemAdapter == null || itemAdapterType() != document.type) {
            itemAdapter = DocumentItemAdapter(
                type = document.type,
                onEdit = { fillForEdit(document.type, it) },
                onDelete = { item -> confirmDeleteItem(item) },
                onPrint = { item -> printItem(document.type, item) }
            )
            binding.itemsList.adapter = itemAdapter
        }
        itemAdapter?.submitList(document.items, editable = documentEditable, editingItemId = editingItem?.id)
        updateSaveButton(document.type)
        applyEditState(document.type)
        rebindInputFlow(document.type)
        renderCompositionHint()

        if (document.type == DocumentType.RECEIVE && editingItem == null && binding.artInput.text.isNullOrBlank()) {
            lifecycleScope.launch {
                val settings = appContainer.settingsRepository.getSettings()
                binding.artInput.setText(settings.prefix + settings.nextNumber.toString().padStart(4, '0'))
                binding.namePrintInput.setText(settings.printNameDefault)
            }
        }
        if (document.docWarehouse.isNotBlank()) {
            binding.writeoffWhInput.setText(document.docWarehouse)
            binding.stockinWhInput.setText(document.docWarehouse)
        } else {
            val defaultWarehouse = currentSettings.warehouses.firstOrNull().orEmpty()
            if (defaultWarehouse.isNotBlank()) {
                binding.writeoffWhInput.setText(defaultWarehouse)
                binding.stockinWhInput.setText(defaultWarehouse)
            }
        }
        if (document.type == DocumentType.MOVE && editingItem == null && previewProduct != null) {
            // Восстанавливаем последние значения только если товар уже найден
            // (поля скрыты до нахождения товара — нет смысла заполнять невидимые поля)
            if (lastMoveFromWarehouse.isNotBlank()) binding.fromWhInput.setText(lastMoveFromWarehouse)
            if (lastMoveFromCell.isNotBlank()) binding.fromCellInput.setText(lastMoveFromCell)
            if (lastMoveToWarehouse.isNotBlank()) binding.toWhInput.setText(lastMoveToWarehouse)
        }
        if (document.type == DocumentType.WRITEOFF && editingItem == null && lastWriteoffCell.isNotBlank()) {
            binding.writeoffCellInput.setText(lastWriteoffCell)
        }

        // "Отменить в 1С" — показывать только если документ проведён (oneCRef получен от middleware)
        binding.cancel1cButton.isVisible = !document.oneCRef.isNullOrBlank()

        (activity as? MainActivity)?.updateDocumentTitle(document.name, document.type)
        configureWarehouseDropdowns()
        renderEditorModeHeader()
    }

    private fun buildMetaText(document: WarehouseDocument): String {
        val parts = mutableListOf<String>()
        if (document.docWarehouse.isNotBlank()) parts += "Склад: ${document.docWarehouse}"
        if (document.responsible.isNotBlank()) parts += "Ответственный: ${document.responsible}"
        if (document.notes.isNotBlank()) parts += "Примечание: ${document.notes}"
        return parts.joinToString("  •  ")
    }

    private fun formatRowsCount(count: Int): String {
        val mod100 = count % 100
        val mod10 = count % 10
        val suffix = when {
            mod100 in 11..14 -> "строк"
            mod10 == 1 -> "строка"
            mod10 in 2..4 -> "строки"
            else -> "строк"
        }
        return "$count $suffix"
    }

    private fun getSectionColor(type: DocumentType): Int = when (type) {
        DocumentType.RECEIVE -> R.color.secondary
        DocumentType.MOVE -> R.color.warning
        DocumentType.WRITEOFF -> R.color.danger
        DocumentType.STOCKIN -> R.color.primary
        DocumentType.PRICE -> R.color.success
    }

    private fun buildStatusText(document: WarehouseDocument): String {
        val docState = if (document.status.name == "ACTIVE")
            getString(R.string.doc_status_active)
        else
            getString(R.string.doc_status_closed)
        val syncState = when (document.syncState) {
            SyncState.NONE    -> getString(R.string.sync_none)
            SyncState.PENDING -> getString(R.string.sync_pending)
            SyncState.QUEUED_ON_SERVER -> getString(R.string.sync_queued_on_server)
            SyncState.SENT    -> getString(R.string.sync_sent)
            SyncState.ERROR   -> getString(R.string.sync_error)
        }
        val refPart = if (!document.oneCRef.isNullOrBlank()) "  •  1С: ✓" else ""
        return "Статус: $docState  •  $syncState$refPart"
    }

    private fun itemAdapterType(): DocumentType? = viewModel.document.value?.type

    private fun renderGroups(type: DocumentType) {
        binding.receiveGroup.isVisible = type == DocumentType.RECEIVE
        // MOVE: warehouse fields only shown once a product is found or an existing row is being edited
        val moveReady = type == DocumentType.MOVE && (previewProduct != null || editingItem != null)
        binding.moveGroup.isVisible = moveReady
        binding.moveLockedHint?.isVisible = type == DocumentType.MOVE && !moveReady
        binding.writeoffGroup.isVisible = type == DocumentType.WRITEOFF
        binding.stockinGroup.isVisible = type == DocumentType.STOCKIN
        binding.priceGroup.isVisible = type == DocumentType.PRICE
        if (type == DocumentType.PRICE) updatePriceUeHint()
        if (type == DocumentType.RECEIVE && cutBindings.isEmpty()) {
            addCutRow()
        }
    }

    private fun addCutRow(cut: ReceiveCut? = null) {
        val cutBinding = ItemReceiveCutInputBinding.inflate(layoutInflater, binding.cutContainer, false)
        val defaultWarehouse = currentSettings.warehouses.firstOrNull().orEmpty()
        cutBinding.cutWarehouse.setText(cut?.warehouse?.ifBlank { defaultWarehouse } ?: defaultWarehouse)
        cutBinding.cutMeters.setText(if (cut == null || cut.meters == 0.0) "" else cut.meters.toString())
        cutBinding.cutCell.setText(cut?.cell.orEmpty())
        cutBinding.cutWarehouse.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_NEXT) {
                cutBinding.cutMeters.requestFocus()
                true
            } else {
                false
            }
        }
        cutBinding.cutMeters.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_NEXT) {
                cutBinding.cutCell.requestFocus()
                true
            } else {
                false
            }
        }
        cutBinding.cutCell.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveItem()
                true
            } else {
                false
            }
        }
        cutBinding.removeCutButton.setOnClickListener {
            if (cutBindings.size > 1) {
                binding.cutContainer.removeView(cutBinding.root)
                cutBindings.remove(cutBinding)
                viewModel.document.value?.type?.let { type -> rebindInputFlow(type) }
            }
        }
        binding.cutContainer.addView(cutBinding.root)
        cutBindings += cutBinding
        setEnabledRecursively(cutBinding.root, documentEditable)
        cutBinding.root.alpha = if (documentEditable) 1f else 0.6f
        configureWarehouseDropdown(cutBinding.cutWarehouse, currentSettings.warehouses.ifEmpty { AppSettings.DEFAULT_WAREHOUSES }, cutBinding.cutMeters)
        configureCellDropdown(cutBinding.cutCell, effectiveKnownCells(previewProduct), null)
        viewModel.document.value?.type?.let { type -> rebindInputFlow(type) }
    }

    private fun searchCurrentArt() {
        val art = binding.artInput.text.toString().trim()
        if (art.isBlank()) return
        val type = viewModel.document.value?.type
        // Интерсептор переключения товара: если что-то редактируется или есть черновик
        // с другим артикулом — снимем снапшот и покажем Snackbar с Undo.
        interceptArticleSwitch(art) {
            val edited = editingItem
            val draftHasDifferentArt = edited == null && previewProduct != null &&
                !previewProduct!!.articul.equals(art, ignoreCase = true)
            if (edited != null && !edited.art.equals(art, ignoreCase = true)) {
                switchFromEditToNewProduct(type, art)
            } else if (draftHasDifferentArt) {
                // NEW_LINE_DRAFT с другим артикулом — очищаем форму перед загрузкой нового товара
                switchFromEditToNewProduct(type, art)
            }
        }
        lifecycleScope.launch {
            val result = appContainer.productRepository.searchProductByCode(art)
            result.onSuccess { product ->
                when {
                    // Несколько характеристик → показываем пикер
                    product.characteristics.size > 1 ->
                        showCharacteristicPicker(product) { selected -> bindPreview(selected) }
                    // Задача 3: Ровно одна характеристика → применяем автоматически
                    product.characteristics.size == 1 -> {
                        val c = product.characteristics[0]
                        bindPreview(product.copy(
                            selectedCharacteristicUid = c.uid,
                            selectedCharacteristicName = c.name,
                            priceRub = c.priceRub.takeIf { it > 0 } ?: product.priceRub,
                            stockRows = c.stockRows.ifEmpty { product.stockRows }
                        ))
                    }
                    // Нет характеристик → используем товар как есть
                    else -> bindPreview(product)
                }
            }.onFailure {
                Toast.makeText(requireContext(), it.message ?: "Ошибка поиска", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun bindPreview(product: Product) {
        // BUGFIX: Fragment may be detached when characteristic picker confirm is clicked
        // after session expiry → kiosk redirect. Guard prevents NPE on _binding!!
        if (!isAdded || _binding == null) return

        rememberKnownCells(product.stockRows)
        previewProduct = product
        binding.artInput.setText(product.articul)
        val totalMeters = product.stockRows.sumOf { it.meters }
        val modePrefix = if (editingItem != null) "Редактируется строка" else "Оприходуем товар"
        binding.productPreview.text =
            "$modePrefix: ${product.articul} • ${product.name.ifBlank { product.articul }} • ${String.format("%.2f ₽", product.priceRub)} • ${String.format("%.2f", totalMeters)} м"
        binding.currentPriceInput.setText(product.priceRub.toString())
        binding.stockPreviewList.isVisible = product.stockRows.isNotEmpty()
        stockPreviewAdapter.submitList(product.stockRows.sortedByDescending { it.meters })

        // Обновляем дропдауны складов/ячеек на основе остатков товара
        applyProductAwareDropdowns(product, viewModel.document.value?.type)

        // MOVE: теперь товар найден — раскрываем поля склада
        if (viewModel.document.value?.type == DocumentType.MOVE) {
            binding.moveGroup.isVisible = true
            binding.moveLockedHint?.isVisible = false
        }

        when (viewModel.document.value?.type) {
            DocumentType.RECEIVE -> {
                // Автозаполнение полей приёмки из найденного товара.
                // Заполняем только пустые поля — чтобы не затирать уже введённые данные
                // при повторном сканировании или редактировании существующей строки.
                if (binding.namePrintInput.text.isNullOrBlank())
                    binding.namePrintInput.setText(product.namePrint.ifBlank { product.name })
                if (binding.fullNameInput.text.isNullOrBlank())
                    binding.fullNameInput.setText(product.fullName)
                if (binding.widthInput.text.isNullOrBlank())
                    binding.widthInput.setText(product.width)
                if (binding.densityInput.text.isNullOrBlank())
                    binding.densityInput.setText(product.density)
                if (brandInput.text.isNullOrBlank())
                    brandInput.setText(product.brand)
                if (binding.compositionInput.text.isNullOrBlank())
                    binding.compositionInput.setText(product.composition)
                binding.namePrintInput.requestFocus()
            }
            DocumentType.MOVE -> binding.fromWhInput.requestFocus()
            DocumentType.WRITEOFF -> if (binding.writeoffWhInput.text.isNullOrBlank()) binding.writeoffWhInput.requestFocus() else binding.writeoffCellInput.requestFocus()
            DocumentType.STOCKIN -> if (binding.stockinWhInput.text.isNullOrBlank()) binding.stockinWhInput.requestFocus() else binding.stockinCellInput.requestFocus()
            DocumentType.PRICE -> binding.newPriceInput.requestFocus()
            null -> Unit
        }
        renderEditorModeHeader()
    }

    private fun switchFromEditToNewProduct(type: DocumentType?, art: String) {
        editingItem = null
        previewProduct = null
        receiveImages = emptyList()
        binding.productPreview.text = "Оприходуем товар: $art"
        binding.stockPreviewList.isVisible = false
        stockPreviewAdapter.submitList(emptyList())

        when (type) {
            DocumentType.RECEIVE -> {
                binding.namePrintInput.text?.clear()
                binding.fullNameInput.text?.clear()
                binding.widthInput.text?.clear()
                binding.densityInput.text?.clear()
                brandInput.text?.clear()
                binding.compositionInput.text?.clear()
                renderReceivePhoto()
                cutBindings.clear()
                binding.cutContainer.removeAllViews()
                addCutRow()
            }
            DocumentType.MOVE -> {
                binding.moveGroup.isVisible = false
                binding.moveLockedHint?.isVisible = true
                binding.fromWhInput.text?.clear()
                binding.fromCellInput.text?.clear()
                binding.toWhInput.text?.clear()
                binding.toCellInput.text?.clear()
                binding.moveMetersInput.text?.clear()
            }
            DocumentType.WRITEOFF -> {
                binding.writeoffWhInput.text?.clear()
                binding.writeoffCellInput.text?.clear()
                binding.writeoffMetersInput.text?.clear()
            }
            DocumentType.STOCKIN -> {
                binding.stockinWhInput.text?.clear()
                binding.stockinCellInput.text?.clear()
                binding.stockinMetersInput.text?.clear()
            }
            DocumentType.PRICE -> {
                binding.currentPriceInput.text?.clear()
                binding.newPriceInput.text?.clear()
                binding.priceUeHint.isVisible = false
            }
            null -> Unit
        }

        binding.artInput.setText(art)
        type?.let {
            updateSaveButton(it)
            applyEditState(it)
            rebindInputFlow(it)
        }
        itemAdapter?.submitList(viewModel.document.value?.items.orEmpty(), editable = documentEditable, editingItemId = null)
        renderEditorModeHeader()
        renderCompositionHint()
    }

    /**
     * Задача 2: При загрузке товара — обновляем дропдауны с учётом остатков.
     * Для "откуда" (MOVE, WRITEOFF) показываем только склады/ячейки где товар есть.
     * Для "куда" (MOVE, STOCKIN) показываем все склады.
     */
    private fun applyProductAwareDropdowns(product: Product, type: DocumentType?) {
        val allWarehouses = currentSettings.warehouses.ifEmpty { AppSettings.DEFAULT_WAREHOUSES }
        val allCells = effectiveKnownCells(product)

        // Склады и ячейки где у товара есть остаток
        val stockWarehouses = product.stockRows
            .filter { it.meters > 0.0 }
            .map { it.warehouse }
            .distinct()
            .ifEmpty { allWarehouses } // если остатков нет — показываем все

        val stockCells = product.stockRows
            .filter { it.meters > 0.0 }
            .map { it.cell }
            .filter { it.isNotBlank() }
            .distinct()

        when (type) {
            DocumentType.MOVE -> {
                // "Откуда" — только склады с остатком
                configureWarehouseDropdown(binding.fromWhInput, stockWarehouses, binding.fromCellInput)
                // "Ячейка откуда" — только ячейки с остатком
                configureCellDropdown(binding.fromCellInput, stockCells.ifEmpty { allCells }, binding.toWhInput)
                // "Куда" — все склады
                configureWarehouseDropdown(binding.toWhInput, allWarehouses, binding.toCellInput)
                configureCellDropdown(binding.toCellInput, allCells, binding.moveMetersInput)
            }
            DocumentType.WRITEOFF -> {
                // "Откуда" — только склады с остатком
                configureWarehouseDropdown(binding.writeoffWhInput, stockWarehouses, binding.writeoffCellInput)
                configureCellDropdown(binding.writeoffCellInput, stockCells.ifEmpty { allCells }, binding.writeoffMetersInput)
            }
            DocumentType.STOCKIN -> {
                configureWarehouseDropdown(binding.stockinWhInput, allWarehouses, binding.stockinCellInput)
                configureCellDropdown(binding.stockinCellInput, allCells, binding.stockinMetersInput)
            }
            else -> Unit
        }
    }

    private fun applyStockSelection(row: StockRow) {
        val metersText = if (row.meters > 0.0) String.format("%.2f", row.meters) else ""
        when (viewModel.document.value?.type) {
            DocumentType.MOVE -> {
                binding.fromWhInput.setText(row.warehouse)
                binding.fromCellInput.setText(row.cell)
                binding.moveMetersInput.setText(metersText)
                binding.moveMetersInput.requestFocus()
                binding.moveMetersInput.post { binding.moveMetersInput.selectAll() }
            }
            DocumentType.WRITEOFF -> {
                binding.writeoffWhInput.setText(row.warehouse)
                binding.writeoffCellInput.setText(row.cell)
                binding.writeoffMetersInput.setText(metersText)
                binding.writeoffMetersInput.requestFocus()
                binding.writeoffMetersInput.post { binding.writeoffMetersInput.selectAll() }
            }
            DocumentType.STOCKIN -> {
                binding.stockinWhInput.setText(row.warehouse)
                binding.stockinCellInput.setText(row.cell)
                binding.stockinMetersInput.setText(metersText)
                binding.stockinMetersInput.requestFocus()
                binding.stockinMetersInput.post { binding.stockinMetersInput.selectAll() }
            }
            else -> Unit
        }
    }

    private fun writeoffAllItems() {
        val product = previewProduct ?: run {
            Toast.makeText(requireContext(), "Сначала найдите товар", Toast.LENGTH_SHORT).show()
            return
        }
        if (!documentEditable) {
            Toast.makeText(requireContext(), "Документ закрыт, сначала откройте его", Toast.LENGTH_SHORT).show()
            return
        }
        val art = binding.artInput.text.toString().trim()
        if (art.isBlank()) {
            Toast.makeText(requireContext(), "Введите артикул", Toast.LENGTH_SHORT).show()
            return
        }
        val rows = product.stockRows.filter { it.meters > 0.0 }
        if (rows.isEmpty()) {
            Toast.makeText(requireContext(), "Нет остатков для списания", Toast.LENGTH_SHORT).show()
            return
        }
        // Защита от случайного массового добавления: показываем сводку перед созданием строк
        val totalMeters = rows.sumOf { it.meters }
        val warehouseList = rows.joinToString("\n") { "  • ${it.warehouse}${if (it.cell.isNotBlank()) " / ${it.cell}" else ""}  —  ${String.format(Locale.getDefault(), "%.2f", it.meters)} м" }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Списать весь остаток?")
            .setMessage("Будет создано ${rows.size} строк, всего ${String.format(Locale.getDefault(), "%.2f", totalMeters)} м:\n\n$warehouseList\n\nОтменить можно будет только удалив строки вручную.")
            .setPositiveButton("Создать строки") { _, _ ->
                rows.forEachIndexed { index, row ->
                    val item = DocumentItem(
                        id = (System.currentTimeMillis() + index).toString(36),
                        art = art,
                        uid = product.uid,
                        charUid = product.selectedCharacteristicUid,
                        charName = product.selectedCharacteristicName,
                        timestamp = System.currentTimeMillis() + index,
                        warehouse = row.warehouse,
                        cell = row.cell,
                        meters = row.meters
                    )
                    viewModel.saveItem(item)
                }
                Toast.makeText(requireContext(), "Добавлено ${rows.size} строк списания", Toast.LENGTH_SHORT).show()
                prepareNextLine(DocumentType.WRITEOFF)
                hideKeyboard()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun saveItem() {
        val document = viewModel.document.value ?: return
        if (!documentEditable) {
            Toast.makeText(requireContext(), "Документ закрыт, сначала откройте его", Toast.LENGTH_SHORT).show()
            return
        }
        val art = binding.artInput.text.toString().trim()
        if (art.isBlank()) {
            Toast.makeText(requireContext(), "Введите артикул", Toast.LENGTH_SHORT).show()
            return
        }
        // Страховочный guard: если editingItem.art не совпадает с тем, что в поле артикула —
        // значит интерсептор переключения товара где-то пропустили (например, ручной ввод
        // без вызова поиска). Сбрасываем editingItem, чтобы не повредить старую строку.
        val editedSafe = editingItem?.takeIf { it.art.equals(art, ignoreCase = true) }
        if (editingItem != null && editedSafe == null) {
            editingItem = null
            appContainer.logAppFlow("editor_safety_guard reset_editing_item art_mismatch=${editingItem?.art}|$art")
        }
        val existing = editedSafe
        val item = when (document.type) {
            DocumentType.RECEIVE -> buildReceiveItem(existing, art)
            DocumentType.MOVE -> buildMoveItem(existing, art)
            DocumentType.WRITEOFF -> buildWriteoffItem(existing, art)
            DocumentType.STOCKIN -> buildStockinItem(existing, art)
            DocumentType.PRICE -> buildPriceItem(existing, art)
        } ?: return
        val docWarehouse = when (document.type) {
            DocumentType.WRITEOFF -> binding.writeoffWhInput.text.toString().trim()
            DocumentType.STOCKIN -> binding.stockinWhInput.text.toString().trim()
            else -> null
        }
        viewModel.saveItem(item, docWarehouse = docWarehouse)
        lifecycleScope.launch {
            if (document.type == DocumentType.RECEIVE) {
                val settings = appContainer.settingsRepository.getSettings()
                val generated = settings.prefix + settings.nextNumber.toString().padStart(4, '0')
                if (existing == null && art == generated) {
                    appContainer.settingsRepository.update { it.copy(nextNumber = it.nextNumber + 1) }
                }
            }
        }
        prepareNextLine(document.type)
        // На UROVO TSD прячем клавиатуру сразу — следующий ввод это скан, а не печать
        hideKeyboard()
        // Snackbar с номером строки и подсказкой «сканируй дальше» — кладовщик видит результат
        val totalRows = (viewModel.document.value?.items?.size ?: 0) + 1
        com.google.android.material.snackbar.Snackbar
            .make(
                binding.root,
                "✓ Строка #$totalRows сохранена  •  сканируйте следующий товар",
                com.google.android.material.snackbar.Snackbar.LENGTH_SHORT
            )
            .show()
    }

    /** Подтверждение перед удалением строки — защита от случайного нажатия */
    private fun confirmDeleteItem(item: ru.whstock.app.domain.model.DocumentItem) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Удалить строку?")
            .setMessage("Артикул ${item.art} будет удалён из документа. Это действие нельзя отменить.")
            .setPositiveButton("Удалить") { _, _ -> viewModel.deleteItem(item.id) }
            .setNegativeButton("Оставить", null)
            .show()
    }

    private fun buildReceiveItem(existing: DocumentItem?, art: String): DocumentItem? {
        if (!validateBrandField()) {
            showValidationMessage(brandInput.error?.toString() ?: "Выберите бренд из справочника 1С")
            return null
        }
        if (cutBindings.any { !validateCellField(it.cutCell) }) {
            showValidationMessage(cellValidationMessage())
            return null
        }
        val cuts = cutBindings.mapNotNull { cutBinding ->
            val warehouse = cutBinding.cutWarehouse.text.toString().trim()
            val cell = cutBinding.cutCell.text.toString().trim().uppercase()
            val meters = cutBinding.cutMeters.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.0
            if (meters <= 0.0) {
                null
            } else {
                ReceiveCut(
                    warehouse = warehouse,
                    meters = meters,
                    cell = cell
                )
            }
        }
        if (cuts.isEmpty()) {
            Toast.makeText(requireContext(), "Добавьте хотя бы один отрез", Toast.LENGTH_SHORT).show()
            return null
        }
        if (cuts.any { it.warehouse.isBlank() }) {
            Toast.makeText(requireContext(), "Укажите склад для каждого отреза", Toast.LENGTH_SHORT).show()
            return null
        }
        val composition = binding.compositionInput.text.toString().trim()
        if (!CompositionValidator.isValid(composition)) {
            Toast.makeText(requireContext(), "Сумма состава должна быть 100%", Toast.LENGTH_SHORT).show()
            return null
        }
        return baseItem(existing, art).copy(
            namePrint = binding.namePrintInput.text.toString().trim(),
            fullName = binding.fullNameInput.text.toString().trim(),
            width = binding.widthInput.text.toString().trim(),
            density = binding.densityInput.text.toString().trim(),
            brand = brandInput.text.toString().trim(),
            composition = CompositionValidator.normalize(composition),
            images = receiveImages,
            cuts = cuts
        )
    }

    private fun buildMoveItem(existing: DocumentItem?, art: String): DocumentItem? {
        val meters = binding.moveMetersInput.text.toString().replace(',', '.')
        val metersValue = TextNormalizers.toDouble(meters)
        val fromWarehouse = binding.fromWhInput.text.toString().trim()
        val fromCell = binding.fromCellInput.text.toString().trim().uppercase()
        val toWarehouse = binding.toWhInput.text.toString().trim()
        val toCell = binding.toCellInput.text.toString().trim().uppercase()
        if (metersValue <= 0.0) {
            Toast.makeText(requireContext(), "Укажите метраж > 0", Toast.LENGTH_SHORT).show()
            return null
        }
        if (fromWarehouse.isBlank() || toWarehouse.isBlank()) {
            Toast.makeText(requireContext(), "Укажите склад-источник и склад-получатель", Toast.LENGTH_SHORT).show()
            return null
        }
        val fromCellOk = validateCellField(binding.fromCellInput)
        val toCellOk = validateCellField(binding.toCellInput)
        if (!fromCellOk || !toCellOk) {
            showValidationMessage(cellValidationMessage())
            return null
        }
        if (fromCell.isNotBlank() && previewProduct != null) {
            val available = availableMeters(previewProduct?.stockRows.orEmpty(), fromWarehouse, fromCell)
            if (available <= 0.0) {
                Toast.makeText(requireContext(), "В выбранной ячейке нет доступного остатка", Toast.LENGTH_SHORT).show()
                return null
            }
            if (metersValue > available) {
                Toast.makeText(requireContext(), "Нельзя переместить больше, чем есть в выбранной ячейке", Toast.LENGTH_LONG).show()
                return null
            }
        }
        lastMoveFromWarehouse = fromWarehouse
        lastMoveFromCell = fromCell
        lastMoveToWarehouse = toWarehouse
        return baseItem(existing, art).copy(
            fromWarehouse = fromWarehouse,
            fromCell = fromCell,
            toWarehouse = toWarehouse,
            toCell = toCell,
            meters = metersValue
        )
    }

    private fun buildWriteoffItem(existing: DocumentItem?, art: String): DocumentItem? {
        val meters = binding.writeoffMetersInput.text.toString().replace(',', '.')
        val metersValue = TextNormalizers.toDouble(meters)
        val warehouse = binding.writeoffWhInput.text.toString().trim()
        val cell = binding.writeoffCellInput.text.toString().trim().uppercase()
        if (metersValue <= 0.0) {
            Toast.makeText(requireContext(), "Укажите количество > 0", Toast.LENGTH_SHORT).show()
            return null
        }
        if (warehouse.isBlank()) {
            Toast.makeText(requireContext(), "Укажите склад документа", Toast.LENGTH_SHORT).show()
            return null
        }
        if (!validateCellField(binding.writeoffCellInput)) {
            showValidationMessage(cellValidationMessage())
            return null
        }
        if (cell.isNotBlank() && previewProduct != null) {
            val available = availableMeters(previewProduct?.stockRows.orEmpty(), warehouse, cell)
            if (available <= 0.0) {
                Toast.makeText(requireContext(), "В выбранной ячейке нет остатка для списания", Toast.LENGTH_SHORT).show()
                return null
            }
            if (metersValue > available) {
                Toast.makeText(requireContext(), "Нельзя списать больше, чем есть в выбранной ячейке", Toast.LENGTH_LONG).show()
                return null
            }
        }
        lastWriteoffCell = cell
        return baseItem(existing, art).copy(
            warehouse = warehouse,
            cell = cell,
            meters = metersValue
        )
    }

    private fun buildStockinItem(existing: DocumentItem?, art: String): DocumentItem? {
        val meters = binding.stockinMetersInput.text.toString().replace(',', '.')
        val warehouse = binding.stockinWhInput.text.toString().trim()
        val cell = binding.stockinCellInput.text.toString().trim().uppercase()
        val metersValue = TextNormalizers.toDouble(meters)
        if (metersValue <= 0.0) {
            Toast.makeText(requireContext(), "Укажите количество > 0", Toast.LENGTH_SHORT).show()
            return null
        }
        if (warehouse.isBlank()) {
            Toast.makeText(requireContext(), "Укажите склад документа", Toast.LENGTH_SHORT).show()
            return null
        }
        if (!validateCellField(binding.stockinCellInput)) {
            showValidationMessage(cellValidationMessage())
            return null
        }
        return baseItem(existing, art).copy(
            warehouse = warehouse,
            cell = cell,
            meters = metersValue
        )
    }

    private fun buildPriceItem(existing: DocumentItem?, art: String): DocumentItem? {
        val newPriceRaw = binding.newPriceInput.text.toString().replace(',', '.')
        val newRub = TextNormalizers.toDouble(newPriceRaw)
        if (newRub <= 0.0) {
            Toast.makeText(requireContext(), "Введите новую цену", Toast.LENGTH_SHORT).show()
            return null
        }
        if (!editingExistingPriceItem(existing, art)) {
            Toast.makeText(requireContext(), "Сначала подтяните товар из 1С кнопкой поиска", Toast.LENGTH_SHORT).show()
            return null
        }
        val oldRubStr = binding.currentPriceInput.text.toString().trim().ifBlank {
            previewProduct?.priceRub?.toString().orEmpty()
        }
        val oldRub = TextNormalizers.toDouble(oldRubStr.replace(',', '.'))
        val snaps = PriceLineSnapshots.fromRubAmounts(newRub, oldRub, currentSettings).getOrElse { err ->
            Toast.makeText(requireContext(), err.message ?: "Проверьте курс валюты в настройках", Toast.LENGTH_LONG).show()
            return null
        }
        return baseItem(existing, art).copy(
            newPrice = snaps.rubNewFormatted,
            oldPrice = snaps.rubOldFormatted,
            priceDocCurrency = snaps.docCurrency,
            priceFxRate = snaps.fxRateFormatted,
            priceRubSnapshot = snaps.rubNewFormatted,
            priceUeSnapshot = snaps.ueNewFormatted,
            priceOldRubSnapshot = snaps.rubOldFormatted,
            priceOldUeSnapshot = snaps.ueOldFormatted
        )
    }

    private fun baseItem(existing: DocumentItem?, art: String): DocumentItem {
        val preview = previewProduct
        return DocumentItem(
            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
            art = art,
            uid = preview?.uid ?: existing?.uid,
            charUid = preview?.selectedCharacteristicUid ?: existing?.charUid,
            charName = preview?.selectedCharacteristicName ?: existing?.charName,
            timestamp = System.currentTimeMillis()
        )
    }

    private fun fillForEdit(type: DocumentType, item: DocumentItem) {
        editingItem = item
        binding.artInput.setText(item.art)
        when (type) {
            DocumentType.RECEIVE -> {
                binding.namePrintInput.setText(item.namePrint)
                binding.fullNameInput.setText(item.fullName)
                binding.widthInput.setText(item.width)
                binding.densityInput.setText(item.density)
                brandInput.setText(item.brand)
                binding.compositionInput.setText(item.composition)
                receiveImages = item.images
                renderReceivePhoto()
                cutBindings.clear()
                binding.cutContainer.removeAllViews()
                if (item.cuts.isEmpty()) addCutRow() else item.cuts.forEach { addCutRow(it) }
            }
            DocumentType.MOVE -> {
                // Сразу показываем поля — editingItem уже задан выше
                binding.moveGroup.isVisible = true
                binding.moveLockedHint?.isVisible = false
                binding.fromWhInput.setText(item.fromWarehouse)
                binding.fromCellInput.setText(item.fromCell)
                binding.toWhInput.setText(item.toWarehouse)
                binding.toCellInput.setText(item.toCell)
                binding.moveMetersInput.setText(if (item.meters > 0.0) String.format("%.2f", item.meters) else "")
                // Загружаем контекст товара: название, цена, остатки по складам
                // Поля склада/ячейки уже заполнены — bindPreview их не затрёт
                // (configureWarehouseDropdown сохраняет непустые значения)
                lifecycleScope.launch {
                    appContainer.productRepository.searchProductByCode(item.art)
                        .onSuccess { product -> bindPreview(product) }
                        // При ошибке поиска поля уже заполнены — пользователь может продолжать редактировать
                }
            }
            DocumentType.WRITEOFF -> {
                binding.writeoffWhInput.setText(item.warehouse)
                binding.writeoffCellInput.setText(item.cell)
                binding.writeoffMetersInput.setText(if (item.meters > 0.0) String.format("%.2f", item.meters) else "")
            }
            DocumentType.STOCKIN -> {
                binding.stockinWhInput.setText(item.warehouse)
                binding.stockinCellInput.setText(item.cell)
                binding.stockinMetersInput.setText(if (item.meters > 0.0) String.format("%.2f", item.meters) else "")
            }
            DocumentType.PRICE -> {
                binding.currentPriceInput.setText(item.oldPrice)
                binding.newPriceInput.setText(item.newPrice)
                updatePriceUeHint()
            }
        }
        updateSaveButton(type)
        itemAdapter?.submitList(viewModel.document.value?.items.orEmpty(), editable = documentEditable, editingItemId = item.id)
        renderCompositionHint()
        rebindInputFlow(type)
        // Прокрутим список к редактируемой строке, чтобы кладовщик видел подсвеченную позицию
        val pos = viewModel.document.value?.items?.indexOfFirst { it.id == item.id } ?: -1
        if (pos >= 0) binding.itemsList.smoothScrollToPosition(pos)
        renderEditorModeHeader()
    }

    private fun prepareNextLine(type: DocumentType) {
        editingItem = null
        previewProduct = null
        binding.productPreview.text = ""
        binding.stockPreviewList.isVisible = false
        stockPreviewAdapter.submitList(emptyList())
        binding.artInput.text?.clear()
        when (type) {
            DocumentType.RECEIVE -> {
                binding.namePrintInput.setText(currentSettings.printNameDefault)
                binding.fullNameInput.text?.clear()
                binding.widthInput.text?.clear()
                binding.densityInput.text?.clear()
                brandInput.text?.clear()
                binding.compositionInput.text?.clear()
                clearReceivePhoto()
                cutBindings.clear()
                binding.cutContainer.removeAllViews()
                addCutRow()
            }
            DocumentType.MOVE -> {
                // Прячем поля до следующего поиска товара
                binding.moveGroup.isVisible = false
                binding.moveLockedHint?.isVisible = true
                binding.fromWhInput.setText(lastMoveFromWarehouse)
                binding.fromCellInput.setText(lastMoveFromCell)
                binding.toWhInput.setText(lastMoveToWarehouse)
                binding.toCellInput.text?.clear()
                binding.moveMetersInput.text?.clear()
            }
            DocumentType.WRITEOFF -> {
                binding.writeoffCellInput.setText(lastWriteoffCell)
                binding.writeoffMetersInput.text?.clear()
            }
            DocumentType.STOCKIN -> {
                binding.stockinCellInput.text?.clear()
                binding.stockinMetersInput.text?.clear()
            }
            DocumentType.PRICE -> {
                binding.currentPriceInput.text?.clear()
                binding.newPriceInput.text?.clear()
                binding.priceUeHint.isVisible = false
            }
        }
        updateSaveButton(type)
        // Не вызываем submitList здесь — Room Flow обновит адаптер автоматически
        // через viewModel.document.collect (строка ~192). Прямой вызов здесь использовал
        // viewModel.document.value до того как DB обновилась (saveItem — асинхронная корутина),
        // что приводило к показу устаревшего (пустого) списка строк.
        requestScannerReady()
        renderCompositionHint()
        rebindInputFlow(type)
        renderEditorModeHeader()
    }

    private fun cancelEdit() {
        val type = viewModel.document.value?.type ?: return
        prepareNextLine(type)
    }

    private fun applyEditState(type: DocumentType) {
        binding.artInput.isEnabled = documentEditable
        binding.searchProductButton.isEnabled = documentEditable
        binding.stockPreviewList.alpha = if (documentEditable) 1f else 0.6f
        binding.editorInputPanel.isVisible = documentEditable
        binding.closedDocNotice.isVisible = !documentEditable
        viewModel.document.value?.let { renderClosedDocSummary(it) }
        binding.saveItemButton.isVisible = documentEditable
        binding.cancelEditButton.isVisible = documentEditable && editingItem != null
        binding.addCutButton.isVisible = documentEditable && type == DocumentType.RECEIVE

        listOf(binding.receiveGroup, binding.moveGroup, binding.writeoffGroup, binding.stockinGroup, binding.priceGroup)
            .forEach {
                setEnabledRecursively(it, documentEditable)
                it.alpha = if (documentEditable) 1f else 0.6f
            }
    }

    private fun setupEditorShortcuts() {
        bindFieldAction(binding.searchProductButton) { searchCurrentArt() }
    }

    private fun setupCompositionFormatting() {
        binding.compositionInput.doAfterTextChanged {
            if (formattingComposition) return@doAfterTextChanged
            val field = binding.compositionInput
            val current = field.text?.toString().orEmpty()
            val cursor = field.selectionStart.coerceAtLeast(0)
            val formatted = CompositionValidator.formatInput(current, cursor)
            if (formatted.text != current) {
                formattingComposition = true
                field.setText(formatted.text)
                field.setSelection(formatted.cursor.coerceAtMost(field.text?.length ?: 0))
                formattingComposition = false
            }
            renderCompositionHint()
        }
    }

    private fun moveCompositionHintUnderField() {
        val parent = binding.compositionSumHint.parent as? ViewGroup ?: return
        if (parent === binding.compositionBlock) return
        parent.removeView(binding.compositionSumHint)
        binding.compositionBlock.addView(binding.compositionSumHint)
    }

    private fun renderCompositionHint() {
        if (!binding.compositionBlock.isVisible) {
            binding.compositionSumHint.isVisible = false
            return
        }
        val hint = CompositionValidator.buildHint(binding.compositionInput.text?.toString().orEmpty())
        if (hint.isNullOrBlank()) {
            binding.compositionSumHint.isVisible = false
            return
        }
        binding.compositionSumHint.isVisible = true
        binding.compositionSumHint.text = hint
        val color = when {
            hint.startsWith("Сумма: 100") -> R.color.success
            hint.startsWith("Превышение") -> R.color.danger
            else -> R.color.warning
        }
        binding.compositionSumHint.setTextColor(ContextCompat.getColor(requireContext(), color))
    }

    private fun rebindInputFlow(type: DocumentType) {
        when (type) {
            DocumentType.RECEIVE -> bindReceiveFlow()
            DocumentType.MOVE -> bindLinearFlow(
                listOf(binding.artInput, binding.fromWhInput, binding.fromCellInput, binding.toWhInput, binding.toCellInput, binding.moveMetersInput),
                onFirst = { searchCurrentArt() },
                onLast = { saveItem() }
            )
            DocumentType.WRITEOFF -> bindLinearFlow(
                listOf(binding.artInput, binding.writeoffWhInput, binding.writeoffCellInput, binding.writeoffMetersInput),
                onFirst = { searchCurrentArt() },
                onLast = { saveItem() }
            )
            DocumentType.STOCKIN -> bindLinearFlow(
                listOf(binding.artInput, binding.stockinWhInput, binding.stockinCellInput, binding.stockinMetersInput),
                onFirst = { searchCurrentArt() },
                onLast = { saveItem() }
            )
            DocumentType.PRICE -> bindLinearFlow(
                listOf(binding.artInput, binding.newPriceInput),
                onFirst = { searchCurrentArt() },
                onLast = { saveItem() }
            )
        }
    }

    private fun bindReceiveFlow() {
        val fields = mutableListOf<EditText>()
        fields += binding.artInput
        fields += binding.namePrintInput
        if (binding.fullNameBlock.isVisible) fields += binding.fullNameInput
        if (binding.widthBlock.isVisible) fields += binding.widthInput
        if (binding.densityBlock.isVisible) fields += binding.densityInput
        if (binding.brandBlock.isVisible) fields += brandInput
        if (binding.compositionBlock.isVisible) fields += binding.compositionInput
        cutBindings.forEach { cut ->
            fields += cut.cutWarehouse
            fields += cut.cutMeters
            fields += cut.cutCell
        }
        bindLinearFlow(fields, onFirst = { searchCurrentArt() }, onLast = { saveItem() })
    }

    private fun bindLinearFlow(fields: List<EditText>, onFirst: () -> Unit, onLast: () -> Unit) {
        fields.forEachIndexed { index, field ->
            field.imeOptions = if (index == fields.lastIndex) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
            val action = when {
                index == 0 -> {
                    {
                        onFirst()
                        if (fields.size > 1) {
                            fields[1].requestFocus()
                            fields[1].setSelection(fields[1].text?.length ?: 0)
                        }
                    }
                }
                index == fields.lastIndex -> onLast
                else -> {
                    {
                        fields[index + 1].requestFocus()
                        fields[index + 1].setSelection(fields[index + 1].text?.length ?: 0)
                    }
                }
            }
            bindFieldAction(field, action)
        }
    }

    private fun bindFieldAction(view: View, action: () -> Unit) {
        when (view) {
            is TextView -> {
                view.setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE ||
                        actionId == EditorInfo.IME_ACTION_NEXT ||
                        actionId == EditorInfo.IME_ACTION_SEARCH
                    ) {
                        action()
                        true
                    } else {
                        false
                    }
                }
                view.setOnKeyListener { _, keyCode, event ->
                    if (keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP) {
                        action()
                        true
                    } else {
                        false
                    }
                }
            }
            else -> view.setOnClickListener { action() }
        }
    }

    private fun updateSaveButton(type: DocumentType) {
        binding.cancelEditButton.isVisible = documentEditable && editingItem != null
        binding.saveItemButton.text = when {
            editingItem != null -> {
                val items = viewModel.document.value?.items.orEmpty()
                val n = items.indexOfFirst { it.id == editingItem?.id } + 1
                if (n > 0) "Обновить строку #$n" else "Обновить строку"
            }
            type == DocumentType.STOCKIN -> "Оприходовать"
            type == DocumentType.PRICE -> "Провести изменение цены"
            else -> "Записать строку"
        }
    }

    private fun requestScannerReady() {
        binding.artInput.requestFocus()
        binding.artInput.setSelection(binding.artInput.text?.length ?: 0)
    }

    /* ─── Sprint 2: режим редактора + интерсептор переключения товара ─────────────────────
     * Цель — устранить ситуацию, когда пользователь редактирует строку #N (АРТ-200),
     * сканирует новый артикул АРТ-300, и приложение тихо смешивает данные двух товаров.
     * Поведение: при попытке переключиться на другой артикул в режиме редактирования или
     * незаписанной черновой строки — снимаем снапшот, очищаем форму, показываем snackbar
     * с кнопкой «Вернуться» (LENGTH_LONG ≈ 5 сек) для отмены автоматического переключения.
     */

    private enum class EditorMode { EMPTY, NEW_LINE_DRAFT, EDITING_EXISTING }

    private fun currentEditorMode(): EditorMode = when {
        editingItem != null -> EditorMode.EDITING_EXISTING
        previewProduct != null || hasAnyDraftInput() -> EditorMode.NEW_LINE_DRAFT
        else -> EditorMode.EMPTY
    }

    private fun hasAnyDraftInput(): Boolean {
        val b = _binding ?: return false
        if (!b.artInput.text.isNullOrBlank()) return true
        // Любое заполненное поле формы свидетельствует о черновой строке
        val type = viewModel.document.value?.type ?: return false
        return when (type) {
            DocumentType.RECEIVE -> {
                receiveImages.isNotEmpty() ||
                    cutBindings.any { (it.cutMeters.text?.toString()?.toDoubleOrNull() ?: 0.0) > 0.0 } ||
                    listOf(b.namePrintInput, b.fullNameInput, b.widthInput, b.densityInput, brandInput, b.compositionInput)
                        .any { !it.text.isNullOrBlank() }
            }
            DocumentType.MOVE -> listOf(b.fromWhInput, b.fromCellInput, b.toWhInput, b.toCellInput, b.moveMetersInput)
                .any { !it.text.isNullOrBlank() }
            DocumentType.WRITEOFF -> listOf(b.writeoffWhInput, b.writeoffCellInput, b.writeoffMetersInput)
                .any { !it.text.isNullOrBlank() }
            DocumentType.STOCKIN -> listOf(b.stockinWhInput, b.stockinCellInput, b.stockinMetersInput)
                .any { !it.text.isNullOrBlank() }
            DocumentType.PRICE -> !b.newPriceInput.text.isNullOrBlank()
        }
    }

    /**
     * Снапшот состояния редактора — используется для Undo при автоматическом переключении
     * на новый артикул. Хранит все поля + cuts + фото + id редактируемой строки.
     */
    private data class EditorSnapshot(
        val editingItemId: String?,
        val artText: String,
        val receiveImages: List<String>,
        val cuts: List<ReceiveCut>,
        val namePrint: String,
        val fullName: String,
        val width: String,
        val density: String,
        val brand: String,
        val composition: String,
        val moveFromWh: String,
        val moveFromCell: String,
        val moveToWh: String,
        val moveToCell: String,
        val moveMeters: String,
        val writeoffWh: String,
        val writeoffCell: String,
        val writeoffMeters: String,
        val stockinWh: String,
        val stockinCell: String,
        val stockinMeters: String,
        val newPrice: String
    )

    private fun captureEditorSnapshot(): EditorSnapshot {
        val b = binding
        val capturedCuts = cutBindings.mapNotNull { cb ->
            val m = cb.cutMeters.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.0
            if (m <= 0.0) null
            else ReceiveCut(
                warehouse = cb.cutWarehouse.text.toString().trim(),
                meters = m,
                cell = cb.cutCell.text.toString().trim().uppercase()
            )
        }
        return EditorSnapshot(
            editingItemId = editingItem?.id,
            artText = b.artInput.text?.toString().orEmpty(),
            receiveImages = receiveImages,
            cuts = capturedCuts,
            namePrint = b.namePrintInput.text?.toString().orEmpty(),
            fullName = b.fullNameInput.text?.toString().orEmpty(),
            width = b.widthInput.text?.toString().orEmpty(),
            density = b.densityInput.text?.toString().orEmpty(),
            brand = brandInput.text?.toString().orEmpty(),
            composition = b.compositionInput.text?.toString().orEmpty(),
            moveFromWh = b.fromWhInput.text?.toString().orEmpty(),
            moveFromCell = b.fromCellInput.text?.toString().orEmpty(),
            moveToWh = b.toWhInput.text?.toString().orEmpty(),
            moveToCell = b.toCellInput.text?.toString().orEmpty(),
            moveMeters = b.moveMetersInput.text?.toString().orEmpty(),
            writeoffWh = b.writeoffWhInput.text?.toString().orEmpty(),
            writeoffCell = b.writeoffCellInput.text?.toString().orEmpty(),
            writeoffMeters = b.writeoffMetersInput.text?.toString().orEmpty(),
            stockinWh = b.stockinWhInput.text?.toString().orEmpty(),
            stockinCell = b.stockinCellInput.text?.toString().orEmpty(),
            stockinMeters = b.stockinMetersInput.text?.toString().orEmpty(),
            newPrice = b.newPriceInput.text?.toString().orEmpty()
        )
    }

    private fun restoreEditorSnapshot(s: EditorSnapshot) {
        val b = _binding ?: return
        val doc = viewModel.document.value ?: return
        val originalItem = s.editingItemId?.let { id -> doc.items.firstOrNull { it.id == id } }
        editingItem = originalItem
        b.artInput.setText(s.artText)
        b.namePrintInput.setText(s.namePrint)
        b.fullNameInput.setText(s.fullName)
        b.widthInput.setText(s.width)
        b.densityInput.setText(s.density)
        brandInput.setText(s.brand)
        b.compositionInput.setText(s.composition)
        receiveImages = s.receiveImages
        renderReceivePhoto()
        cutBindings.clear()
        b.cutContainer.removeAllViews()
        if (s.cuts.isEmpty()) addCutRow() else s.cuts.forEach { addCutRow(it) }
        b.fromWhInput.setText(s.moveFromWh)
        b.fromCellInput.setText(s.moveFromCell)
        b.toWhInput.setText(s.moveToWh)
        b.toCellInput.setText(s.moveToCell)
        b.moveMetersInput.setText(s.moveMeters)
        b.writeoffWhInput.setText(s.writeoffWh)
        b.writeoffCellInput.setText(s.writeoffCell)
        b.writeoffMetersInput.setText(s.writeoffMeters)
        b.stockinWhInput.setText(s.stockinWh)
        b.stockinCellInput.setText(s.stockinCell)
        b.stockinMetersInput.setText(s.stockinMeters)
        b.newPriceInput.setText(s.newPrice)
        // MOVE — раскрыть поля если был режим редактирования
        if (originalItem != null && doc.type == DocumentType.MOVE) {
            b.moveGroup.isVisible = true
            b.moveLockedHint?.isVisible = false
        }
        updateSaveButton(doc.type)
        itemAdapter?.submitList(doc.items, editable = documentEditable, editingItemId = originalItem?.id)
        renderEditorModeHeader()
    }

    /**
     * Перехватывает попытку поиска нового артикула когда в форме уже что-то редактируется.
     * Если артикул другой — снимает снапшот и показывает snackbar с Undo.
     * Если артикул тот же или форма пустая — просто вызывает [onProceed].
     */
    private fun interceptArticleSwitch(newCode: String, onProceed: () -> Unit) {
        val mode = currentEditorMode()
        val currentArt = editingItem?.art ?: previewProduct?.articul ?: binding.artInput.text?.toString()?.trim().orEmpty()
        val sameArticle = currentArt.isNotBlank() && currentArt.equals(newCode, ignoreCase = true)
        if (sameArticle || mode == EditorMode.EMPTY) {
            onProceed()
            return
        }
        val snapshot = captureEditorSnapshot()
        val wasEditing = mode == EditorMode.EDITING_EXISTING
        val rowLabel = if (wasEditing) {
            val items = viewModel.document.value?.items.orEmpty()
            val n = items.indexOfFirst { it.id == editingItem?.id } + 1
            "строки #$n (${snapshot.artText})"
        } else {
            "незаписанной строки (${snapshot.artText.ifBlank { "—" }})"
        }
        onProceed()
        showAutoCancelSnackbar(rowLabel, snapshot)
    }

    private fun showAutoCancelSnackbar(rowLabel: String, snapshot: EditorSnapshot) {
        val root = _binding?.root ?: return
        Snackbar.make(root, "Отменено редактирование $rowLabel", Snackbar.LENGTH_LONG)
            .setAction("Вернуться") { restoreEditorSnapshot(snapshot) }
            .show()
    }

    /**
     * Шапка над панелью ввода — крупно показывает, в каком режиме работает редактор
     * и с каким артикулом. Цвета: синий = новая строка, оранжевый = редактирование,
     * серый = пустое состояние.
     */
    private fun renderEditorModeHeader() {
        val header = _binding?.editorModeHeader ?: return
        val mode = currentEditorMode()
        val art = editingItem?.art ?: previewProduct?.articul ?: ""
        when (mode) {
            EditorMode.EMPTY -> {
                header.text = "ОТСКАНИРУЙТЕ ИЛИ ВВЕДИТЕ АРТИКУЛ"
                header.setBackgroundResource(R.drawable.bg_editor_mode_header_idle)
                header.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
            }
            EditorMode.NEW_LINE_DRAFT -> {
                header.text = if (art.isNotBlank()) "НОВАЯ СТРОКА  •  $art" else "НОВАЯ СТРОКА"
                header.setBackgroundResource(R.drawable.bg_editor_mode_header_new)
                header.setTextColor(ContextCompat.getColor(requireContext(), R.color.on_primary))
            }
            EditorMode.EDITING_EXISTING -> {
                val items = viewModel.document.value?.items.orEmpty()
                val n = editingItem?.let { e -> items.indexOfFirst { it.id == e.id } + 1 } ?: 0
                val label = if (n > 0) "РЕДАКТИРУЕМ СТРОКУ #$n  •  $art" else "РЕДАКТИРУЕМ СТРОКУ  •  $art"
                header.text = label
                header.setBackgroundResource(R.drawable.bg_editor_mode_header_edit)
                header.setTextColor(ContextCompat.getColor(requireContext(), R.color.on_primary))
            }
        }
    }

    private fun applyDeleteDocButtonDangerStyle() {
        val button = binding.deleteDocButton as? com.google.android.material.button.MaterialButton ?: return
        val danger = ContextCompat.getColor(requireContext(), R.color.danger)
        button.setTextColor(danger)
        runCatching {
            button.strokeColor = android.content.res.ColorStateList.valueOf(danger)
            button.rippleColor = android.content.res.ColorStateList.valueOf(danger)
            button.iconTint = android.content.res.ColorStateList.valueOf(danger)
        }
    }

    /**
     * Прячет программную клавиатуру после сохранения строки,
     * чтобы освободить экран под сканирование следующего товара.
     */
    private fun hideKeyboard() {
        val view = activity?.currentFocus ?: binding.root
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun configureWarehouseDropdowns() {
        val warehouses = currentSettings.warehouses.ifEmpty { AppSettings.DEFAULT_WAREHOUSES }
        val cells = allowedCells()
        // MOVE: поля склада остаются пустыми до нахождения товара.
        // Если товар найден или идёт редактирование — дропдауны уже настроены через applyProductAwareDropdowns.
        val isMoveWithProduct = viewModel.document.value?.type == DocumentType.MOVE &&
            (previewProduct != null || editingItem != null)
        if (viewModel.document.value?.type != DocumentType.MOVE || isMoveWithProduct) {
            configureWarehouseDropdown(binding.fromWhInput, warehouses, binding.fromCellInput)
            configureCellDropdown(binding.fromCellInput, cells, binding.toWhInput)
            configureWarehouseDropdown(binding.toWhInput, warehouses, binding.toCellInput)
            configureCellDropdown(binding.toCellInput, cells, binding.moveMetersInput)
        }
        configureWarehouseDropdown(binding.writeoffWhInput, warehouses, binding.writeoffCellInput)
        configureCellDropdown(binding.writeoffCellInput, cells, binding.writeoffMetersInput)
        configureWarehouseDropdown(binding.stockinWhInput, warehouses, binding.stockinCellInput)
        configureCellDropdown(binding.stockinCellInput, cells, binding.stockinMetersInput)
        configureBrandDropdown()
        cutBindings.forEach { cutBinding ->
            configureWarehouseDropdown(cutBinding.cutWarehouse, warehouses, cutBinding.cutMeters)
            configureCellDropdown(cutBinding.cutCell, cells, null)
        }
    }

    private fun openReceiveCamera() {
        val permission = ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA)
        if (permission == PackageManager.PERMISSION_GRANTED) {
            launchReceiveCamera()
        } else {
            requestReceiveCameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchReceiveCamera() {
        runCatching { takeReceivePhoto.launch(null) }
            .onFailure {
                Toast.makeText(
                    requireContext(),
                    it.message ?: "Не удалось открыть камеру. Попробуйте добавить фото из файла.",
                    Toast.LENGTH_LONG
                ).show()
            }
    }

    /**
     * Ячейки как "помощник ввода": поле всегда редактируемое,
     * а список только предлагает ближайшие совпадения без блокировки клавиатуры.
     */
    private fun configureCellDropdown(field: EditText, cells: List<String>, nextField: EditText? = null) {
        // Обновляем данные всегда — это безопасно
        cellDropdownData[field.id] = cells

        // Слушатели добавляем только один раз
        if (field.id in cellDropdownConfigured) return
        cellDropdownConfigured += field.id

        val popup = ListPopupWindow(requireContext())
        popup.anchorView = field
        // ВАЖНО: modal=false — popup не перехватывает ввод и не блокирует редактирование поля.
        popup.isModal = false
        popup.width = field.width.takeIf { it > 0 } ?: ListPopupWindow.WRAP_CONTENT

        fun currentCells() = cellDropdownData[field.id] ?: emptyList()

        fun filtered(query: String): List<String> {
            val src = currentCells()
            return if (query.isBlank()) src
            else src.filter { it.startsWith(query, ignoreCase = true) }
                .ifEmpty { src.filter { it.contains(query, ignoreCase = true) } }
        }

        fun refresh(fromUserTyping: Boolean) {
            if (!documentEditable) {
                popup.dismiss()
                return
            }
            val query = field.text?.toString().orEmpty()
            field.error = null
            // Во время ввода показываем только релевантные подсказки, а не полный список.
            if (fromUserTyping && query.isBlank()) {
                popup.dismiss()
                return
            }
            val list = filtered(query)
            popup.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, list))
            val exactMatch = list.any { it.equals(query, ignoreCase = true) }
            if (list.isNotEmpty() && !exactMatch) popup.show() else popup.dismiss()
            if (fromUserTyping && query.isNotBlank() && list.isEmpty()) {
                field.error = "Ячейка не найдена в 1С"
            }
        }

        popup.setOnItemClickListener { _, _, position, _ ->
            val selected = filtered(field.text?.toString().orEmpty()).getOrNull(position)
                ?: return@setOnItemClickListener
            field.setText(selected)
            field.setSelection(selected.length)
            popup.dismiss()
            nextField?.requestFocus()
            nextField?.setSelection(nextField.text?.length ?: 0)
        }

        field.doAfterTextChanged {
            if (field.hasFocus()) refresh(fromUserTyping = true)
        }
        field.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                refresh(fromUserTyping = false)
            } else {
                popup.dismiss()
                val value = field.text?.toString().orEmpty().trim()
                field.error = when {
                    value.isBlank() -> null
                    currentCells().isEmpty() -> "Синхронизируйте ячейки из 1С"
                    currentCells().none { it.equals(value, ignoreCase = true) } -> "Ячейка не найдена в 1С"
                    else -> null
                }
            }
        }
        field.setOnTouchListener { _, _ ->
            if (field.hasFocus()) refresh(fromUserTyping = false)
            false
        }
    }

    private fun configureBrandDropdown() {
        val field = brandInput
        if (brandDropdownConfigured) {
            BrandFieldHelper.configure(field, allowedBrands())
            return
        }
        brandDropdownConfigured = true
        BrandFieldHelper.configure(field, allowedBrands()) {
            binding.compositionInput.requestFocus()
        }

        field.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                if (documentEditable && binding.brandBlock.isVisible) field.showDropDown()
            } else {
                field.dismissDropDown()
                validateBrandField()
            }
        }
        field.doAfterTextChanged {
            if (field.hasFocus()) field.error = null
        }
    }

    private fun configureWarehouseDropdown(field: EditText, warehouses: List<String>, nextField: EditText? = null) {
        val dropdown = field as? AutoCompleteTextView ?: return
        val currentValue = dropdown.text?.toString().orEmpty()
        val showDropdown = {
            if (documentEditable) {
                dropdown.post { dropdown.showDropDown() }
            }
        }
        dropdown.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, warehouses))
        dropdown.threshold = 0
        dropdown.keyListener = null
        dropdown.inputType = 0
        dropdown.isCursorVisible = false
        dropdown.setOnClickListener { showDropdown() }
        dropdown.setOnTouchListener { _, _ ->
            showDropdown()
            false
        }
        dropdown.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) showDropdown()
        }
        dropdown.setOnItemClickListener { _, _, _, _ ->
            nextField?.requestFocus()
            nextField?.setSelection(nextField.text?.length ?: 0)
        }
        when {
            currentValue.isNotBlank() -> dropdown.setText(currentValue, false)
            warehouses.isNotEmpty() -> dropdown.setText(warehouses.first(), false)
        }
    }

    private fun setEnabledRecursively(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                setEnabledRecursively(view.getChildAt(index), enabled)
            }
        }
    }

    private fun isCellAllowed(cell: String): Boolean {
        if (cell.isBlank()) return true
        return allowedCells().any { it.equals(cell, ignoreCase = true) }
    }

    private fun allowedCells(): List<String> {
        val productCells = previewProduct?.stockRows.orEmpty().map { it.cell }
        val editedCells = editingItem?.let { item ->
            listOf(item.cell, item.fromCell, item.toCell) + item.cuts.map { it.cell }
        }.orEmpty()
        return effectiveKnownCells(previewProduct, productCells + editedCells)
    }

    private fun allowedBrands(): List<String> {
        return DemoReferenceResolver.effectiveKnownBrands(currentSettings, previewProduct)
    }

    private fun validateCellField(field: EditText): Boolean {
        val cell = field.text?.toString().orEmpty().trim()
        field.error = null
        if (cell.isBlank()) return true
        val cells = allowedCells()
        if (cells.isEmpty()) {
            field.error = cellValidationMessage()
            return false
        }
        if (cells.none { it.equals(cell, ignoreCase = true) }) {
            field.error = cellValidationMessage()
            return false
        }
        return true
    }

    private fun validateBrandField(): Boolean {
        val brand = brandInput.text?.toString().orEmpty().trim()
        brandInput.error = null
        if (!binding.brandBlock.isVisible || brand.isBlank()) return true
        return when (val result = BrandRules.validate(brand, allowedBrands(), currentSettings.allowNewBrands)) {
            is BrandRules.Result.Valid -> {
                if (result.value != brand) {
                    brandInput.setText(result.value)
                    brandInput.setSelection(result.value.length)
                }
                true
            }
            is BrandRules.Result.Invalid -> {
                brandInput.error = result.message
                false
            }
        }
    }

    private fun availableMeters(rows: List<StockRow>, warehouse: String, cell: String): Double {
        return rows.filter {
            it.warehouse.equals(warehouse, ignoreCase = true) &&
                it.cell.equals(cell, ignoreCase = true)
        }.sumOf { it.meters }
    }

    private fun editingExistingPriceItem(existing: DocumentItem?, art: String): Boolean {
        return existing != null || previewProduct?.articul?.equals(art, ignoreCase = true) == true
    }

    private fun rememberKnownCells(rows: List<StockRow>) {
        val cells = rows.map { it.cell.trim().uppercase() }.filter { it.isNotBlank() }.distinct()
        if (cells.isEmpty()) return
        lifecycleScope.launch {
            val merged = (currentSettings.knownCells + cells)
                .map { it.trim().uppercase() }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
            if (merged != currentSettings.knownCells) {
                appContainer.settingsRepository.update { it.copy(knownCells = merged) }
            }
        }
    }

    private fun effectiveKnownCells(
        product: Product?,
        extraCells: List<String> = emptyList()
    ): List<String> = DemoReferenceResolver.effectiveKnownCells(currentSettings, product, extraCells)

    private fun cellValidationMessage(): String =
        "Ячейка не найдена в справочнике. Обновите справочники или включите демо-ячейки."

    private fun showValidationMessage(message: String) {
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
    }

    private fun showAuditDialog() {
        val items = viewModel.audit.value
        if (items.isEmpty()) {
            Toast.makeText(requireContext(), "История документа пока пуста", Toast.LENGTH_SHORT).show()
            return
        }
        val lines = items.map { record ->
            val at = auditDateFormat.format(Date(record.createdAt))
            val details = record.payloadJson.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
            "$at  ${record.employeeName}: ${record.action}$details"
        }.toTypedArray()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("История документа")
            .setItems(lines, null)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun applySettingsFieldVisibility(settings: AppSettings) {
        binding.fullNameBlock.isVisible = settings.showFullName
        binding.widthBlock.isVisible = settings.showWidth
        binding.densityBlock.isVisible = settings.showDensity
        binding.brandBlock.isVisible = settings.showBrand
        binding.compositionBlock.isVisible = settings.showComposition
        if (!settings.showComposition) {
            binding.compositionSumHint.isVisible = false
        }
        viewModel.document.value?.type?.let { type -> rebindInputFlow(type) }
    }

    private fun printItem(type: DocumentType, item: DocumentItem) {
        lifecycleScope.launch {
            val result = when (type) {
                DocumentType.RECEIVE -> appContainer.printRepository.printWarehouseLabel(
                    articul = item.art,
                    brand = item.brand,
                    composition = item.composition,
                    width = item.width,
                    density = item.density,
                    priceRub = previewProduct?.priceRub ?: 0.0,
                    ean13 = item.art,
                    charName = item.charName.orEmpty(),
                    stockRows = item.cuts.map {
                        PrintStockRowPayload(it.warehouse, it.cell, it.meters, it.meters)
                    }
                )
                else -> appContainer.printRepository.printWarehouseLabel(
                    articul = item.art,
                    brand = item.brand,
                    composition = item.composition,
                    width = item.width,
                    density = item.density,
                    priceRub = previewProduct?.priceRub ?: 0.0,
                    ean13 = item.art,
                    charName = item.charName.orEmpty(),
                    stockRows = listOf(
                        PrintStockRowPayload(
                            warehouse = item.warehouse.ifBlank { item.fromWarehouse },
                            cell = item.cell.ifBlank { item.fromCell },
                            meters = item.meters,
                            qty = item.meters
                        )
                    )
                )
            }
            Toast.makeText(
                requireContext(),
                result.getOrNull()?.message
                    ?: result.exceptionOrNull()?.message
                    ?: getString(R.string.error_print_failed),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun applyReceivePhoto(dataUrl: String) {
        receiveImages = listOf(dataUrl)
        renderReceivePhoto()
        Toast.makeText(requireContext(), "Фото приёмки добавлено", Toast.LENGTH_SHORT).show()
    }

    private fun clearReceivePhoto() {
        receiveImages = emptyList()
        renderReceivePhoto()
    }

    private fun renderReceivePhoto() {
        binding.receivePhotoStatus.text = if (receiveImages.isEmpty()) "Фото приёмки отсутствует" else "Фото приёмки: ${receiveImages.size}"
        binding.clearReceivePhotoButton.isEnabled = receiveImages.isNotEmpty()
        if (receiveImages.isEmpty()) {
            receivePhotoJob?.cancel()
            binding.receivePhotoPreview.setImageDrawable(null)
            binding.receivePhotoPreview.isVisible = false
            return
        }

        receivePhotoJob?.cancel()
        binding.receivePhotoStatus.text = "Фото приёмки: загрузка..."
        receivePhotoJob = viewLifecycleOwner.lifecycleScope.launch {
            val bitmap = ImagePayloads.loadPreviewBitmap(receiveImages.first())
            if (_binding == null) return@launch
            if (bitmap != null) {
                binding.receivePhotoPreview.setImageBitmap(bitmap)
                binding.receivePhotoPreview.isVisible = true
                binding.receivePhotoStatus.text = "Фото приёмки: ${receiveImages.size}"
            } else {
                binding.receivePhotoPreview.setImageDrawable(null)
                binding.receivePhotoPreview.isVisible = false
                binding.receivePhotoStatus.text = "Фото приёмки сохранено, но предпросмотр недоступен"
            }
        }
    }

    private fun renderClosedDocSummary(document: WarehouseDocument) {
        if (document.status != DocumentStatus.CLOSED || document.items.isEmpty()) {
            binding.closedDocSummary?.isVisible = false
            return
        }
        val items = document.items
        val lines = mutableListOf<String>()
        lines += "Позиций: ${items.size}"
        when (document.type) {
            DocumentType.RECEIVE -> {
                val totalCuts = items.sumOf { it.cuts.size }
                val totalMeters = items.flatMap { it.cuts }.sumOf { it.meters }
                lines += "Отрезов: $totalCuts"
                lines += "Метров: ${String.format("%.2f", totalMeters)}"
            }
            DocumentType.MOVE, DocumentType.WRITEOFF, DocumentType.STOCKIN -> {
                val totalMeters = items.sumOf { it.meters }
                lines += "Метров: ${String.format("%.2f", totalMeters)}"
            }
            DocumentType.PRICE -> {
                val uniqueArticles = items.map { it.art }.distinct().size
                lines += "Артикулов: $uniqueArticles"
            }
        }
        binding.closedDocSummary?.text = lines.joinToString(" | ")
        binding.closedDocSummary?.isVisible = true
    }

    override fun onDestroyView() {
        receivePhotoJob?.cancel()
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_DOC_ID = "arg_doc_id"

        fun newInstance(docId: String) = DocumentEditorFragment().apply {
            arguments = Bundle().apply { putString(ARG_DOC_ID, docId) }
        }
    }
}
