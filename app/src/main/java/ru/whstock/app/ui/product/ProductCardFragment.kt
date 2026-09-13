package ru.whstock.app.ui.product

import android.os.Bundle
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import android.widget.TextView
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.whstock.app.MainActivity
import ru.whstock.app.R
import ru.whstock.app.ui.showCharacteristicPicker
import ru.whstock.app.core.common.BrandRules
import ru.whstock.app.core.common.CompositionValidator
import ru.whstock.app.core.common.DemoReferenceResolver
import ru.whstock.app.core.common.ImagePayloads
import ru.whstock.app.core.common.TextNormalizers
import ru.whstock.app.core.common.WarehouseNames
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.core.scanner.ScanConsumer
import ru.whstock.app.core.scanner.ManagerQrCodes
import ru.whstock.app.databinding.DialogInlineEditBinding
import ru.whstock.app.databinding.DialogMoveOrWriteoffBinding
import ru.whstock.app.databinding.DialogPriceEditBinding
import ru.whstock.app.databinding.DialogStockRowEditBinding
import ru.whstock.app.databinding.FragmentProductCardBinding
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.StockRow
import ru.whstock.app.domain.usecase.ChangePreviewBuilder
import ru.whstock.app.ui.BrandFieldHelper
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.adapter.StockRowAdapter
import ru.whstock.app.ui.appContainer
import ru.whstock.app.ui.keyboard.bindContextKeyboard
import java.util.Locale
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
    private val scanMutex = Mutex()
    private var currentSettings: AppSettings = AppSettings()
    private var accountingRateRefreshing = false
    private var accountingRateError: String? = null

    // Фото раскрывается только по нажатию (не тормозит загрузку основной информации)
    private var photoExpanded = false

    private val takeProductPhoto = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        bitmap ?: return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching { ImagePayloads.saveToFile(requireContext(), bitmap, cropSquare = true) }
                .onSuccess { applyPickedPhoto(it) }
                .onFailure {
                    Toast.makeText(requireContext(), it.message ?: "Не удалось подготовить фото", Toast.LENGTH_LONG).show()
                }
        }
    }

    private val pickProductFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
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
        binding.stockList.itemAnimator = null

        binding.closeButton.setSafeOnClickListener {
            if (isManagerMode() && mainViewModel.currentProductDirty.value) {
                confirmManagerExit { closeCard() }
            } else {
                closeCard()
            }
        }
        binding.managerButton.setSafeOnClickListener { (requireActivity() as MainActivity).showLoginDialog(customerMode = true) }

        // Фото открывается по нажатию на строку заголовка
        binding.photoToggleRow?.setOnClickListener { togglePhotoSection() }
        binding.exitCustomerManagerButton.setSafeOnClickListener {
            confirmManagerExit {
                mainViewModel.enableTemporaryManagerMode(false)
                renderManagerState()
            }
        }
        binding.keepOpenButton.setSafeOnClickListener { pauseAutoClose() }
        binding.printLabelButton.setSafeOnClickListener { printClientLabel() }
        binding.printHangerButton.setSafeOnClickListener { printHanger() }
        binding.syncButton.setSafeOnClickListener {
            if (!mainViewModel.currentProductDirty.value && mainViewModel.pendingQueueSize() > 0) {
                openQueueSheet()
            } else {
                syncProduct()
            }
        }
        binding.queueButton.setSafeOnClickListener { openQueueSheet() }
        binding.accountingRateEditButton.setSafeOnClickListener { showAccountingRateDialog() }
        binding.accountingRateRefreshButton.setSafeOnClickListener { refreshAccountingRateFromOneC() }
        binding.managerSearchButton.setSafeOnClickListener { showManagerSearchDialog() }
        binding.editButton.setSafeOnClickListener { editProduct() }
        binding.addStockButton.setSafeOnClickListener { editStockRow(null) }
        binding.photoCameraButton.setSafeOnClickListener { takeProductPhoto.launch(null) }
        binding.photoFileButton.setSafeOnClickListener { pickProductFile.launch("image/*") }
        binding.clearPhotoButton.setSafeOnClickListener { clearPendingPhoto() }
        binding.photoPrevButton.setSafeOnClickListener { shiftPhoto(-1) }
        binding.photoNextButton.setSafeOnClickListener { shiftPhoto(1) }
        setupInlineEditors()

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isManagerMode() &&
                    (mainViewModel.currentProductDirty.value || mainViewModel.pendingQueueSize() > 0)
                ) {
                    confirmManagerExit { closeCard() }
                } else {
                    closeCard()
                }
            }
        })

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
            mainViewModel.managerSessionEdits.collect { renderManagerState() }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.pendingQueue.collect { renderManagerState() }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.attentionCount.collect { renderManagerState() }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            appContainer.settingsRepository.settingsFlow.collect { settings ->
                currentSettings = settings
                applyFieldVisibility(settings)
                renderAccountingRatePanel()
                mainViewModel.currentProduct.value?.let(::renderProduct)
            }
        }
    }

    override fun onScan(code: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            scanMutex.withLock { handleScanSequentially(code.trim()) }
        }
    }

    private suspend fun handleScanSequentially(code: String) {
        if (code.isBlank()) return
        if (ManagerQrCodes.isCandidate(code)) {
            if (ManagerQrCodes.isPromptOnly(code)) {
                (requireActivity() as MainActivity).showLoginDialog(customerMode = true)
                return
            }
            val employee = mainViewModel.authenticateEmployeeQr(code)
            if (employee != null) {
                mainViewModel.activateTemporaryEmployee(employee)
                stopAutoClose()
                renderManagerState()
                Toast.makeText(requireContext(), "Правка: ${employee.name}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(requireContext(), "QR сотрудника не распознан", Toast.LENGTH_LONG).show()
                (requireActivity() as MainActivity).showLoginDialog(customerMode = true)
            }
            return
        }
        if (isManagerMode() && mainViewModel.currentProductDirty.value) {
            val saved = runCatching { persistCurrentEditForFlow() }.getOrElse { error ->
                Toast.makeText(
                    requireContext(),
                    "Не удалось сохранить правку: ${error.message ?: "ошибка базы"}",
                    Toast.LENGTH_LONG
                ).show()
                false
            }
            if (!saved) return
        }
        searchAndShowNow(code, allowCharacteristicPicker = false)
    }

    private fun renderProduct(product: Product) {
        rememberKnownCells(product.stockRows)
        applyFieldVisibility(currentSettings)
        binding.productName.text = product.namePrint.ifBlank { product.name.ifBlank { product.articul } }
        renderPriceBlock(product)

        // Cream-theme: эйбоу-лейбл уже задан в XML, поэтому в значение пишем без префикса.
        // Старые phone-layouts (без чипов) ниже подменяют префиксом если нужно.
        val isChipLayout = isChipLayout()
        binding.articulValue.text = if (isChipLayout) product.articul else "Артикул: ${product.articul}"
        binding.widthValue.text = if (isChipLayout) {
            product.width.ifBlank { "—" } + if (product.width.isNotBlank()) " см" else ""
        } else "Ширина: ${product.width.ifBlank { "—" }}"
        binding.compValue.text = if (isChipLayout) product.composition.ifBlank { "—" } else "Состав: ${product.composition.ifBlank { "—" }}"
        binding.brandValue.text = if (isChipLayout) product.brand.ifBlank { "—" } else "Бренд: ${product.brand.ifBlank { "—" }}"
        binding.densityValue.text = if (isChipLayout) {
            product.density.ifBlank { "—" } + if (product.density.isNotBlank()) " г/м²" else ""
        } else "Плотность: ${product.density.ifBlank { "—" }}"
        binding.charValue.text = if (isChipLayout) {
            product.selectedCharacteristicName ?: "—"
        } else "Характеристика: ${product.selectedCharacteristicName ?: "—"}"
        binding.charValue.isVisible = !product.selectedCharacteristicName.isNullOrBlank()

        // Сводка остатков (3 числа) — только в cream-layout-ах
        val totalMeters = product.stockRows.sumOf { it.meters }
        val locationsCount = product.stockRows.count { it.meters > 0.001 }
        val totalValue = totalMeters * product.priceRub
        binding.summaryMeters?.text = String.format("%.2f", totalMeters)
        binding.summaryLocations?.text = locationsCount.toString()
        binding.summaryValue?.text = String.format("≈ %,.0f ₽", totalValue).replace(',', ' ')
        binding.totalValue?.text = String.format("%,.2f ₽", totalValue).replace(',', ' ')
        binding.stockSummary.text = buildStockSummary(product.stockRows)
        val sortedStockRows = product.stockRows.sortedWith(stockRowDisplayComparator())
        updateNestedStockListHeight(sortedStockRows.size)
        stockAdapter.submitList(sortedStockRows) {
            // RecyclerView is wrap_content inside the product ScrollView. A remove+insert diff
            // (for example when the cell changes) can transiently measure it at zero height.
            binding.stockList.requestLayout()
            (binding.stockList.parent as? View)?.requestLayout()
        }
        renderPhotoGallery(product)
        renderManagerState()
    }

    private fun updateNestedStockListHeight(itemCount: Int) {
        val params = binding.stockList.layoutParams
        // height=0 belongs to the weighted two-column layout and must stay flexible.
        if (params.height == 0) return
        val targetHeight = if (itemCount == 0) 0 else (itemCount * 68).dp()
        if (params.height != targetHeight) {
            params.height = targetHeight
            binding.stockList.layoutParams = params
        }
    }

    private fun renderPriceBlock(product: Product) {
        val rate = currentSettings.rubPerAccountingUnit
        if (isManagerMode() && product.priceUe > 0 && rate > 0) {
            // Менеджер видит у.е. как основную цену + ₽ строкой ниже
            binding.priceUe?.isVisible = true
            binding.priceUe?.text = String.format("%.2f у.е.", product.priceUe)
            binding.priceRubSecondary?.isVisible = true
            binding.priceRubSecondary?.text = "= ${String.format("%,.2f", product.priceRub).replace(',', ' ')} ₽  ·  курс $rate"
            binding.priceRub.isVisible = false
        } else {
            // Клиент или нет курса — только рубли
            binding.priceUe?.isVisible = false
            binding.priceRubSecondary?.isVisible = false
            binding.priceRub.isVisible = true
            binding.priceRub.text = if (product.priceRub > 0) String.format("%,.2f ₽", product.priceRub).replace(',', ' ') else "—"
        }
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
        val queueSize = mainViewModel.pendingQueue.value.size

        val compactManagerStatus = binding.managerStateCard.orientation == LinearLayout.HORIZONTAL
        // На компактном landscape статус вынесен под список складов: он не конкурирует
        // за ширину с кнопками навигации и не перекрывает остатки.
        binding.managerStateCard.isVisible = managerVisible && compactManagerStatus
        binding.managerStateTitle.text =
            if (persistentManager) "МЕНЕДЖЕРСКАЯ СЕССИЯ" else "ВРЕМЕННЫЙ ДОСТУП"
        binding.managerStateText.text = buildString {
            append("Нажимайте на цену, поля товара и строки остатков, чтобы менять данные.")
            append(' ')
            append(
                if (dirty) {
                    "Текущая правка ещё не сохранена."
                } else {
                    if (queueSize > 0) {
                        "Правки сохранены локально и ждут пакетной отправки."
                    } else {
                        "Изменения ещё не вносились."
                    }
                }
            )
        }
        binding.pendingChangesText.text = "Не сохранено"
        binding.pendingChangesText.isVisible = managerVisible && dirty && compactManagerStatus

        binding.syncButton.isVisible = managerVisible
        // Кнопка disabled только когда нет ни текущей правки, ни сохранённой очереди.
        binding.syncButton.isEnabled = dirty || queueSize > 0
        binding.syncButton.icon = null
        if (!dirty && queueSize == 0) {
            binding.syncButton.text = "Изменений нет"
        } else if (!dirty) {
            binding.syncButton.text = "К отправке: $queueSize"
            binding.syncButton.setIconResource(R.drawable.ic_upload)
        } else {
            val label = "Сохранить правку"
            val ssb = SpannableStringBuilder("● $label")
            ssb.setSpan(ForegroundColorSpan(Color.parseColor("#FF4444")), 0, 1, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            binding.syncButton.text = ssb
        }

        binding.queueButton.isVisible = managerVisible && queueSize > 0
        binding.queueButton.text = "Очередь $queueSize"
        binding.accountingRatePanel.isVisible = managerVisible
        renderAccountingRatePanel()
        binding.editButton.isVisible = managerVisible
        binding.addStockButton.isVisible = managerVisible
        binding.managerSearchButton.isVisible = managerVisible
        binding.photoCameraButton.isVisible = managerVisible
        binding.photoFileButton.isVisible = managerVisible
        binding.clearPhotoButton.isVisible = managerVisible && product?.pendingPhotoBase64 != null
        binding.managerButton.isVisible = !managerVisible
        binding.exitCustomerManagerButton.isVisible = temporaryManager && !persistentManager
        // Хангер только менеджеру — клиентам не нужен
        binding.printHangerButton.isVisible = managerVisible

        // Визуальная индикация редактируемых полей — только в режиме менеджера
        applyEditableFieldStyle(managerVisible)
        stockAdapter.setManagerMode(managerVisible)

        // Денежные итоги — только менеджеру
        binding.summaryValueBlock?.isVisible = managerVisible
        binding.summaryValueDivider?.isVisible = managerVisible
        binding.totalValueBlock?.isVisible = managerVisible

        // Счётчик правок в текущей сессии — виден только когда менеджер залогинен
        val edits = mainViewModel.managerSessionEdits.value
        val attention = mainViewModel.attentionCount.value
        binding.sessionStats.isVisible = managerVisible &&
            (compactManagerStatus || edits > 0 || dirty || queueSize > 0 || attention > 0)
        val warningColor = ContextCompat.getColor(requireContext(), R.color.warning)
        val dangerColor = ContextCompat.getColor(requireContext(), R.color.danger)
        val statsText = if (compactManagerStatus) {
            SpannableStringBuilder(
                if (edits > 0) "$edits ${pluralEdits(edits)}" else "Правок пока нет"
            ).apply {
                if (attention > 0) append(" • внимание: $attention")
            }
        } else {
            SpannableStringBuilder().apply {
                if (edits > 0) append("Сессия: $edits ${pluralEdits(edits)}")
                if (dirty) {
                    if (isNotEmpty()) append("  •  ")
                    val dotStart = length
                    append("● несохранено")
                    setSpan(ForegroundColorSpan(Color.parseColor("#FF4444")), dotStart, dotStart + 1, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (queueSize > 0) {
                    if (isNotEmpty()) append("  •  ")
                    val qStart = length
                    append("Очередь: $queueSize")
                    setSpan(ForegroundColorSpan(warningColor), qStart, length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(StyleSpan(android.graphics.Typeface.BOLD), qStart, length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (attention > 0) {
                    if (isNotEmpty()) append("  •  ")
                    val aStart = length
                    append("$attention требуют внимания")
                    setSpan(ForegroundColorSpan(dangerColor), aStart, length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(StyleSpan(android.graphics.Typeface.BOLD), aStart, length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
        binding.sessionStats.text = statsText
        // Тап по строке статуса при наличии застрявших документов → экран «Требуют внимания».
        if (attention > 0) {
            binding.sessionStats.isClickable = true
            binding.sessionStats.setOnClickListener {
                (requireActivity() as? MainActivity)?.openAttention()
            }
            binding.managerStateCard.isClickable = compactManagerStatus
            binding.managerStateCard.setOnClickListener {
                (requireActivity() as? MainActivity)?.openAttention()
            }
        } else {
            binding.sessionStats.isClickable = false
            binding.sessionStats.setOnClickListener(null)
            binding.managerStateCard.isClickable = false
            binding.managerStateCard.setOnClickListener(null)
        }

        if (managerVisible) {
            stopAutoClose()
        } else if (product != null) {
            startAutoClose()
        }

        // Перерисовываем блок цены — он зависит от режима менеджера
        product?.let { renderPriceBlock(it) }
    }

    private fun renderAccountingRatePanel() {
        if (_binding == null) return
        val rate = currentSettings.rubPerAccountingUnit
        val currency = currentSettings.oneCAccountingCurrency.ifBlank { "UE" }
        binding.accountingRateValue.text = if (rate > 0.0) {
            "Курс ${formatRate(rate)} ₽/$currency"
        } else {
            "Курс не задан"
        }
        val sourceText = when {
            accountingRateRefreshing -> "обновление из 1С..."
            accountingRateError != null -> "ошибка обновления"
            rate <= 0.0 -> "нажмите, чтобы задать"
            currentSettings.rubPerAccountingUnitFromOneC -> "из 1С"
            else -> "ручной"
        }
        val sourceColor = when {
            accountingRateError != null -> R.color.danger
            currentSettings.rubPerAccountingUnitFromOneC -> R.color.success
            rate <= 0.0 -> R.color.warning
            else -> R.color.text_tertiary
        }
        binding.accountingRateSource.text = sourceText
        binding.accountingRateSource.setTextColor(ContextCompat.getColor(requireContext(), sourceColor))
        binding.accountingRateProgress.isVisible = accountingRateRefreshing
        binding.accountingRateEditButton.isEnabled = !accountingRateRefreshing
        binding.accountingRateRefreshButton.isVisible = !accountingRateRefreshing
        binding.accountingRateRefreshButton.isEnabled = !accountingRateRefreshing
        binding.accountingRatePanel.alpha = if (accountingRateRefreshing) 0.82f else 1f
    }

    private fun refreshAccountingRateFromOneC() {
        if (!isManagerMode() || accountingRateRefreshing) return
        accountingRateRefreshing = true
        accountingRateError = null
        renderAccountingRatePanel()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = appContainer.referenceRepository.syncOneCReferences()
            result.onSuccess { refs ->
                val rate = refs.rubPerAccountingUnitValue()
                val currency = refs.accountingCurrency.trim()
                if (rate <= 0.0) {
                    accountingRateError = "1С не вернула курс"
                    Toast.makeText(requireContext(), accountingRateError, Toast.LENGTH_LONG).show()
                } else {
                    appContainer.settingsRepository.update { current ->
                        current.copy(
                            oneCAccountingCurrency = currency.ifBlank { current.oneCAccountingCurrency },
                            rubPerAccountingUnit = rate,
                            rubPerAccountingUnitFromOneC = true
                        )
                    }
                    currentSettings = appContainer.settingsRepository.getSettings()
                    mainViewModel.currentProduct.value?.let(::renderProduct)
                    Toast.makeText(
                        requireContext(),
                        "Курс из 1С обновлён: ${formatRate(rate)} ₽/${currentSettings.oneCAccountingCurrency.ifBlank { "UE" }}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }.onFailure { error ->
                accountingRateError = error.message ?: "Не удалось обновить курс"
                Toast.makeText(requireContext(), "Курс не обновлён: $accountingRateError", Toast.LENGTH_LONG).show()
            }
            accountingRateRefreshing = false
            renderAccountingRatePanel()
        }
    }

    private fun showAccountingRateDialog() {
        if (!isManagerMode()) return
        val currency = currentSettings.oneCAccountingCurrency.ifBlank { "UE" }
        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(), 4.dp(), 20.dp(), 8.dp())
        }
        val note = TextView(requireContext()).apply {
            text = "Ручной курс действует только на этом планшете. Чтобы снова взять курс из 1С, нажмите обновление в карточке."
            setTextColor(ContextCompat.getColor(requireContext(), R.color.on_primary_container))
            setBackgroundResource(R.drawable.bg_dialog_note)
            textSize = 13f
            setPadding(14.dp(), 12.dp(), 14.dp(), 12.dp())
        }
        val label = TextView(requireContext()).apply {
            text = "РУБЛЕЙ ЗА 1 $currency"
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
            textSize = 11f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, 16.dp(), 0, 0)
        }
        val input = EditText(requireContext()).apply {
            hint = "Рублей за 1 $currency"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_dialog_text_field)
            minHeight = 56.dp()
            setPadding(16.dp(), 12.dp(), 16.dp(), 12.dp())
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(requireContext(), R.color.text_hint))
            textSize = 16f
            setSingleLine(true)
            setSelectAllOnFocus(true)
            setText(if (currentSettings.rubPerAccountingUnit > 0.0) formatRate(currentSettings.rubPerAccountingUnit) else "")
        }
        container.addView(note)
        container.addView(label)
        container.addView(input)

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Курс $currency")
            .setView(container)
            .setPositiveButton("Сохранить", null)
            .setNegativeButton("Отмена", null)
            .create()

        dialog.setOnShowListener {
            val save = save@{
                val rate = input.text.toString().replace(',', '.').toDoubleOrNull()
                if (rate == null || rate <= 0.0) {
                    input.error = "Введите курс больше 0"
                    return@save
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    appContainer.settingsRepository.update {
                        it.copy(
                            rubPerAccountingUnit = rate,
                            rubPerAccountingUnitFromOneC = false
                        )
                    }
                    accountingRateError = null
                    mainViewModel.currentProduct.value?.let(::renderProduct)
                    Toast.makeText(requireContext(), "Курс сохранён: ${formatRate(rate)} ₽/$currency", Toast.LENGTH_SHORT).show()
                }
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save() }
            input.setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_DONE || isHardwareEnter(event)) {
                    save()
                    true
                } else {
                    false
                }
            }
            input.requestFocus()
            input.selectAll()
        }
        dialog.show()
        bindContextKeyboard(dialog.window?.decorView)
    }

    /**
     * Применяет/убирает визуальный стиль редактируемого поля.
     * В режиме менеджера — синий фон + иконка карандаша.
     * В режиме киоска — прозрачный фон, без иконок.
     */
    private fun applyEditableFieldStyle(managerMode: Boolean) {
        if (_binding == null) return
        val chipLayout = isChipLayout()
        // В cream-layout-ах контейнеры получают единый outlined-стиль,
        // а значения — одинаковый компактный индикатор редактирования.
        val editBg: Drawable? = if (managerMode && !chipLayout) {
            ContextCompat.getDrawable(requireContext(), R.drawable.bg_editable_field)
        } else null

        val editIcon: Drawable? = if (managerMode) {
            ContextCompat.getDrawable(requireContext(), R.drawable.ic_edit_small)?.also { icon ->
                icon.setBounds(0, 0, icon.intrinsicWidth, icon.intrinsicHeight)
            }
        } else null

        val density = resources.displayMetrics.density
        val padH = if (managerMode && !chipLayout) (10 * density).toInt() else 0
        val padV = if (managerMode && !chipLayout) (6 * density).toInt() else 0
        val padEnd = if (managerMode && !chipLayout) (36 * density).toInt() else 0

        val editableFields: List<TextView> = listOfNotNull(
            binding.productName,
            binding.priceRub,
            binding.priceUe,
            binding.priceRubSecondary,
            binding.articulValue,
            binding.widthValue,
            binding.compValue,
            binding.brandValue,
            binding.densityValue
        )
        for (field in editableFields) {
            field.background = editBg
            field.setCompoundDrawables(null, null, editIcon, null)
            field.compoundDrawablePadding = if (managerMode) (6 * density).toInt() else 0
            field.setPadding(padH, padV, padEnd, padV)
        }

        if (chipLayout) {
            val compactLandscape =
                resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                    resources.configuration.smallestScreenWidthDp in 600..719
            val fieldMinHeight = when {
                compactLandscape -> 52.dp()
                resources.configuration.smallestScreenWidthDp >= 600 -> 60.dp()
                else -> 56.dp()
            }
            val chipBackground = ContextCompat.getDrawable(
                requireContext(),
                if (managerMode) R.drawable.bg_product_field_editable else R.drawable.bg_product_field
            )
            val chipContainers = listOfNotNull(
                binding.articulChip,
                binding.brandChip,
                binding.widthChip,
                binding.densityChip,
                binding.compChip
            )
            chipContainers.forEach { chip ->
                chip.minimumHeight = fieldMinHeight
                chip.gravity = android.view.Gravity.CENTER_VERTICAL
                chip.background = chipBackground?.constantState?.newDrawable()?.mutate()
            }
            listOf(
                binding.articulValue,
                binding.brandValue,
                binding.widthValue,
                binding.densityValue,
                binding.compValue
            ).forEach { value ->
                value.isSingleLine = true
                value.ellipsize = android.text.TextUtils.TruncateAt.END
                value.includeFontPadding = false
                value.gravity = android.view.Gravity.CENTER_VERTICAL
            }
        }
    }

    private fun applyFieldVisibility(settings: AppSettings) {
        if (_binding == null) return
        binding.widthChip?.isVisible = settings.showWidth
        binding.compChip?.isVisible = settings.showComposition
        binding.brandChip?.isVisible = settings.showBrand
        binding.densityChip?.isVisible = settings.showDensity
    }

    private fun isManagerMode(): Boolean = mainViewModel.managerLoggedIn.value || mainViewModel.temporaryManagerMode.value

    private fun setupInlineEditors() {
        binding.productName.setOnClickListener { maybeEditProductField(ProductField.NAME_PRINT) }
        binding.priceRub.setOnClickListener { maybeEditProductField(ProductField.PRICE) }
        binding.priceUe?.setOnClickListener { maybeEditProductField(ProductField.PRICE) }
        binding.priceRubSecondary?.setOnClickListener { maybeEditProductField(ProductField.PRICE) }
        binding.articulValue.setOnClickListener { maybeEditProductField(ProductField.ARTICUL) }
        binding.widthValue.setOnClickListener { maybeEditProductField(ProductField.WIDTH) }
        binding.compValue.setOnClickListener { maybeEditProductField(ProductField.COMPOSITION) }
        binding.brandValue.setOnClickListener { maybeEditProductField(ProductField.BRAND) }
        binding.densityValue.setOnClickListener { maybeEditProductField(ProductField.DENSITY) }

        // В cream-layout-ах чип-контейнер тоже должен реагировать на тап (вся область чипа кликабельна)
        binding.articulChip?.setOnClickListener { maybeEditProductField(ProductField.ARTICUL) }
        binding.widthChip?.setOnClickListener { maybeEditProductField(ProductField.WIDTH) }
        binding.compChip?.setOnClickListener { maybeEditProductField(ProductField.COMPOSITION) }
        binding.brandChip?.setOnClickListener { maybeEditProductField(ProductField.BRAND) }
        binding.densityChip?.setOnClickListener { maybeEditProductField(ProductField.DENSITY) }
    }

    private fun maybeEditProductField(field: ProductField) {
        if (!isManagerMode()) return
        val product = mainViewModel.currentProduct.value ?: return

        // PRICE: специальный диалог с у.е. и рублями
        if (field == ProductField.PRICE) {
            val rate = currentSettings.rubPerAccountingUnit
            if (rate <= 0) {
                Toast.makeText(requireContext(), "Укажите курс у.е. в настройках", Toast.LENGTH_LONG).show()
                return
            }
            val priceDialogBinding = DialogPriceEditBinding.inflate(layoutInflater)
            val currency = currentSettings.oneCAccountingCurrency.ifBlank { "UE" }
            val rateSource = if (currentSettings.rubPerAccountingUnitFromOneC) "из 1С" else "ручной"
            priceDialogBinding.rateLabel.text = "Курс $rateSource: ${formatRate(rate)} ₽ / $currency"

            val currentUe = product.priceUe
            val currentRub = product.priceRub
            priceDialogBinding.priceUeInput.setText(if (currentUe > 0) String.format(Locale.US, "%.4f", currentUe) else "")
            priceDialogBinding.priceRubInput.setText(if (currentRub > 0) String.format(Locale.US, "%.2f", currentRub) else "")

            var isUpdating = false
            var rubWasLastEdited = false
            priceDialogBinding.priceUeInput.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (isUpdating) return
                    val ue = s?.toString()?.replace(',', '.')?.toDoubleOrNull() ?: return
                    rubWasLastEdited = false
                    isUpdating = true
                    priceDialogBinding.priceRubInput.setText(String.format(Locale.US, "%.2f", ue * rate))
                    isUpdating = false
                }
            })
            priceDialogBinding.priceRubInput.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (isUpdating) return
                    val rub = s?.toString()?.replace(',', '.')?.toDoubleOrNull() ?: return
                    rubWasLastEdited = true
                    isUpdating = true
                    priceDialogBinding.priceUeInput.setText(String.format(Locale.US, "%.4f", rub / rate))
                    isUpdating = false
                }
            })

            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle("Установить цену")
                .setView(priceDialogBinding.root)
                .setPositiveButton("Сохранить", null)
                .setNegativeButton("Отмена", null)
                .create()

            dialog.setOnShowListener {
                val save = save@{
                    val ueInput = priceDialogBinding.priceUeInput.text.toString().replace(',', '.').toDoubleOrNull()
                    val rubInput = priceDialogBinding.priceRubInput.text.toString().replace(',', '.').toDoubleOrNull()
                    val (newUe, newRub) = if (rubWasLastEdited) {
                        if (rubInput == null || rubInput <= 0) {
                            priceDialogBinding.priceRubInput.error = "Введите корректную цену"
                            return@save
                        }
                        (rubInput / rate) to rubInput
                    } else {
                        if (ueInput == null || ueInput <= 0) {
                            priceDialogBinding.priceUeInput.error = "Введите корректную цену"
                            return@save
                        }
                        ueInput to (ueInput * rate)
                    }
                    val updated = product.copy(priceUe = newUe, priceRub = newRub)
                    mainViewModel.setCurrentProduct(updated)
                    renderProduct(updated)
                    dialog.dismiss()
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save() }
                priceDialogBinding.priceUeInput.setOnEditorActionListener { _, actionId, event ->
                    if (actionId == EditorInfo.IME_ACTION_NEXT || isHardwareEnter(event)) {
                        priceDialogBinding.priceRubInput.requestFocus()
                        priceDialogBinding.priceRubInput.selectAll()
                        true
                    } else {
                        false
                    }
                }
                priceDialogBinding.priceRubInput.setOnEditorActionListener { _, actionId, event ->
                    if (actionId == EditorInfo.IME_ACTION_DONE || isHardwareEnter(event)) {
                        save()
                        true
                    } else {
                        false
                    }
                }
                priceDialogBinding.priceUeInput.requestFocus()
                priceDialogBinding.priceUeInput.selectAll()
            }
            dialog.show()
            bindContextKeyboard(dialog.window?.decorView)
            return
        }

        val dialogBinding = DialogInlineEditBinding.inflate(layoutInflater)
        val input = dialogBinding.inlineEditInput

        input.inputType = field.inputType
        input.imeOptions = EditorInfo.IME_ACTION_DONE
        input.setText(field.read(product))

        if (field == ProductField.ARTICUL) {
            dialogBinding.inlineEditNote.isVisible = true
            dialogBinding.inlineEditNote.text = "Значение будет сохранено заглавными буквами."
            input.setText(field.read(product).uppercase())
        }

        if (field == ProductField.BRAND) {
            dialogBinding.inlineEditNote.isVisible = true
            dialogBinding.inlineEditNote.text = if (currentSettings.allowNewBrands) {
                "Выберите бренд из 1С или введите новый вручную."
            } else {
                "Выберите бренд из справочника 1С. Новые бренды запрещены в настройках."
            }
            BrandFieldHelper.configure(input, effectiveKnownBrands(product))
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
            .setNeutralButton("Очистить", null)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить", null)
            .create()

        dialog.setOnShowListener {
            val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val clearButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            clearButton.setOnClickListener {
                input.text?.clear()
                input.requestFocus()
            }
            input.post {
                input.requestFocus()
                input.selectAll()
            }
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
                    ProductField.ARTICUL -> raw.uppercase()
                    ProductField.BRAND -> {
                        when (val result = BrandRules.validate(raw, effectiveKnownBrands(product), currentSettings.allowNewBrands)) {
                            is BrandRules.Result.Valid -> result.value
                            is BrandRules.Result.Invalid -> {
                                input.error = result.message
                                return@setOnClickListener
                            }
                        }
                    }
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
        bindContextKeyboard(dialog.window?.decorView)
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
        if (toggleRow.width == 0 && toggleRow.height == 0) {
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
                binding.autocloseText.text = "Киоск через ${ceil(remaining / 1000.0).toInt()} сек"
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
        viewLifecycleOwner.lifecycleScope.launch {
            val result = appContainer.printRepository.printClientLabel(product)
            binding.printLabelButton.isEnabled = true
            binding.printLabelButton.text = getString(R.string.btn_print_label)
            val msg = result.getOrNull()?.message
                ?: result.exceptionOrNull()?.message
                ?: getString(R.string.error_print_failed)
            Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun printHanger() {
        val product = mainViewModel.currentProduct.value ?: return
        binding.printHangerButton.isEnabled = false
        binding.printHangerButton.text = getString(R.string.btn_print_sending)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = appContainer.printRepository.printHanger(product)
            binding.printHangerButton.isEnabled = true
            binding.printHangerButton.text = getString(R.string.btn_print_hanger)
            val msg = result.getOrNull()?.message
                ?: result.exceptionOrNull()?.message
                ?: getString(R.string.error_print_failed)
            Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun syncProduct() {
        val product = mainViewModel.currentProduct.value ?: return
        val baseline = mainViewModel.currentProductBaseline.value

        val preview = ChangePreviewBuilder.build(baseline, product)
        if (preview.isEmpty) {
            Toast.makeText(requireContext(), "Нет изменений для отправки", Toast.LENGTH_SHORT).show()
            return
        }

        if (baseline == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val saved = persistCurrentEditForFlow(showConfirmation = true)
                if (saved) mainViewModel.flushPendingQueue() else 0 to 0
            }
                .onSuccess { (_, failed) ->
                    renderManagerState()
                    if (failed > 0) {
                        Toast.makeText(
                            requireContext(),
                            "Правка сохранена локально, отправка повторится позже",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                .onFailure {
                    Toast.makeText(
                        requireContext(),
                        "Не удалось сохранить правку: ${it.message ?: "ошибка базы"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }
    }

    /**
     * Диалог поиска товара по артикулу для менеджера. В киоске поиск идёт через скан/inline-поле,
     * но в менеджерском режиме на ProductCardFragment скан-buffer не работает (карточка открыта).
     * Эта кнопка даёт менеджеру явный путь: ввёл артикул → нашёл → переключился на новый товар.
     */
    private fun showManagerSearchDialog() {
        val input = EditText(requireContext()).apply {
            hint = "Артикул или штрихкод"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_dialog_text_field)
            minHeight = 56.dp()
            setPadding(16.dp(), 12.dp(), 16.dp(), 12.dp())
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(requireContext(), R.color.text_hint))
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            textSize = 18f
            setSelectAllOnFocus(true)
        }
        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(), 4.dp(), 20.dp(), 8.dp())
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Найти товар")
            .setView(container)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Найти", null)
            .create()
        dialog.setOnShowListener {
            input.requestFocus()
            val submit: () -> Unit = {
                val code = input.text?.toString().orEmpty().trim()
                if (code.isBlank()) {
                    input.error = "Введите артикул"
                } else {
                    dialog.dismiss()
                    // Если есть несохранённые правки — сохраним их и затем переключимся
                    if (mainViewModel.currentProductDirty.value) {
                        viewLifecycleOwner.lifecycleScope.launch {
                            persistCurrentEditForFlow()
                            searchAndShowNow(code)
                        }
                    } else {
                        searchAndShow(code)
                    }
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    submit(); true
                } else false
            }
        }
        dialog.show()
        bindContextKeyboard(dialog.window?.decorView)
    }

    private fun openQueueSheet() {
        // Отправка делегируется централизованной идемпотентной логике в MainViewModel,
        // чтобы flush из очереди, из выхода и из logout вели себя одинаково.
        QueueDialogFragment().show(parentFragmentManager, QueueDialogFragment.TAG)
    }

    /**
     * Единый guard выхода из режима менеджера. Защищает и текущую несохранённую правку,
     * и накопленную очередь. Никогда не теряет данные молча.
     *  - Нет очереди: поведение как раньше (диалог по текущему товару).
     *  - Есть очередь: диалог с тремя действиями — отправить всё / выйти сохранив очередь / остаться.
     */
    private fun confirmManagerExit(onProceed: () -> Unit) {
        val dirty = mainViewModel.currentProductDirty.value
        val queueSize = mainViewModel.pendingQueueSize()

        if (queueSize == 0) {
            if (dirty) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Несохранённые изменения")
                    .setMessage("Вы изменили товар. Сохранить правку локально перед выходом?")
                    .setPositiveButton("Сохранить и выйти") { _, _ ->
                        viewLifecycleOwner.lifecycleScope.launch {
                            persistCurrentEditForFlow()
                            onProceed()
                        }
                    }
                    .setNeutralButton("Остаться", null)
                    .show()
            } else {
                onProceed()
            }
            return
        }

        val lines = mutableListOf<String>()
        if (dirty) lines += "• текущий товар изменён и не отправлен"
        lines += "• в очереди $queueSize ${pluralEdits(queueSize)}"
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Неотправленные изменения")
            .setMessage("Есть неотправленные данные:\n${lines.joinToString("\n")}\n\nЧто сделать?")
            .setPositiveButton("Отправить всё в 1С") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    if (dirty) persistCurrentEditForFlow()
                    val (_, fail) = mainViewModel.flushPendingQueue()
                    renderManagerState()
                    if (fail == 0 &&
                        mainViewModel.pendingQueueSize() == 0 &&
                        !mainViewModel.currentProductDirty.value
                    ) {
                        onProceed()
                    } else {
                        Toast.makeText(
                            requireContext(),
                            "Часть правок не отправлена — очередь сохранена",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .setNegativeButton("Выйти, сохранив очередь") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    if (dirty) persistCurrentEditForFlow()
                    onProceed()
                }
            }
            .setNeutralButton("Остаться", null)
            .show()
    }

    private fun editProduct() {
        val product = mainViewModel.currentProduct.value ?: return
        val container = GridLayout(requireContext()).apply {
            columnCount = 2
            setPadding(20.dp(), 4.dp(), 12.dp(), 8.dp())
        }
        val rate = currentSettings.rubPerAccountingUnit
        val art = createField("Артикул", product.articul, container)
        val name = createField("Наименование", product.namePrint.ifBlank { product.name }, container)
        val initialUe = when {
            product.priceUe > 0.0 -> product.priceUe
            rate > 0.0 && product.priceRub > 0.0 -> product.priceRub / rate
            else -> 0.0
        }
        val priceUe = createField(
            bulkPriceUeLabel(rate),
            if (initialUe > 0.0) String.format(Locale.US, "%.4f", initialUe) else "",
            container,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        )
        val priceRub = createField(
            "Цена, ₽",
            if (product.priceRub > 0.0) String.format(Locale.US, "%.2f", product.priceRub) else "",
            container,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        )
        val width = createField("Ширина", product.width, container)
        val comp = createField("Состав", product.composition, container)
        val brand = createAutocompleteField(
            label = "Бренд",
            value = product.brand,
            root = container,
            choices = effectiveKnownBrands(product)
        )
        val density = createField("Плотность", product.density, container)

        bindBulkPriceConversion(priceUe, priceRub, rate)
        bindBulkCompositionFormatting(comp)

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Массовая правка полей")
            .setView(container)
            .setPositiveButton("Сохранить", null)
            .setNegativeButton("Отмена", null)
            .create()

        dialog.setOnShowListener {
            val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            positiveButton.setOnClickListener {
                val normalizedComposition = CompositionValidator.normalize(comp.text.toString().trim())
                if (!CompositionValidator.isValid(normalizedComposition)) {
                    comp.error = "Сумма состава должна быть 100%"
                    return@setOnClickListener
                }
                val validatedBrand = when (val result = BrandRules.validate(
                    brand.text.toString(),
                    effectiveKnownBrands(product),
                    currentSettings.allowNewBrands
                )) {
                    is BrandRules.Result.Valid -> result.value
                    is BrandRules.Result.Invalid -> {
                        brand.error = result.message
                        return@setOnClickListener
                    }
                }

                val newUe = priceUe.text.toString().replace(',', '.').toDoubleOrNull()
                val newRubInput = priceRub.text.toString().replace(',', '.').toDoubleOrNull()
                val newRub = when {
                    newUe != null && newUe > 0.0 && rate > 0.0 -> newUe * rate
                    newRubInput != null && newRubInput > 0.0 -> newRubInput
                    else -> {
                        priceUe.error = "Введите цену"
                        priceRub.error = "Введите цену"
                        return@setOnClickListener
                    }
                }

                val updated = product.copy(
                    articul = art.text.toString().trim().uppercase(),
                    namePrint = name.text.toString().trim(),
                    priceUe = if (newUe != null && newUe > 0.0) newUe else if (rate > 0.0) newRub / rate else product.priceUe,
                    priceRub = newRub,
                    width = width.text.toString().trim(),
                    composition = normalizedComposition,
                    brand = validatedBrand,
                    density = density.text.toString().trim()
                )
                mainViewModel.setCurrentProduct(updated)
                renderProduct(updated)
                dialog.dismiss()
            }
        }

        dialog.show()
        bindContextKeyboard(dialog.window?.decorView)
    }

    private fun bindBulkPriceConversion(priceUe: EditText, priceRub: EditText, rate: Double) {
        if (rate <= 0.0) {
            priceUe.hint = "Курс не задан"
            return
        }
        val currency = currentSettings.oneCAccountingCurrency.ifBlank { "UE" }
        val source = if (currentSettings.rubPerAccountingUnitFromOneC) "из 1С" else "вручную"
        priceUe.hint = "Курс $source: ${formatRate(rate)} ₽/$currency"
        var updating = false
        priceUe.doAfterTextChanged {
            if (updating) return@doAfterTextChanged
            val ue = it?.toString()?.replace(',', '.')?.toDoubleOrNull() ?: return@doAfterTextChanged
            updating = true
            priceRub.setText(String.format(Locale.US, "%.2f", ue * rate))
            priceRub.setSelection(priceRub.text?.length ?: 0)
            updating = false
        }
        priceRub.doAfterTextChanged {
            if (updating) return@doAfterTextChanged
            val rub = it?.toString()?.replace(',', '.')?.toDoubleOrNull() ?: return@doAfterTextChanged
            updating = true
            priceUe.setText(String.format(Locale.US, "%.4f", rub / rate))
            priceUe.setSelection(priceUe.text?.length ?: 0)
            updating = false
        }
    }

    private suspend fun persistCurrentEditForFlow(showConfirmation: Boolean = false): Boolean {
        val product = mainViewModel.currentProduct.value ?: return false
        val baseline = mainViewModel.currentProductBaseline.value ?: return false
        if (ChangePreviewBuilder.build(baseline, product).isEmpty) return false
        mainViewModel.enqueueEditAndScheduleSync(baseline, product)
        val saved = product.copy(pendingPhotoBase64 = null)
        mainViewModel.markCurrentProductSynced(saved)
        mainViewModel.incrementSessionEdits()
        renderProduct(saved)
        if (showConfirmation) {
            Toast.makeText(
                requireContext(),
                "Сохранено локально • очередь: ${mainViewModel.pendingQueueSize()}",
                Toast.LENGTH_SHORT
            ).show()
        }
        return true
    }

    private fun bulkPriceUeLabel(rate: Double): String {
        if (rate <= 0.0) return "Цена, у.е."
        val currency = currentSettings.oneCAccountingCurrency.ifBlank { "UE" }
        val source = if (currentSettings.rubPerAccountingUnitFromOneC) "1С" else "ручн."
        return "Цена, $currency • ${formatRate(rate)} ₽/$currency $source"
    }

    private fun formatRate(rate: Double): String =
        String.format(Locale.US, "%.4f", rate).trimEnd('0').trimEnd('.')

    private fun bindBulkCompositionFormatting(input: EditText) {
        input.setText(CompositionValidator.normalize(input.text?.toString().orEmpty()))
        var formatting = false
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
            input.error = if (CompositionValidator.isValid(input.text?.toString().orEmpty())) null else "Сумма состава должна быть 100%"
        }
    }

    private fun maybeEditStockRow(row: StockRow) {
        if (isManagerMode()) editStockRow(row)
    }

    private fun editStockRow(existing: StockRow?) {
        val product = mainViewModel.currentProduct.value ?: return
        val dialogBinding = DialogStockRowEditBinding.inflate(layoutInflater)

        // ── Список складов из настроек: «Склад», «Магазин», «Розница»… ──
        val warehouses = buildWarehouseChoices(existing?.warehouse)
        val warehouseAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, warehouses)
        dialogBinding.warehouseSpinner.setAdapter(warehouseAdapter)
        val preselected = existing?.warehouse?.takeIf { it.isNotBlank() } ?: warehouses.firstOrNull().orEmpty()
        dialogBinding.warehouseSpinner.setText(preselected, false)
        dialogBinding.warehouseSpinner.keyListener = null  // запрет ввода с клавиатуры
        // Раскрытие списка при нажатии на поле — менеджер сразу видит все варианты
        dialogBinding.warehouseSpinner.setOnClickListener { dialogBinding.warehouseSpinner.showDropDown() }
        dialogBinding.warehouseSpinner.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) (v as? android.widget.AutoCompleteTextView)?.showDropDown()
        }

        // ── Автокомплит ячеек: знаем стеллажи AA1..AA6, AB1..AB6 → подсказка по префиксу ──
        val knownCells = effectiveKnownCells(product)
        val cellAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, knownCells)
        dialogBinding.cellInput.setAdapter(cellAdapter)
        dialogBinding.cellInput.threshold = 1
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
            val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            positiveButton.setOnClickListener {
                val warehouse = dialogBinding.warehouseSpinner.text?.toString().orEmpty().trim()
                val cell = TextNormalizers.normalizeCell(dialogBinding.cellInput.text?.toString().orEmpty())
                val meters = dialogBinding.metersInput.text?.toString().orEmpty().replace(',', '.').toDoubleOrNull()
                if (warehouse.isBlank()) {
                    Toast.makeText(requireContext(), "Выберите склад", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (!isKnownCell(cell)) {
                    dialogBinding.cellInputLayout.error = cellValidationMessage()
                    return@setOnClickListener
                }
                dialogBinding.cellInputLayout.error = null

                // Метраж пуст или 0 → трактуем как «всё ушло» из этой строки.
                // Для существующей: тот же путь, что и кнопка «Удалить» — списать/переместить.
                // Для новой: ругаемся, новую с 0 м нет смысла создавать.
                val isEffectivelyZero = meters == null || meters <= 0.0001
                if (isEffectivelyZero) {
                    if (existing == null) {
                        dialogBinding.metersInputLayout.error = "Введите метраж"
                        return@setOnClickListener
                    }
                    dialogBinding.metersInputLayout.error = null
                    if (existing.meters > 0.001) {
                        dialog.dismiss()
                        askMoveOrWriteoff(
                            fromRow = existing,
                            metersGone = existing.meters,
                            currentProduct = product,
                            onResolved = { targetRowOrNull ->
                                applyStockChange(
                                    product = product,
                                    existing = existing,
                                    updatedExisting = null,
                                    moveTarget = targetRowOrNull
                                )
                            }
                        )
                    } else {
                        applyStockChange(product, existing, null, null)
                        dialog.dismiss()
                    }
                    return@setOnClickListener
                }

                val safeMeters = meters!!
                val row = StockRow(warehouse = warehouse, cell = cell, meters = safeMeters)

                // Если редактируется существующая строка и метраж УМЕНЬШИЛСЯ — спрашиваем
                // куда делся метраж: списано или перемещено. Это явный путь для генератора.
                if (existing != null) {
                    val diff = existing.meters - safeMeters
                    if (diff > 0.001) {
                        dialog.dismiss()
                        askMoveOrWriteoff(
                            fromRow = existing,
                            metersGone = diff,
                            currentProduct = product,
                            onResolved = { targetRowOrNull ->
                                applyStockChange(
                                    product = product,
                                    existing = existing,
                                    updatedExisting = row,
                                    moveTarget = targetRowOrNull
                                )
                            }
                        )
                        return@setOnClickListener
                    }
                }

                applyStockChange(
                    product = product,
                    existing = existing,
                    updatedExisting = row,
                    moveTarget = null
                )
                dialog.dismiss()
            }
            dialogBinding.cellInput.setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_NEXT || isHardwareEnter(event)) {
                    focusMetersInput(dialogBinding)
                    true
                } else {
                    false
                }
            }
            dialogBinding.metersInput.setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_DONE || isHardwareEnter(event)) {
                    positiveButton.performClick()
                    true
                } else {
                    false
                }
            }
            dialogBinding.cellInput.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && isEnterKey(keyCode)) {
                    focusMetersInput(dialogBinding)
                    true
                } else {
                    false
                }
            }
            dialogBinding.metersInput.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && isEnterKey(keyCode)) {
                    positiveButton.performClick()
                    true
                } else {
                    false
                }
            }
            if (existing != null) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    // Удаление строки — спрашиваем «списано или перемещено», только если в строке был метраж
                    if (existing.meters > 0.001) {
                        dialog.dismiss()
                        askMoveOrWriteoff(
                            fromRow = existing,
                            metersGone = existing.meters,
                            currentProduct = product,
                            onResolved = { targetRowOrNull ->
                                applyStockChange(
                                    product = product,
                                    existing = existing,
                                    updatedExisting = null,
                                    moveTarget = targetRowOrNull
                                )
                            }
                        )
                    } else {
                        applyStockChange(
                            product = product,
                            existing = existing,
                            updatedExisting = null,
                            moveTarget = null
                        )
                        dialog.dismiss()
                    }
                }
            }
        }
        dialog.show()
        bindContextKeyboard(dialog.window?.decorView)
    }

    /**
     * Применяет изменение строки остатков к товару.
     * @param existing исходная строка (null для новой)
     * @param updatedExisting обновлённая строка (null для удаления)
     * @param moveTarget если указано, добавляется/увеличивается строка в целевом складе
     *                   (метраж = существующий - обновлённый, либо весь existing.meters если удаление)
     */
    private fun applyStockChange(
        product: Product,
        existing: StockRow?,
        updatedExisting: StockRow?,
        moveTarget: StockRow?
    ) {
        val rows = product.stockRows.toMutableList()
        when {
            existing == null && updatedExisting != null -> rows.add(updatedExisting)
            existing != null && updatedExisting != null -> {
                val idx = rows.indexOf(existing)
                if (idx >= 0) rows[idx] = updatedExisting
            }
            existing != null && updatedExisting == null -> rows.remove(existing)
        }
        if (moveTarget != null) {
            // Если в списке уже есть строка с тем же складом+ячейкой — увеличиваем её метраж,
            // иначе добавляем новую.
            val targetIdx = rows.indexOfFirst {
                it.warehouse.equals(moveTarget.warehouse, ignoreCase = true) &&
                    it.cell.equals(moveTarget.cell, ignoreCase = true)
            }
            if (targetIdx >= 0) {
                val merged = rows[targetIdx].copy(meters = rows[targetIdx].meters + moveTarget.meters)
                rows[targetIdx] = merged
            } else {
                rows.add(moveTarget)
            }
        }
        val updated = product.copy(stockRows = rows)
        mainViewModel.setCurrentProduct(updated)
        renderProduct(updated)
    }

    /**
     * Показывает диалог уточнения «списано или перемещено» при уменьшении метража или удалении строки.
     * Если выбрано «Перемещено», менеджер выбирает целевой склад и ячейку, и onResolved получает
     * новую StockRow с этими координатами и метражом = metersGone. Если «Списано» — onResolved(null).
     */
    private fun askMoveOrWriteoff(
        fromRow: StockRow,
        metersGone: Double,
        currentProduct: Product,
        onResolved: (StockRow?) -> Unit
    ) {
        val dialogBinding = DialogMoveOrWriteoffBinding.inflate(layoutInflater)
        dialogBinding.moveOrWriteoffSummary.text = buildString {
            append("Из ${fromRow.warehouse.ifBlank { "—" }} / ${fromRow.cell.ifBlank { "—" }} ")
            append("уходит ${"%.2f".format(metersGone)} м.\n")
            append("Что произошло с этим метражом?")
        }

        val warehouses = buildWarehouseChoices()
            .filterNot { it.equals(fromRow.warehouse, ignoreCase = true) }
            // позволяем перемещать на тот же склад в другую ячейку — поэтому добавляем обратно
            .let { it + fromRow.warehouse }
            .distinct()
        val whAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, warehouses)
        dialogBinding.targetWarehouseInput.setAdapter(whAdapter)
        dialogBinding.targetWarehouseInput.keyListener = null  // запрет ввода с клавиатуры
        dialogBinding.targetWarehouseInput.setOnClickListener { dialogBinding.targetWarehouseInput.showDropDown() }
        dialogBinding.targetWarehouseInput.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) (v as? android.widget.AutoCompleteTextView)?.showDropDown()
        }
        warehouses.firstOrNull { !it.equals(fromRow.warehouse, ignoreCase = true) }
            ?.let { dialogBinding.targetWarehouseInput.setText(it, false) }

        // Автокомплит ячеек по известным позициям из настроек (АА1..АА6 и т.п.)
        val knownCells = effectiveKnownCells(currentProduct)
        val cellAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, knownCells)
        dialogBinding.targetCellInput.setAdapter(cellAdapter)
        dialogBinding.targetCellInput.threshold = 1

        dialogBinding.moveOrWriteoffGroup.setOnCheckedChangeListener { _, checkedId ->
            dialogBinding.moveTargetBlock.isVisible = checkedId == R.id.option_move
        }

        var normalizingCell = false
        dialogBinding.targetCellInput.doAfterTextChanged {
            if (normalizingCell) return@doAfterTextChanged
            val normalized = TextNormalizers.normalizeCell(it?.toString().orEmpty())
            if (normalized != it?.toString().orEmpty()) {
                normalizingCell = true
                dialogBinding.targetCellInput.setText(normalized)
                dialogBinding.targetCellInput.setSelection(dialogBinding.targetCellInput.text?.length ?: 0)
                normalizingCell = false
            }
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Куда делся метраж?")
            .setView(dialogBinding.root)
            .setCancelable(false)
            .setPositiveButton("Подтвердить", null)
            .setNegativeButton("Отмена", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val isMove = dialogBinding.moveOrWriteoffGroup.checkedRadioButtonId == R.id.option_move
                if (!isMove) {
                    onResolved(null)
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val targetWh = dialogBinding.targetWarehouseInput.text?.toString().orEmpty().trim()
                val targetCell = TextNormalizers.normalizeCell(dialogBinding.targetCellInput.text?.toString().orEmpty())
                if (targetWh.isBlank()) {
                    Toast.makeText(requireContext(), "Выберите склад назначения", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (!isKnownCell(targetCell)) {
                    dialogBinding.targetCellInput.error = cellValidationMessage()
                    return@setOnClickListener
                }
                if (targetWh.equals(fromRow.warehouse, ignoreCase = true) &&
                    targetCell.equals(fromRow.cell, ignoreCase = true)) {
                    Toast.makeText(requireContext(), "Целевая позиция совпадает с исходной", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                onResolved(StockRow(warehouse = targetWh, cell = targetCell, meters = metersGone))
                dialog.dismiss()
            }
        }
        dialog.show()
        bindContextKeyboard(dialog.window?.decorView)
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

    private fun stockRowDisplayComparator(): Comparator<StockRow> =
        compareBy<StockRow>(
            { WarehouseNames.fixedOrderIndex(it.warehouse) },
            { WarehouseNames.normalizeName(it.warehouse).lowercase(Locale.getDefault()) },
            { it.cell.trim().lowercase(Locale.getDefault()) }
        )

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

    private fun createField(label: String, value: String, root: GridLayout, inputType: Int = InputType.TYPE_CLASS_TEXT): EditText {
        return createInputField(label, value, root, inputType, emptyList())
    }

    private fun createAutocompleteField(
        label: String,
        value: String,
        root: GridLayout,
        choices: List<String>
    ): EditText {
        return createInputField(
            label,
            value,
            root,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            choices
        )
    }

    private fun createInputField(
        label: String,
        value: String,
        root: GridLayout,
        inputType: Int,
        choices: List<String>
    ): EditText {
        val fieldGroup = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(0, 8.dp(), 8.dp(), 0)
            }
        }

        if (root.childCount % 2 == 1) {
            (fieldGroup.layoutParams as GridLayout.LayoutParams).setMargins(8.dp(), 8.dp(), 0, 0)
        }

        val labelView = TextView(requireContext()).apply {
            text = label.uppercase(Locale.getDefault())
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
            textSize = 10f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            includeFontPadding = false
        }
        fieldGroup.addView(labelView)

        val input = if (choices.isEmpty()) {
            EditText(requireContext())
        } else {
            AutoCompleteTextView(requireContext()).apply {
                BrandFieldHelper.configure(this, choices)
            }
        }.apply {
            hint = label
            setText(value)
            this.inputType = inputType
            background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_dialog_text_field)
            minHeight = 52.dp()
            setPadding(14.dp(), 10.dp(), 14.dp(), 10.dp())
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(requireContext(), R.color.text_hint))
            textSize = 15f
            isSingleLine = true
            maxLines = 1
            setSelectAllOnFocus(true)
            imeOptions = EditorInfo.IME_ACTION_NEXT
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 5.dp()
            }
        }
        fieldGroup.addView(input)
        root.addView(fieldGroup)
        return input
    }

    private fun isKnownCell(cell: String): Boolean {
        if (cell.isBlank()) return true
        val knownCells = effectiveKnownCells(mainViewModel.currentProduct.value)
        return knownCells.any { it.equals(cell, ignoreCase = true) }
    }

    private fun effectiveKnownCells(product: Product?): List<String> =
        DemoReferenceResolver.effectiveKnownCells(currentSettings, product)

    private fun effectiveKnownBrands(product: Product?): List<String> =
        DemoReferenceResolver.effectiveKnownBrands(currentSettings, product)

    private fun cellValidationMessage(): String =
        "Ячейка не найдена в справочнике. Обновите справочники или включите демо-ячейки."

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()

    private fun isHardwareEnter(event: KeyEvent?): Boolean =
        event?.action == KeyEvent.ACTION_DOWN &&
            isEnterKey(event.keyCode)

    private fun isEnterKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun focusMetersInput(dialogBinding: DialogStockRowEditBinding) {
        dialogBinding.metersInput.requestFocus()
        dialogBinding.metersInput.selectAll()
    }

    private fun searchAndShow(code: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            searchAndShowNow(code)
        }
    }

    private suspend fun searchAndShowNow(code: String, allowCharacteristicPicker: Boolean = true) {
        val result = appContainer.productRepository.searchProductByCode(code)
        result.onSuccess {
            if (!allowCharacteristicPicker || !it.selectedCharacteristicUid.isNullOrBlank()) {
                mainViewModel.openProduct(it)
            } else {
                openResolvedProduct(it)
            }
        }
            .onFailure {
                Toast.makeText(requireContext(), it.message ?: getString(R.string.error_product_not_found), Toast.LENGTH_LONG).show()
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

    /**
     * Проверка: используем cream-вариант layout (с чипами и эйбоу-лейблами).
     * В этих layout-ах значения отображаются БЕЗ префикса — лейбл уже встроен в чип.
     */
    private fun isChipLayout(): Boolean = _binding?.articulChip != null

    /** Окончание для слова «правка» — 1 правка, 2 правки, 5 правок. */
    private fun pluralEdits(n: Int): String {
        val mod10 = n % 10
        val mod100 = n % 100
        return when {
            mod10 == 1 && mod100 != 11 -> "правка"
            mod10 in 2..4 && mod100 !in 12..14 -> "правки"
            else -> "правок"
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
        const val AUTO_CLOSE_MS = 30_000L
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
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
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
