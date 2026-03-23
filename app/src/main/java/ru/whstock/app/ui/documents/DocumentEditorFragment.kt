package ru.whstock.app.ui.documents

import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import ru.whstock.app.R
import ru.whstock.app.core.common.CompositionValidator
import ru.whstock.app.core.common.ImagePayloads
import ru.whstock.app.core.common.TextNormalizers
import ru.whstock.app.data.api.PrintStockRowPayload
import ru.whstock.app.databinding.FragmentDocumentEditorBinding
import ru.whstock.app.databinding.ItemReceiveCutInputBinding
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.ReceiveCut
import ru.whstock.app.domain.model.StockRow
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.adapter.DocumentItemAdapter
import ru.whstock.app.ui.adapter.StockRowAdapter
import ru.whstock.app.ui.appContainer
import ru.whstock.app.core.scanner.ScanConsumer

class DocumentEditorFragment : Fragment(), ScanConsumer {
    private var _binding: FragmentDocumentEditorBinding? = null
    private val binding get() = _binding!!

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
    private var lastMoveFromWarehouse: String = ""
    private var lastMoveFromCell: String = ""
    private var lastMoveToWarehouse: String = ""
    private var lastWriteoffCell: String = ""
    private var formattingComposition = false

    private val takeReceivePhoto = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        bitmap ?: return@registerForActivityResult
        lifecycleScope.launch {
            runCatching { ImagePayloads.bitmapToDataUrl(bitmap) }
                .onSuccess { applyReceivePhoto(it) }
                .onFailure {
                    Toast.makeText(requireContext(), it.message ?: "Не удалось подготовить фото", Toast.LENGTH_LONG).show()
                }
        }
    }

    private val pickReceivePhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        lifecycleScope.launch {
            runCatching { ImagePayloads.uriToDataUrl(requireContext(), uri) }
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
        binding.itemsList.layoutManager = LinearLayoutManager(requireContext())
        binding.docBackButton.setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }

        binding.searchProductButton.setOnClickListener { searchCurrentArt() }
        binding.addCutButton.setOnClickListener { addCutRow() }
        binding.saveItemButton.setOnClickListener { saveItem() }
        binding.cancelEditButton.setOnClickListener { cancelEdit() }
        binding.completeDocButton.setOnClickListener { viewModel.closeOrReopen() }
        binding.syncDocButton.setOnClickListener {
            viewModel.queueSync()
            Toast.makeText(requireContext(), "Документ поставлен в очередь на отправку", Toast.LENGTH_SHORT).show()
        }
        binding.deleteDocButton.setOnClickListener {
            viewModel.deleteDocument { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }
        binding.receivePhotoCameraButton.setOnClickListener { takeReceivePhoto.launch(null) }
        binding.receivePhotoFileButton.setOnClickListener { pickReceivePhoto.launch("image/*") }
        binding.clearReceivePhotoButton.setOnClickListener { clearReceivePhoto() }
        binding.writeoffAllButton?.setOnClickListener { writeoffAllItems() }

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
    }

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
        documentEditable = document.status == DocumentStatus.ACTIVE
        binding.docName.text = document.name
        binding.docStatus.text = buildStatusText(document)
        binding.docCounter.text = "Записей: ${document.items.size}"
        binding.itemsEmptyView.isVisible = document.items.isEmpty()
        binding.completeDocButton.text = if (documentEditable) "Завершить документ" else "Открыть документ"
        renderGroups(document.type)
        if (itemAdapter == null || itemAdapterType() != document.type) {
            itemAdapter = DocumentItemAdapter(
                type = document.type,
                onEdit = { fillForEdit(document.type, it) },
                onDelete = { item -> viewModel.deleteItem(item.id) },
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
        if (document.type == DocumentType.MOVE && editingItem == null) {
            if (lastMoveFromWarehouse.isNotBlank()) binding.fromWhInput.setText(lastMoveFromWarehouse)
            if (lastMoveFromCell.isNotBlank()) binding.fromCellInput.setText(lastMoveFromCell)
            if (lastMoveToWarehouse.isNotBlank()) binding.toWhInput.setText(lastMoveToWarehouse)
        }
        if (document.type == DocumentType.WRITEOFF && editingItem == null && lastWriteoffCell.isNotBlank()) {
            binding.writeoffCellInput.setText(lastWriteoffCell)
        }
        configureWarehouseDropdowns()
    }

    private fun buildStatusText(document: WarehouseDocument): String {
        val docState = if (document.status.name == "ACTIVE") "Открыт" else "Завершён"
        val syncState = when (document.syncState) {
            SyncState.NONE -> "не отправлен"
            SyncState.PENDING -> "в очереди"
            SyncState.SENT -> "проведён в 1С"
            SyncState.ERROR -> "ошибка отправки"
        }
        return "Статус: $docState, синхронизация: $syncState"
    }

    private fun itemAdapterType(): DocumentType? = viewModel.document.value?.type

    private fun renderGroups(type: DocumentType) {
        binding.receiveGroup.isVisible = type == DocumentType.RECEIVE
        binding.moveGroup.isVisible = type == DocumentType.MOVE
        binding.writeoffGroup.isVisible = type == DocumentType.WRITEOFF
        binding.stockinGroup.isVisible = type == DocumentType.STOCKIN
        binding.priceGroup.isVisible = type == DocumentType.PRICE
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
        viewModel.document.value?.type?.let { type -> rebindInputFlow(type) }
    }

    private fun searchCurrentArt() {
        val art = binding.artInput.text.toString().trim()
        if (art.isBlank()) return
        lifecycleScope.launch {
            val result = appContainer.productRepository.searchProductByCode(art)
            result.onSuccess { product ->
                if (product.characteristics.size > 1) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle("Выберите характеристику")
                        .setItems(product.characteristics.map { it.name }.toTypedArray()) { _, which ->
                            val selected = product.characteristics[which]
                            bindPreview(
                                product.copy(
                                    selectedCharacteristicUid = selected.uid,
                                    selectedCharacteristicName = selected.name,
                                    priceRub = selected.priceRub,
                                    stockRows = selected.stockRows
                                )
                            )
                        }
                        .show()
                } else {
                    bindPreview(product)
                }
            }.onFailure {
                Toast.makeText(requireContext(), it.message ?: "Ошибка поиска", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun bindPreview(product: Product) {
        rememberKnownCells(product.stockRows)
        previewProduct = product
        binding.artInput.setText(product.articul)
        val totalMeters = product.stockRows.sumOf { it.meters }
        binding.productPreview.text =
            "${product.name.ifBlank { product.articul }} • ${String.format("%.2f ₽", product.priceRub)} • ${String.format("%.2f", totalMeters)} м"
        binding.currentPriceInput.setText(product.priceRub.toString())
        stockPreviewAdapter.submitList(product.stockRows.sortedByDescending { it.meters })
        when (viewModel.document.value?.type) {
            DocumentType.RECEIVE -> binding.namePrintInput.requestFocus()
            DocumentType.MOVE -> binding.fromWhInput.requestFocus()
            DocumentType.WRITEOFF -> if (binding.writeoffWhInput.text.isNullOrBlank()) binding.writeoffWhInput.requestFocus() else binding.writeoffCellInput.requestFocus()
            DocumentType.STOCKIN -> if (binding.stockinWhInput.text.isNullOrBlank()) binding.stockinWhInput.requestFocus() else binding.stockinCellInput.requestFocus()
            DocumentType.PRICE -> binding.newPriceInput.requestFocus()
            null -> Unit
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
                meters = String.format("%.2f", row.meters)
            )
            viewModel.saveItem(item)
        }
        Toast.makeText(requireContext(), "Добавлено ${rows.size} строк списания", Toast.LENGTH_SHORT).show()
        prepareNextLine(DocumentType.WRITEOFF)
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
        val existing = editingItem
        val item = when (document.type) {
            DocumentType.RECEIVE -> buildReceiveItem(existing, art)
            DocumentType.MOVE -> buildMoveItem(existing, art)
            DocumentType.WRITEOFF -> buildWriteoffItem(existing, art)
            DocumentType.STOCKIN -> buildStockinItem(existing, art)
            DocumentType.PRICE -> buildPriceItem(existing, art)
        } ?: return
        viewModel.saveItem(item)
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
        Toast.makeText(requireContext(), "Строка сохранена", Toast.LENGTH_SHORT).show()
    }

    private fun buildReceiveItem(existing: DocumentItem?, art: String): DocumentItem? {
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
        if (cuts.any { !isCellAllowed(it.cell) }) {
            Toast.makeText(requireContext(), "Одна из ячеек не входит в справочник. Разрешите новые ячейки в настройках или исправьте значение", Toast.LENGTH_LONG).show()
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
            brand = binding.brandInput.text.toString().trim(),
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
        if (!isCellAllowed(fromCell) || !isCellAllowed(toCell)) {
            Toast.makeText(requireContext(), "Проверьте ячейки: они должны быть в справочнике или разрешите новые в настройках", Toast.LENGTH_LONG).show()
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
            meters = meters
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
        if (!isCellAllowed(cell)) {
            Toast.makeText(requireContext(), "Указанной ячейки нет в справочнике", Toast.LENGTH_SHORT).show()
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
        lifecycleScope.launch { appContainer.documentRepository.setDocWarehouse(viewModel.docId.value.orEmpty(), warehouse) }
        return baseItem(existing, art).copy(
            warehouse = warehouse,
            cell = cell,
            meters = meters
        )
    }

    private fun buildStockinItem(existing: DocumentItem?, art: String): DocumentItem? {
        val meters = binding.stockinMetersInput.text.toString().replace(',', '.')
        val warehouse = binding.stockinWhInput.text.toString().trim()
        val cell = binding.stockinCellInput.text.toString().trim().uppercase()
        if (TextNormalizers.toDouble(meters) <= 0.0) {
            Toast.makeText(requireContext(), "Укажите количество > 0", Toast.LENGTH_SHORT).show()
            return null
        }
        if (warehouse.isBlank()) {
            Toast.makeText(requireContext(), "Укажите склад документа", Toast.LENGTH_SHORT).show()
            return null
        }
        if (!isCellAllowed(cell)) {
            Toast.makeText(requireContext(), "Указанной ячейки нет в справочнике", Toast.LENGTH_SHORT).show()
            return null
        }
        lifecycleScope.launch { appContainer.documentRepository.setDocWarehouse(viewModel.docId.value.orEmpty(), warehouse) }
        return baseItem(existing, art).copy(
            warehouse = warehouse,
            cell = cell,
            meters = meters
        )
    }

    private fun buildPriceItem(existing: DocumentItem?, art: String): DocumentItem? {
        val newPrice = binding.newPriceInput.text.toString().replace(',', '.')
        if (TextNormalizers.toDouble(newPrice) <= 0.0) {
            Toast.makeText(requireContext(), "Введите новую цену", Toast.LENGTH_SHORT).show()
            return null
        }
        if (!editingExistingPriceItem(existing, art)) {
            Toast.makeText(requireContext(), "Сначала подтяните товар из 1С кнопкой поиска", Toast.LENGTH_SHORT).show()
            return null
        }
        return baseItem(existing, art).copy(
            newPrice = newPrice,
            oldPrice = binding.currentPriceInput.text.toString().trim().ifBlank { previewProduct?.priceRub?.toString().orEmpty() }
        )
    }

    private fun baseItem(existing: DocumentItem?, art: String): DocumentItem {
        val preview = previewProduct
        return DocumentItem(
            id = existing?.id ?: System.currentTimeMillis().toString(36),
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
                binding.brandInput.setText(item.brand)
                binding.compositionInput.setText(item.composition)
                receiveImages = item.images
                renderReceivePhoto()
                cutBindings.clear()
                binding.cutContainer.removeAllViews()
                if (item.cuts.isEmpty()) addCutRow() else item.cuts.forEach { addCutRow(it) }
            }
            DocumentType.MOVE -> {
                binding.fromWhInput.setText(item.fromWarehouse)
                binding.fromCellInput.setText(item.fromCell)
                binding.toWhInput.setText(item.toWarehouse)
                binding.toCellInput.setText(item.toCell)
                binding.moveMetersInput.setText(item.meters)
            }
            DocumentType.WRITEOFF -> {
                binding.writeoffWhInput.setText(item.warehouse)
                binding.writeoffCellInput.setText(item.cell)
                binding.writeoffMetersInput.setText(item.meters)
            }
            DocumentType.STOCKIN -> {
                binding.stockinWhInput.setText(item.warehouse)
                binding.stockinCellInput.setText(item.cell)
                binding.stockinMetersInput.setText(item.meters)
            }
            DocumentType.PRICE -> {
                binding.currentPriceInput.setText(item.oldPrice)
                binding.newPriceInput.setText(item.newPrice)
            }
        }
        updateSaveButton(type)
        itemAdapter?.submitList(viewModel.document.value?.items.orEmpty(), editable = documentEditable, editingItemId = item.id)
        renderCompositionHint()
        rebindInputFlow(type)
    }

    private fun prepareNextLine(type: DocumentType) {
        editingItem = null
        previewProduct = null
        binding.productPreview.text = ""
        stockPreviewAdapter.submitList(emptyList())
        binding.artInput.text?.clear()
        when (type) {
            DocumentType.RECEIVE -> {
                binding.namePrintInput.setText(currentSettings.printNameDefault)
                binding.fullNameInput.text?.clear()
                binding.widthInput.text?.clear()
                binding.densityInput.text?.clear()
                binding.brandInput.text?.clear()
                binding.compositionInput.text?.clear()
                clearReceivePhoto()
                cutBindings.clear()
                binding.cutContainer.removeAllViews()
                addCutRow()
            }
            DocumentType.MOVE -> {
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
            }
        }
        updateSaveButton(type)
        itemAdapter?.submitList(viewModel.document.value?.items.orEmpty(), editable = documentEditable, editingItemId = null)
        requestScannerReady()
        renderCompositionHint()
        rebindInputFlow(type)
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
        if (binding.brandBlock.isVisible) fields += binding.brandInput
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
            editingItem != null -> "Обновить строку"
            type == DocumentType.STOCKIN -> "Оприходовать"
            type == DocumentType.PRICE -> "Провести изменение цены"
            else -> "Записать строку"
        }
    }

    private fun requestScannerReady() {
        binding.artInput.requestFocus()
        binding.artInput.setSelection(binding.artInput.text?.length ?: 0)
    }

    private fun configureWarehouseDropdowns() {
        val warehouses = currentSettings.warehouses.ifEmpty { AppSettings.DEFAULT_WAREHOUSES }
        configureWarehouseDropdown(binding.fromWhInput, warehouses, binding.fromCellInput)
        configureWarehouseDropdown(binding.toWhInput, warehouses, binding.toCellInput)
        configureWarehouseDropdown(binding.writeoffWhInput, warehouses, binding.writeoffCellInput)
        configureWarehouseDropdown(binding.stockinWhInput, warehouses, binding.stockinCellInput)
        cutBindings.forEach { cutBinding ->
            configureWarehouseDropdown(cutBinding.cutWarehouse, warehouses, cutBinding.cutMeters)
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
        if (currentSettings.allowNewCells || currentSettings.knownCells.isEmpty()) return true
        return currentSettings.knownCells.any { it.equals(cell, ignoreCase = true) }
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
                            meters = TextNormalizers.toDouble(item.meters),
                            qty = TextNormalizers.toDouble(item.meters)
                        )
                    )
                )
            }
            Toast.makeText(requireContext(), if (result.isSuccess) "Печать отправлена" else result.exceptionOrNull()?.message, Toast.LENGTH_LONG).show()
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
        binding.receivePhotoStatus.text = "Фото приёмки: ${receiveImages.size}\nЗагрузка предпросмотра..."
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
