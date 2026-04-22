package ru.whstock.app.ui.product

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.whstock.app.MainActivity
import ru.whstock.app.R
import ru.whstock.app.ui.showCharacteristicPicker
import ru.whstock.app.core.common.CompositionValidator
import ru.whstock.app.core.common.ImagePayloads
import ru.whstock.app.core.common.TextNormalizers
import ru.whstock.app.core.common.WarehouseNames
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.core.scanner.ScanConsumer
import ru.whstock.app.databinding.DialogInlineEditBinding
import ru.whstock.app.databinding.DialogStockRowEditBinding
import ru.whstock.app.databinding.FragmentProductCardBinding
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.StockRow
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.PriceLineSnapshots
import ru.whstock.app.domain.usecase.AutoDocumentGenerator
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.adapter.StockRowAdapter
import ru.whstock.app.ui.appContainer
import kotlin.math.ceil
import kotlin.math.roundToInt

class ProductCardFragment : Fragment(), ScanConsumer {
    private var _binding: FragmentProductCardBinding? = null
    private val binding get() = _binding!!

    private val mainViewModel by activityViewModels<MainViewModel> { MainViewModel.factory(appContainer) }
    private val stockAdapter by lazy { StockRowAdapter { row -> maybeEditStockRow(row) } }

    private var photoIndex = 0
    private var renderedPhotoSources: List<String> = emptyList()
    private var photoStatusBase = ""
    private var photoLoadJob: Job? = null
    private var autoCloseJob: Job? = null
    private var currentSettings: AppSettings = AppSettings()
    private var syncInFlight = false

    // Фото раскрывается только по нажатию (не тормозит загрузку основной информации)
    private var photoExpanded = false

    private val takeProductPhoto = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        bitmap ?: return@registerForActivityResult
        lifecycleScope.launch {
            runCatching { ImagePayloads.saveToFile(requireContext(), bitmap, cropSquare = true) }
                .onSuccess { applyPickedPhoto(it) }
                .onFailure {
                    Toast.makeText(requireContext(), it.message ?: "Не удалось подготовить фото", Toast.LENGTH_LONG).show()
                }
        }
    }

    private val pickProductFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        lifecycleScope.launch {
            runCatching { ImagePayloads.saveToFile(requireContext(), uri, cropSquare = true) }
                .onSuccess { applyPickedPhoto(it) }
                .onFailure {
                    Toast.makeText(requireContext(), it.message ?: "Не удалось загрузить фото", Toast.LENGTH_LONG).show()
                }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentProductCardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.stockList.layoutManager = LinearLayoutManager(requireContext())
        binding.stockList.adapter = stockAdapter

        binding.closeButton.setSafeOnClickListener { closeCard() }
        binding.managerButton.setSafeOnClickListener { (requireActivity() as MainActivity).showLoginDialog(customerMode = true) }

        // Фото открывается по нажатию на строку заголовка
        binding.photoToggleRow?.setOnClickListener { togglePhotoSection() }
        binding.exitCustomerManagerButton.setSafeOnClickListener {
            mainViewModel.enableTemporaryManagerMode(false)
            renderManagerState()
        }
        binding.keepOpenButton.setSafeOnClickListener { pauseAutoClose() }
        binding.printLabelButton.setSafeOnClickListener { printClientLabel() }
        binding.printHangerButton.setSafeOnClickListener { printHanger() }
        binding.syncButton.setSafeOnClickListener { syncProduct() }
        binding.editButton.setSafeOnClickListener { editProduct() }
        binding.addStockButton.setSafeOnClickListener { editStockRow(null) }
        binding.photoCameraButton.setSafeOnClickListener { takeProductPhoto.launch(null) }
        binding.photoFileButton.setSafeOnClickListener { pickProductFile.launch("image/*") }
        binding.clearPhotoButton.setSafeOnClickListener { clearPendingPhoto() }
        binding.photoPrevButton.setSafeOnClickListener { shiftPhoto(-1) }
        binding.photoNextButton.setSafeOnClickListener { shiftPhoto(1) }
        setupInlineEditors()

        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    closeCard()
                }
            }
        )

        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.currentProduct.collect { product ->
                product?.let(::renderProduct)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.managerLoggedIn.collect { renderManagerState() }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.temporaryManagerMode.collect { renderManagerState() }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.currentProductDirty.collect { renderManagerState() }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            appContainer.settingsRepository.settingsFlow.collect { settings ->
                currentSettings = settings
                applyFieldVisibility(settings)
                mainViewModel.currentProduct.value?.let(::renderProduct)
            }
        }
    }

    override fun onScan(code: String) {
        if (isManagerMode()) {
            Toast.makeText(requireContext(), "Сканирование отключено, пока открыт менеджерский режим", Toast.LENGTH_SHORT).show()
            return
        }
        searchAndShow(code)
    }

    private fun renderProduct(product: Product) {
        rememberKnownCells(product.stockRows)
        applyFieldVisibility(currentSettings)
        binding.productName.text = product.namePrint.ifBlank { product.name.ifBlank { product.articul } }
        binding.priceRub.text = if (product.priceRub > 0) String.format("%.2f ₽", product.priceRub) else "Цена не указана"
        binding.articulValue.text = "Артикул: ${product.articul}"
        binding.widthValue.text = "Ширина: ${product.width.ifBlank { "—" }}"
        binding.compValue.text = "Состав: ${product.composition.ifBlank { "—" }}"
        binding.brandValue.text = "Бренд: ${product.brand.ifBlank { "—" }}"
        binding.densityValue.text = "Плотность: ${product.density.ifBlank { "—" }}"
        binding.charValue.text = "Характеристика: ${product.selectedCharacteristicName ?: "—"}"
        binding.charValue.isVisible = !product.selectedCharacteristicName.isNullOrBlank()
        binding.stockSummary.text = buildStockSummary(product.stockRows)
        stockAdapter.submitList(product.stockRows.sortedByDescending { it.meters })
        renderPhotoGallery(product)
        renderManagerState()
    }

    private fun buildStockSummary(rows: List<StockRow>): String {
        if (rows.isEmpty()) {
            return "Остатки не найдены"
        }
        val totalMeters = rows.sumOf { it.meters }
        return "Складских строк: ${rows.size} • общий метраж ${String.format("%.2f", totalMeters)} м"
    }

    private fun renderManagerState() {
        if (_binding == null) return
        val product = mainViewModel.currentProduct.value
        val persistentManager = mainViewModel.managerLoggedIn.value
        val temporaryManager = mainViewModel.temporaryManagerMode.value
        val managerVisible = persistentManager || temporaryManager
        val dirty = mainViewModel.currentProductDirty.value

        binding.managerStateCard.isVisible = managerVisible
        binding.managerStateTitle.text = if (persistentManager) "Режим менеджера" else "Временный доступ менеджера"
        binding.managerStateText.text = buildString {
            append("Нажимайте на цену, поля товара и строки остатков, чтобы менять данные.")
            append(' ')
            append(
                if (dirty) {
                    "Изменения пока локальные, отправьте их в 1С."
                } else {
                    "Изменения синхронизированы или ещё не вносились."
                }
            )
        }
        binding.pendingChangesText.isVisible = managerVisible && dirty

        binding.syncButton.isVisible = managerVisible
        binding.syncButton.text = if (dirty) "Отправить изменения в 1С" else "Синхронизировать с 1С"
        binding.editButton.isVisible = managerVisible
        binding.addStockButton.isVisible = managerVisible
        binding.photoCameraButton.isVisible = managerVisible
        binding.photoFileButton.isVisible = managerVisible
        binding.clearPhotoButton.isVisible = managerVisible && product?.pendingPhotoBase64 != null
        binding.managerButton.isVisible = !managerVisible
        binding.exitCustomerManagerButton.isVisible = temporaryManager && !persistentManager
        // Хангер только менеджеру — клиентам не нужен
        binding.printHangerButton.isVisible = managerVisible

        if (managerVisible) {
            stopAutoClose()
        } else if (product != null) {
            startAutoClose()
        }
    }

    private fun applyFieldVisibility(settings: AppSettings) {
        if (_binding == null) return
        binding.widthValue.isVisible = settings.showWidth
        binding.compValue.isVisible = settings.showComposition
        binding.brandValue.isVisible = settings.showBrand
        binding.densityValue.isVisible = settings.showDensity
    }

    private fun isManagerMode(): Boolean = mainViewModel.managerLoggedIn.value || mainViewModel.temporaryManagerMode.value

    private fun setupInlineEditors() {
        binding.productName.setOnClickListener { maybeEditProductField(ProductField.NAME_PRINT) }
        binding.priceRub.setOnClickListener { maybeEditProductField(ProductField.PRICE) }
        binding.articulValue.setOnClickListener { maybeEditProductField(ProductField.ARTICUL) }
        binding.widthValue.setOnClickListener { maybeEditProductField(ProductField.WIDTH) }
        binding.compValue.setOnClickListener { maybeEditProductField(ProductField.COMPOSITION) }
        binding.brandValue.setOnClickListener { maybeEditProductField(ProductField.BRAND) }
        binding.densityValue.setOnClickListener { maybeEditProductField(ProductField.DENSITY) }
    }

    private fun maybeEditProductField(field: ProductField) {
        if (!isManagerMode()) return
        val product = mainViewModel.currentProduct.value ?: return
        val dialogBinding = DialogInlineEditBinding.inflate(layoutInflater)
        val input = dialogBinding.inlineEditInput

        input.inputType = field.inputType
        input.imeOptions = EditorInfo.IME_ACTION_DONE
        input.setText(field.read(product))

        if (field == ProductField.ARTICUL || field == ProductField.BRAND) {
            dialogBinding.inlineEditNote.isVisible = true
            dialogBinding.inlineEditNote.text = "Значение будет сохранено заглавными буквами."
            input.setText(field.read(product).uppercase())
        }

        if (field == ProductField.COMPOSITION) {
            var formatting = false
            dialogBinding.inlineEditNote.isVisible = true
            dialogBinding.inlineEditNote.text = "Проценты, пробелы и регистр заполняются автоматически."
            input.setText(CompositionValidator.normalize(field.read(product)))
            input.doAfterTextChanged {
                if (formatting) return@doAfterTextChanged
                val current = input.text?.toString().orEmpty()
                val cursor = input.selectionStart.coerceAtLeast(0)
                val formatted = CompositionValidator.formatInput(current, cursor)
                if (formatted.text != current) {
                    formatting = true
                    input.setText(formatted.text)
                    input.setSelection(formatted.cursor.coerceAtMost(input.text?.length ?: 0))
                    formatting = false
                }
                renderInlineCompositionHint(dialogBinding, input.text?.toString().orEmpty())
            }
            renderInlineCompositionHint(dialogBinding, input.text?.toString().orEmpty())
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(field.dialogTitle)
            .setView(dialogBinding.root)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить", null)
            .create()

        dialog.setOnShowListener {
            val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    positiveButton.performClick()
                    true
                } else {
                    false
                }
            }
            positiveButton.setOnClickListener {
                val raw = input.text?.toString().orEmpty().trim()
                val normalized = when (field) {
                    ProductField.COMPOSITION -> CompositionValidator.normalize(raw)
                    ProductField.ARTICUL, ProductField.BRAND -> raw.uppercase()
                    ProductField.PRICE -> raw.replace(',', '.')
                    else -> raw
                }
                if (field == ProductField.COMPOSITION && !CompositionValidator.isValid(normalized)) {
                    renderInlineCompositionHint(dialogBinding, normalized, forceVisible = true)
                    input.error = "Сумма состава должна быть 100%"
                    return@setOnClickListener
                }
                if (field == ProductField.PRICE && normalized.toDoubleOrNull() == null) {
                    input.error = "Введите корректную цену"
                    return@setOnClickListener
                }
                val updated = field.write(product, normalized)
                mainViewModel.setCurrentProduct(updated)
                renderProduct(updated)
                dialog.dismiss()
            }
        }

        dialog.show()
        input.post {
            input.requestFocus()
            input.selectAll()
        }
    }

    private fun renderInlineCompositionHint(
        dialogBinding: DialogInlineEditBinding,
        value: String,
        forceVisible: Boolean = false
    ) {
        val hint = CompositionValidator.buildHint(value)
        if (hint.isNullOrBlank() && !forceVisible) {
            dialogBinding.inlineEditHint.isVisible = false
            return
        }
        dialogBinding.inlineEditHint.isVisible = true
        dialogBinding.inlineEditHint.text = hint ?: "Сумма состава должна быть 100%"
        val color = when {
            (hint ?: "").startsWith("Сумма: 100") -> R.color.success
            (hint ?: "").startsWith("Превышение") -> R.color.danger
            else -> R.color.warning
        }
        dialogBinding.inlineEditHint.setTextColor(ContextCompat.getColor(requireContext(), color))
    }

    private fun renderPhotoGallery(product: Product) {
        val sources = product.images.filter { it.isNotBlank() }
        if (sources != renderedPhotoSources) {
            renderedPhotoSources = sources
            photoIndex = 0
            // При смене товара сбрасываем раскрытое состояние
            if (photoExpanded) collapsePhotoSection()
        } else if (photoIndex > sources.lastIndex) {
            photoIndex = sources.lastIndex.coerceAtLeast(0)
        }

        photoStatusBase = when {
            product.pendingPhotoBase64 != null -> "Подготовлено к отправке"
            sources.isEmpty() -> "нет фото"
            sources.size == 1 -> "1 фото"
            else -> "${sources.size} фото"
        }
        // Если photoToggleRow скрыт (0dp, visibility=gone) — фото не грузим (планшет-ландшафт)
        val toggleRow = binding.photoToggleRow
        if (toggleRow == null || (toggleRow.width == 0 && toggleRow.height == 0)) {
            binding.photoStatus.text = photoStatusBase
            // Не грузим фото — экономим ресурсы
        } else {
            // Телефон/киоск: только обновляем статус в заголовке, фото не грузим
            binding.photoStatus.text = photoStatusBase
            if (photoExpanded && sources.isNotEmpty()) {
                binding.photoGalleryControls.isVisible = sources.size > 1
                binding.photoPosition.text = "${photoIndex + 1} / ${sources.size}"
                binding.photoPrevButton.isEnabled = photoIndex > 0
                binding.photoNextButton.isEnabled = photoIndex < sources.lastIndex
                showPhoto(sources[photoIndex])
            }
        }
    }

    /** Раскрыть/свернуть блок фото по нажатию. */
    private fun togglePhotoSection() {
        if (photoExpanded) {
            collapsePhotoSection()
        } else {
            expandPhotoSection()
        }
    }

    private fun expandPhotoSection() {
        photoExpanded = true
        binding.photoExpandHint?.text = "▲"
        val sources = renderedPhotoSources
        if (sources.isEmpty()) {
            binding.photoPreview.isVisible = false
        } else {
            binding.photoGalleryControls.isVisible = sources.size > 1
            binding.photoPosition.text = "${photoIndex + 1} / ${sources.size}"
            binding.photoPrevButton.isEnabled = photoIndex > 0
            binding.photoNextButton.isEnabled = photoIndex < sources.lastIndex
            showPhoto(sources[photoIndex])
        }
        // Кнопки менеджера тоже показываем если надо
        val managerVisible = isManagerMode()
        binding.photoCameraButton.isVisible = managerVisible
        binding.photoFileButton.isVisible = managerVisible
    }

    private fun collapsePhotoSection() {
        photoExpanded = false
        binding.photoExpandHint?.text = "▼"
        photoLoadJob?.cancel()
        binding.photoPreview.setImageDrawable(null)
        binding.photoPreview.isVisible = false
        binding.photoGalleryControls.isVisible = false
        binding.photoCameraButton.isVisible = false
        binding.photoFileButton.isVisible = false
    }

    private fun showPhoto(source: String) {
        photoLoadJob?.cancel()
        binding.photoStatus.text = "$photoStatusBase\nЗагрузка предпросмотра..."
        photoLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val bitmap = ImagePayloads.loadPreviewBitmap(source)
            if (_binding == null) return@launch
            if (bitmap != null) {
                binding.photoPreview.setImageBitmap(bitmap)
                binding.photoPreview.isVisible = true
                binding.photoStatus.text = photoStatusBase
            } else {
                binding.photoPreview.setImageDrawable(null)
                binding.photoPreview.isVisible = false
                binding.photoStatus.text = "$photoStatusBase\nПредпросмотр недоступен"
            }
        }
    }

    private fun shiftPhoto(delta: Int) {
        val product = mainViewModel.currentProduct.value ?: return
        val sources = product.images.filter { it.isNotBlank() }
        if (sources.isEmpty()) return
        photoIndex = (photoIndex + delta).coerceIn(0, sources.lastIndex)
        renderPhotoGallery(product)
    }

    private fun startAutoClose() {
        if (_binding == null || isManagerMode()) return
        autoCloseJob?.cancel()
        binding.autocloseCard.isVisible = true
        binding.keepOpenButton.isVisible = true
        val totalMs = AUTO_CLOSE_MS.toFloat()
        autoCloseJob = viewLifecycleOwner.lifecycleScope.launch {
            val startedAt = System.currentTimeMillis()
            while (isActive) {
                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                val remaining = (AUTO_CLOSE_MS - elapsed).coerceAtLeast(0L)
                if (_binding == null) return@launch
                binding.autocloseProgress.progress = ((remaining / totalMs) * 100f).roundToInt().coerceIn(0, 100)
                binding.autocloseText.text = "Возврат к киоску через ${ceil(remaining / 1000.0).toInt()} сек"
                if (remaining <= 0L) {
                    closeCard()
                    return@launch
                }
                delay(100L)
            }
        }
    }

    private fun pauseAutoClose() {
        autoCloseJob?.cancel()
        binding.autocloseCard.isVisible = true
        binding.keepOpenButton.isVisible = false
        binding.autocloseProgress.progress = 100
        binding.autocloseText.text = "Автозакрытие отключено"
    }

    private fun stopAutoClose() {
        autoCloseJob?.cancel()
        autoCloseJob = null
        if (_binding != null) {
            binding.autocloseCard.isVisible = false
        }
    }

    private fun printClientLabel() {
        val product = mainViewModel.currentProduct.value ?: return
        // Disable button + show progress during print to prevent double-tap double-print
        binding.printLabelButton.isEnabled = false
        binding.printLabelButton.text = getString(R.string.btn_print_sending)
        lifecycleScope.launch {
            val result = appContainer.printRepository.printClientLabel(product)
            binding.printLabelButton.isEnabled = true
            binding.printLabelButton.text = getString(R.string.btn_print_label)
            val msg = if (result.isSuccess) getString(R.string.success_label_sent)
                      else result.exceptionOrNull()?.message ?: getString(R.string.error_print_failed)
            Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun printHanger() {
        val product = mainViewModel.currentProduct.value ?: return
        binding.printHangerButton.isEnabled = false
        binding.printHangerButton.text = getString(R.string.btn_print_sending)
        lifecycleScope.launch {
            val result = appContainer.printRepository.printHanger(product)
            binding.printHangerButton.isEnabled = true
            binding.printHangerButton.text = getString(R.string.btn_print_hanger)
            val msg = if (result.isSuccess) getString(R.string.success_hanger_sent)
                      else result.exceptionOrNull()?.message ?: getString(R.string.error_print_failed)
            Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun syncProduct() {
        if (syncInFlight) return
        val product = mainViewModel.currentProduct.value ?: return
        val baseline = mainViewModel.currentProductBaseline.value
        syncInFlight = true
        binding.syncButton.isEnabled = false
        binding.syncButton.text = "Отправка..."
        lifecycleScope.launch {
            val result = appContainer.productRepository.pushProductChanges(product)
            if (result.isSuccess) {
                var totalDocs = 0

                if (baseline != null) {
                    // Авто-документы для изменений остатков (WRITEOFF / STOCKIN / MOVE)
                    val stockResult = AutoDocumentGenerator(appContainer.documentRepository).generate(
                        articul = product.articul,
                        uid = product.uid,
                        oldRows = baseline.stockRows,
                        newRows = product.stockRows
                    )
                    totalDocs += stockResult.totalCount

                    // Авто-документ для изменения цены → 1С: УстановкаЦенТоваров
                    val priceDiff = kotlin.math.abs(product.priceRub - baseline.priceRub)
                    if (priceDiff > 0.001 && product.priceRub > 0) {
                        val settings = appContainer.settingsRepository.getSettings()
                        val snaps = PriceLineSnapshots.fromRubAmounts(
                            product.priceRub,
                            baseline.priceRub,
                            settings
                        ).fold(
                            onSuccess = { it },
                            onFailure = { err ->
                                Toast.makeText(
                                    requireContext(),
                                    "Авто-документ цены не создан: ${err.message ?: "проверьте курс в настройках 1С"}",
                                    Toast.LENGTH_LONG
                                ).show()
                                null
                            }
                        )
                        if (snaps != null) {
                            val docId = appContainer.documentRepository.createDocument(
                                DocumentType.PRICE, "Авто-цена ${product.articul}"
                            )
                            appContainer.documentRepository.saveItem(
                                docId,
                                DocumentItem(
                                    id = java.util.UUID.randomUUID().toString(),
                                    art = product.articul,
                                    uid = product.uid,
                                    timestamp = System.currentTimeMillis(),
                                    newPrice = snaps.rubNewFormatted,
                                    oldPrice = snaps.rubOldFormatted,
                                    priceDocCurrency = snaps.docCurrency,
                                    priceFxRate = snaps.fxRateFormatted,
                                    priceRubSnapshot = snaps.rubNewFormatted,
                                    priceUeSnapshot = snaps.ueNewFormatted,
                                    priceOldRubSnapshot = snaps.rubOldFormatted,
                                    priceOldUeSnapshot = snaps.ueOldFormatted
                                )
                            )
                            appContainer.documentRepository.closeAndQueueSync(docId, DocumentType.PRICE)
                            totalDocs++
                        }
                    }
                }

                if (totalDocs > 0) {
                    Toast.makeText(
                        requireContext(),
                        "Создано авто-документов: $totalDocs",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                val synced = product.copy(pendingPhotoBase64 = null)
                mainViewModel.markCurrentProductSynced(synced)
                renderProduct(synced)
            }
            Toast.makeText(
                requireContext(),
                if (result.isSuccess) "Изменения отправлены в 1С" else result.exceptionOrNull()?.message,
                Toast.LENGTH_LONG
            ).show()
            syncInFlight = false
            binding.syncButton.isEnabled = true
            binding.syncButton.text = "Синхронизировать"
        }
    }

    private fun editProduct() {
        val product = mainViewModel.currentProduct.value ?: return
        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 16, 32, 0)
        }
        val art = createField("Артикул", product.articul, container)
        val name = createField("Наименование для печати", product.namePrint.ifBlank { product.name }, container)
        val fullName = createField("Полное наименование", product.fullName, container)
        val price = createField("Цена, ₽", product.priceRub.toString(), container, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val width = createField("Ширина", product.width, container)
        val comp = createField("Состав", product.composition, container)
        val brand = createField("Бренд", product.brand, container)
        val density = createField("Плотность", product.density, container)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Массовая правка полей")
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                val updated = product.copy(
                    articul = art.text.toString().trim().uppercase(),
                    namePrint = name.text.toString().trim(),
                    fullName = fullName.text.toString().trim(),
                    priceRub = price.text.toString().replace(',', '.').toDoubleOrNull() ?: product.priceRub,
                    width = width.text.toString().trim(),
                    composition = CompositionValidator.normalize(comp.text.toString().trim()),
                    brand = brand.text.toString().trim().uppercase(),
                    density = density.text.toString().trim()
                )
                mainViewModel.setCurrentProduct(updated)
                renderProduct(updated)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun maybeEditStockRow(row: StockRow) {
        if (isManagerMode()) editStockRow(row)
    }

    private fun editStockRow(existing: StockRow?) {
        val product = mainViewModel.currentProduct.value ?: return
        val dialogBinding = DialogStockRowEditBinding.inflate(layoutInflater)
        val warehouses = buildWarehouseChoices(existing?.warehouse)
        val warehouseAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, warehouses)
        dialogBinding.warehouseSpinner.setAdapter(warehouseAdapter)
        // Pre-fill with existing warehouse name (or first in list)
        val preselected = existing?.warehouse?.takeIf { it.isNotBlank() } ?: warehouses.firstOrNull().orEmpty()
        dialogBinding.warehouseSpinner.setText(preselected, false)
        dialogBinding.cellInput.setText(existing?.cell.orEmpty())
        dialogBinding.metersInput.setText(existing?.meters?.takeIf { it > 0.0 }?.let(::formatMetersForInput).orEmpty())

        var normalizingCell = false
        dialogBinding.cellInput.doAfterTextChanged {
            if (normalizingCell) return@doAfterTextChanged
            val normalized = TextNormalizers.normalizeCell(it?.toString().orEmpty())
            if (normalized != it?.toString().orEmpty()) {
                normalizingCell = true
                dialogBinding.cellInput.setText(normalized)
                dialogBinding.cellInput.setSelection(dialogBinding.cellInput.text?.length ?: 0)
                normalizingCell = false
            }
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (existing == null) "Добавить склад" else "Редактировать склад")
            .setView(dialogBinding.root)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить", null)
            .apply {
                if (existing != null) {
                    setNeutralButton("Удалить", null)
                }
            }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val warehouse = dialogBinding.warehouseSpinner.text?.toString().orEmpty().trim()
                val cell = TextNormalizers.normalizeCell(dialogBinding.cellInput.text?.toString().orEmpty())
                val meters = dialogBinding.metersInput.text?.toString().orEmpty().replace(',', '.').toDoubleOrNull()
                if (warehouse.isBlank()) {
                    Toast.makeText(requireContext(), "Выберите склад", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (meters == null || meters <= 0.0) {
                    dialogBinding.metersInput.error = "Введите метраж"
                    return@setOnClickListener
                }
                val row = StockRow(warehouse = warehouse, cell = cell, meters = meters)
                val updatedRows = product.stockRows.toMutableList().apply {
                    if (existing == null) {
                        add(row)
                    } else {
                        val index = indexOf(existing)
                        if (index >= 0) set(index, row)
                    }
                }
                val updated = product.copy(stockRows = updatedRows)
                mainViewModel.setCurrentProduct(updated)
                renderProduct(updated)
                dialog.dismiss()
            }
            if (existing != null) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    val updated = product.copy(stockRows = product.stockRows.filterNot { it == existing })
                    mainViewModel.setCurrentProduct(updated)
                    renderProduct(updated)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun buildWarehouseChoices(selectedWarehouse: String? = null): List<String> {
        val configured = WarehouseNames.normalizeList(currentSettings.warehouses.ifEmpty { AppSettings.DEFAULT_WAREHOUSES })
        val normalizedSelected = WarehouseNames.normalizeName(selectedWarehouse.orEmpty())
        return if (normalizedSelected.isNotBlank() && configured.any { it.equals(normalizedSelected, ignoreCase = true) }) {
            configured
        } else {
            configured
        }
    }

    private fun formatMetersForInput(value: Double): String {
        return if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
    }

    private fun applyPickedPhoto(dataUrl: String) {
        val product = mainViewModel.currentProduct.value ?: return
        val preserved = product.images.filterNot { it == product.pendingPhotoBase64 }
        val updated = product.copy(
            images = listOf(dataUrl) + preserved,
            pendingPhotoBase64 = dataUrl
        )
        mainViewModel.setCurrentProduct(updated)
        renderProduct(updated)
        Toast.makeText(requireContext(), "Фото товара обновлено", Toast.LENGTH_SHORT).show()
    }

    private fun clearPendingPhoto() {
        val product = mainViewModel.currentProduct.value ?: return
        val pending = product.pendingPhotoBase64 ?: return
        val updated = product.copy(
            images = product.images.filterNot { it == pending },
            pendingPhotoBase64 = null
        )
        mainViewModel.setCurrentProduct(updated)
        renderProduct(updated)
    }

    private fun createField(label: String, value: String, root: LinearLayout, inputType: Int = InputType.TYPE_CLASS_TEXT): EditText {
        return EditText(requireContext()).apply {
            hint = label
            setText(value)
            this.inputType = inputType
            root.addView(this)
        }
    }

    private fun searchAndShow(code: String) {
        lifecycleScope.launch {
            val result = appContainer.productRepository.searchProductByCode(code)
            result.onSuccess { openResolvedProduct(it) }
                .onFailure {
                    Toast.makeText(requireContext(), it.message ?: getString(R.string.error_product_not_found), Toast.LENGTH_LONG).show()
                }
        }
    }

    private fun openResolvedProduct(product: Product) {
        if (product.characteristics.size > 1) {
            showCharacteristicPicker(product) { selected -> mainViewModel.openProduct(selected) }
        } else {
            mainViewModel.openProduct(product)
        }
    }

    private fun rememberKnownCells(rows: List<StockRow>) {
        val cells = rows.map { it.cell.trim().uppercase() }.filter { it.isNotBlank() }.distinct()
        if (cells.isEmpty()) return
        lifecycleScope.launch {
            val settings = appContainer.settingsRepository.getSettings()
            val merged = (settings.knownCells + cells).map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().sorted()
            if (merged != settings.knownCells) {
                appContainer.settingsRepository.update { it.copy(knownCells = merged) }
            }
        }
    }

    private fun closeCard() {
        stopAutoClose()
        if (mainViewModel.temporaryManagerMode.value && !mainViewModel.managerLoggedIn.value) {
            mainViewModel.enableTemporaryManagerMode(false)
        }
        mainViewModel.clearCurrentProduct()
        parentFragmentManager.popBackStack()
    }

    override fun onDestroyView() {
        autoCloseJob?.cancel()
        photoLoadJob?.cancel()
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        const val AUTO_CLOSE_MS = 15_000L
    }

    private enum class ProductField(
        val dialogTitle: String,
        val inputType: Int
    ) {
        NAME_PRINT(
            "Наименование для печати",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        ),
        PRICE("Цена, ₽", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL),
        ARTICUL(
            "Артикул",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        ),
        WIDTH("Ширина", InputType.TYPE_CLASS_TEXT),
        COMPOSITION(
            "Состав",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        ),
        BRAND(
            "Бренд",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        ),
        DENSITY("Плотность", InputType.TYPE_CLASS_TEXT);

        fun read(product: Product): String = when (this) {
            NAME_PRINT -> product.namePrint.ifBlank { product.name }
            PRICE -> if (product.priceRub > 0) String.format("%.2f", product.priceRub) else ""
            ARTICUL -> product.articul
            WIDTH -> product.width
            COMPOSITION -> product.composition
            BRAND -> product.brand
            DENSITY -> product.density
        }

        fun write(product: Product, value: String): Product = when (this) {
            NAME_PRINT -> product.copy(namePrint = value)
            PRICE -> product.copy(priceRub = value.toDoubleOrNull() ?: product.priceRub)
            ARTICUL -> product.copy(articul = value)
            WIDTH -> product.copy(width = value)
            COMPOSITION -> product.copy(composition = value)
            BRAND -> product.copy(brand = value)
            DENSITY -> product.copy(density = value)
        }
    }
}
