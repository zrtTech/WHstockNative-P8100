package ru.whstock.app.ui.kiosk

import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.recyclerview.widget.GridLayoutManager
import ru.whstock.app.ui.adapter.A4DialogAdapter
import ru.whstock.app.ui.adapter.A4Slot
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import ru.whstock.app.MainActivity
import ru.whstock.app.R
import ru.whstock.app.core.common.setSafeOnClickListener
import ru.whstock.app.ui.showCharacteristicPicker
import ru.whstock.app.databinding.DialogA4PreviewBinding
import ru.whstock.app.databinding.FragmentKioskBinding
import ru.whstock.app.domain.model.Product
import ru.whstock.app.ui.A4BufferAddResult
import ru.whstock.app.domain.model.A4ItemDetails
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.appContainer
import ru.whstock.app.ui.keyboard.bindContextKeyboard
import ru.whstock.app.core.scanner.ClipboardScanHelper
import ru.whstock.app.core.scanner.ScanConsumer
import ru.whstock.app.core.scanner.ManagerQrCodes
import ru.whstock.app.ui.adapter.A4PanelAdapter
import android.widget.FrameLayout
import kotlin.math.min
import kotlin.math.roundToInt

class KioskFragment : Fragment(), ScanConsumer {
    private var _binding: FragmentKioskBinding? = null
    private val binding get() = _binding!!

    private val mainViewModel by activityViewModels<MainViewModel> { MainViewModel.factory(appContainer) }
    private val viewModel by viewModels<KioskViewModel> { KioskViewModel.factory(appContainer) }
    private var a4Dialog: AlertDialog? = null
    private var a4DialogBinding: DialogA4PreviewBinding? = null
    private var a4DialogAdapter: A4DialogAdapter? = null
    private var a4PanelAdapter: A4PanelAdapter? = null

    // true — последний поиск был инициирован сканером штрихкода.
    // В этом случае характеристики не запрашиваем, т.к. штрихкод уже однозначен.
    private var lastSearchFromBarcode = false
    private var clearInlineSearchOnFocus = false

    // Скринсейвер: показывается после SCREENSAVER_DELAY_MS бездействия
    private var screensaverView: View? = null
    private var idleJob: Job? = null
    private var windowFocusListener: ViewTreeObserver.OnWindowFocusChangeListener? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentKioskBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        applySystemBarInsets(view)
        // Если в текущем layout есть встроенное поле поиска (планшет-ландшафт),
        // кнопка ищет напрямую из него, без диалога.
        val inlineInput = binding.manualSearchInput
        if (inlineInput != null) {
            binding.manualSearchButton.setSafeOnClickListener {
                val value = inlineInput.text.toString().trim()
                if (value.isNotBlank()) searchFromInput(value)
            }
            inlineInput.setOnEditorActionListener { _, _, _ ->
                val value = inlineInput.text.toString().trim()
                if (value.isNotBlank()) searchFromInput(value)
                true
            }
            inlineInput.setOnKeyListener { _, keyCode, event ->
                val submitKey = keyCode == KeyEvent.KEYCODE_ENTER ||
                    keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                    keyCode == KeyEvent.KEYCODE_TAB
                if (submitKey && event.action == KeyEvent.ACTION_DOWN) {
                    val value = inlineInput.text.toString().trim()
                    if (value.isNotBlank()) searchFromInput(value)
                    true
                } else {
                    false
                }
            }
        } else {
            // На телефоне — открываем диалог как раньше
            binding.manualSearchButton.setSafeOnClickListener { showManualSearchDialog() }
        }
        binding.kioskClipboardPasteButton.setSafeOnClickListener {
            pasteFromClipboardIntoSearch(userInitiated = true)
        }
        binding.loginButton.setSafeOnClickListener { (requireActivity() as MainActivity).showLoginDialog(customerMode = false) }
        binding.a4ToggleButton.setSafeOnClickListener {
            mainViewModel.setA4CollectMode(!mainViewModel.a4CollectMode.value)
        }
        binding.a4PreviewButton.setSafeOnClickListener { showA4PreviewDialog() }
        setupInlinePanelIfPresent(view)
        setupScreensaver(view)

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.loading.collectLatest { binding.progressBar.visibility = if (it) View.VISIBLE else View.GONE }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.error.collectLatest { error ->
                error?.let { Toast.makeText(requireContext(), it, Toast.LENGTH_LONG).show() }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.product.collectLatest { product ->
                product?.let { openProduct(it) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.a4CollectMode.collectLatest {
                renderKioskA4Status()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.a4Buffer.collectLatest {
                renderKioskA4Status()
                renderA4PreviewDialog()
            }
        }

        registerWindowFocusForClipboardPaste()
    }

    private fun applySystemBarInsets(view: View) {
        val initialBottom = view.paddingBottom
        val initialStart = view.paddingStart
        val initialEnd = view.paddingEnd
        ViewCompat.setOnApplyWindowInsetsListener(view) { target, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            target.updatePadding(
                left = initialStart + bars.left,
                right = initialEnd + bars.right,
                bottom = initialBottom + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    override fun onResume() {
        super.onResume()
        focusInlineSearchIfPresent()
    }

    private fun registerWindowFocusForClipboardPaste() {
        if (windowFocusListener != null) return
        val root = binding.root
        windowFocusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (!hasFocus || _binding == null) return@OnWindowFocusChangeListener
            focusInlineSearchIfPresent()
            viewLifecycleOwner.lifecycleScope.launch {
                val s = appContainer.settingsRepository.getSettings()
                if (s.scanPasteFromClipboardOnFocus) {
                    pasteFromClipboardIntoSearch(userInitiated = false)
                }
            }
        }
        root.viewTreeObserver.addOnWindowFocusChangeListener(windowFocusListener)
    }

    private fun focusInlineSearchIfPresent() {
        val input = binding.manualSearchInput ?: return
        input.post {
            input.requestFocus()
            if (clearInlineSearchOnFocus) {
                input.text?.clear()
                clearInlineSearchOnFocus = false
            } else {
                input.selectAll()
            }
        }
    }

    /**
     * Вставка текста из буфера как запрос поиска (кнопка или авто при фокусе окна, если включено в настройках).
     */
    private fun pasteFromClipboardIntoSearch(userInitiated: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            val s = appContainer.settingsRepository.getSettings()
            val text = ClipboardScanHelper.readPlainText(requireContext())?.trim().orEmpty()
            if (text.isBlank()) {
                if (userInitiated) {
                    Toast.makeText(requireContext(), R.string.kiosk_clipboard_empty, Toast.LENGTH_SHORT).show()
                }
                return@launch
            }
            if (text.length < s.scanMinCodeLength) {
                if (userInitiated) {
                    Toast.makeText(
                        requireContext(),
                        "Текст в буфере короче минимальной длины (${s.scanMinCodeLength})",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                return@launch
            }
            searchFromInput(text)
        }
    }

    override fun onScan(code: String) {
        // Будим экран из скринсейвера
        dismissScreensaver()

        // QR-коды для запуска менеджерского режима прямо из киоска:
        // Распознаём форматы: LOGIN:xxx  MANAGER:xxx  WHMGR:xxx  или точное значение MANAGER_MODE
        if (ManagerQrCodes.isCandidate(code)) {
            handleManagerQr(code)
            return
        }
        val collectForA4 = a4Dialog?.isShowing == true || mainViewModel.a4CollectMode.value
        if (collectForA4) {
            lifecycleScope.launch {
                collectA4Item(code, clearInputAfter = false, refocusInput = false)
                a4Dialog?.dismiss()
                searchScannedProduct(code)
            }
            return
        }
        searchScannedProduct(code)
    }

    private fun searchScannedProduct(rawCode: String) {
        val code = rawCode.trim()
        if (code.isBlank()) return
        resetIdleTimer()
        binding.manualSearchInput?.text?.clear()
        lastSearchFromBarcode = true
        viewModel.search(code)
    }

    /** Поиск по артикулу вручную из inline-поля (без диалога). */
    private fun searchFromInput(value: String) {
        resetIdleTimer()
        lastSearchFromBarcode = false
        val v = value.trim()
        if (v.isBlank()) return
        binding.manualSearchInput?.text?.clear()
        if (mainViewModel.a4CollectMode.value) {
            lifecycleScope.launch { collectA4Item(v, clearInputAfter = false, refocusInput = true) }
            return
        }
        viewModel.search(v, explicitType = if (v.contains("-")) null else "articul")
    }

    private fun showManualSearchDialog() {
        val input = EditText(requireContext()).apply {
            hint = "Артикул или штрихкод"
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_dialog_text_field)
            minHeight = 56.dp()
            setPadding(16.dp(), 12.dp(), 16.dp(), 12.dp())
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(requireContext(), R.color.text_hint))
            textSize = 16f
            isSingleLine = true
            setSelectAllOnFocus(true)
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Поиск товара")
            .setView(input)
            .setPositiveButton("Найти", null)
            .setNegativeButton("Отмена", null)
            .setNeutralButton(R.string.kiosk_paste_from_clipboard, null)
            .create()
        dialog.setOnShowListener {
            val submit = {
                val value = input.text.toString().trim()
                if (value.isNotBlank()) {
                    lastSearchFromBarcode = false
                    if (mainViewModel.a4CollectMode.value) {
                        lifecycleScope.launch { collectA4Item(value, clearInputAfter = false, refocusInput = false) }
                    } else {
                        viewModel.search(value, explicitType = if (value.contains("-")) null else "articul")
                    }
                    dialog.dismiss()
                } else {
                    input.error = "Введите артикул или штрихкод"
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val text = ClipboardScanHelper.readPlainText(requireContext())?.trim().orEmpty()
                if (text.isBlank()) {
                    Toast.makeText(requireContext(), R.string.kiosk_clipboard_empty, Toast.LENGTH_SHORT).show()
                } else {
                    input.setText(text)
                    input.selectAll()
                }
            }
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    submit()
                    true
                } else {
                    false
                }
            }
            input.requestFocus()
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        dialog.setOnDismissListener {
            focusInlineSearchIfPresent()
        }
        dialog.show()
        bindContextKeyboard(dialog.window?.decorView)
    }

    private fun openProduct(product: Product) {
        // Штрихкод однозначно указывает на характеристику → сразу показываем без выбора.
        // Артикул с несколькими характеристиками → предлагаем выбрать.
        if (!lastSearchFromBarcode && product.characteristics.size > 1) {
            showCharacteristicPicker(product) { selected -> showProduct(selected) }
        } else {
            // Одна характеристика или штрихкод — открываем сразу
            val resolved = if (product.characteristics.size == 1) {
                val c = product.characteristics[0]
                product.copy(
                    priceRub = c.priceRub.takeIf { it > 0 } ?: product.priceRub,
                    stockRows = c.stockRows.ifEmpty { product.stockRows },
                    selectedCharacteristicUid = c.uid,
                    selectedCharacteristicName = c.name
                )
            } else product
            showProduct(resolved)
        }
        viewModel.clearProduct()
    }

    private fun showProduct(product: Product) {
        binding.manualSearchInput?.text?.clear()
        clearInlineSearchOnFocus = true
        mainViewModel.openProduct(product)
        (requireActivity() as MainActivity).openProductCard()
    }

    private fun setupInlinePanelIfPresent(view: View) {
        val panelList = view.findViewById<RecyclerView>(R.id.a4_panel_list) ?: return
        val emptyState = view.findViewById<View>(R.id.a4_panel_empty_state)
        val adapter = A4PanelAdapter { article ->
            val index = mainViewModel.a4Buffer.value.indexOf(article)
            if (index >= 0) mainViewModel.removeA4Item(index)
        }
        a4PanelAdapter = adapter
        panelList.layoutManager = if (view.findViewById<View?>(R.id.kiosk_a4_panel) != null) {
            GridLayoutManager(requireContext(), 2)
        } else {
            LinearLayoutManager(requireContext())
        }
        panelList.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.a4Buffer.collectLatest { buffer ->
                adapter.submitList(buffer.toList())
                emptyState?.isVisible = buffer.isEmpty()
            }
        }
    }

    private fun renderKioskA4Status() {
        if (_binding == null) return
        val count = mainViewModel.a4Buffer.value.size
        val collectMode = mainViewModel.a4CollectMode.value
        binding.a4Status.text = buildString {
            append("$count/${MainViewModel.A4_BUFFER_LIMIT}")
            append(if (collectMode) " • сбор" else " • киоск")
        }
        binding.a4ToggleButton.text =
            if (collectMode) "Идёт сбор A4" else "Включить сбор A4"
        applyA4ModeColors(collectMode)
    }

    private fun applyA4ModeColors(collectMode: Boolean) {
        if (_binding == null) return
        val hasSidePanel = binding.root.findViewById<RecyclerView>(R.id.a4_panel_list) != null
        val hasLightA4Panel = binding.root.findViewById<View>(R.id.kiosk_a4_panel) != null
        val activeFill = ContextCompat.getColor(requireContext(), R.color.kiosk_collect_fill)
        val activeStroke = ContextCompat.getColor(requireContext(), R.color.kiosk_collect_stroke)
        val activeText = ContextCompat.getColor(requireContext(), R.color.on_primary)
        val activeTextOnLight = ContextCompat.getColor(requireContext(), R.color.kiosk_collect_text)
        val inactiveStroke = ContextCompat.getColor(
            requireContext(),
            if (hasSidePanel || hasLightA4Panel) R.color.outline else R.color.kiosk_outline_on_dark
        )
        val inactiveText = ContextCompat.getColor(
            requireContext(),
            if (hasSidePanel || hasLightA4Panel) R.color.primary else R.color.kiosk_text_subtle
        )

        binding.a4ToggleButton.backgroundTintList = ColorStateList.valueOf(
            if (collectMode) activeFill else ContextCompat.getColor(requireContext(), android.R.color.transparent)
        )
        binding.a4ToggleButton.setTextColor(if (collectMode) activeText else inactiveText)
        binding.a4ToggleButton.strokeColor = ColorStateList.valueOf(if (collectMode) activeStroke else inactiveStroke)
        binding.a4ToggleButton.strokeWidth = if (collectMode) 2.dp() else 1.dp()

        binding.a4Status.setTextColor(if (collectMode) activeTextOnLight else inactiveText)
        binding.a4Status.setTypeface(
            binding.a4Status.typeface,
            if (collectMode) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
        )

        binding.a4PreviewButton.strokeColor = ColorStateList.valueOf(if (collectMode) activeStroke else inactiveStroke)
        binding.a4PreviewButton.setTextColor(if (collectMode) activeTextOnLight else inactiveText)
    }

    private fun showA4PreviewDialog() {
        if (a4Dialog?.isShowing == true) {
            focusA4Input()
            return
        }
        val dialogBinding = DialogA4PreviewBinding.inflate(layoutInflater)
        a4DialogBinding = dialogBinding
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dialogBinding.root)
            .create()
        a4Dialog = dialog

        dialogBinding.addButton.setOnClickListener { addA4ItemFromManualInput() }
        dialogBinding.clearButton.setOnClickListener {
            mainViewModel.clearA4Buffer()
            focusA4Input()
        }
        dialogBinding.printButton.setOnClickListener { printA4Buffer(closeAfter = true) }
        dialogBinding.closeButton.setOnClickListener { dialog.dismiss() }
        dialogBinding.manualArtInput.setOnEditorActionListener { _, actionId, event ->
            val actionDone = actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_SEARCH
            val enterPressed = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionDone || enterPressed) {
                addA4ItemFromManualInput()
                true
            } else {
                false
            }
        }

        val adapter = A4DialogAdapter(
            onDelete = { index -> mainViewModel.removeA4Item(index); focusA4Input() }
        )
        a4DialogAdapter = adapter
        dialogBinding.slotsGrid.layoutManager = GridLayoutManager(requireContext(), 5)
        dialogBinding.slotsGrid.adapter = adapter

        dialog.setOnDismissListener {
            a4DialogAdapter = null
            a4DialogBinding = null
            a4Dialog = null
        }

        dialog.show()
        bindContextKeyboard(dialog.window?.decorView)
        val dialogWidth = (resources.displayMetrics.widthPixels * 0.96f).roundToInt()
        val dialogHeight = (resources.displayMetrics.heightPixels * 0.92f).roundToInt()
        dialog.window?.setLayout(dialogWidth, dialogHeight)
        renderA4PreviewDialog()
        focusA4Input()
    }

    private fun addA4ItemFromManualInput() {
        val dialogBinding = a4DialogBinding ?: return
        val code = dialogBinding.manualArtInput.text?.toString()?.trim().orEmpty()
        if (code.isBlank()) return
        lifecycleScope.launch {
            val result = collectA4Item(code, clearInputAfter = false, refocusInput = true)
            if (result.status != A4BufferAddResult.Status.FULL) {
                dialogBinding.manualArtInput.text?.clear()
            }
            focusA4Input()
        }
    }

    private suspend fun collectA4Item(
        code: String,
        clearInputAfter: Boolean,
        refocusInput: Boolean
    ): A4BufferAddResult {
        val raw = code.trim().uppercase()
        if (raw.isBlank()) {
            if (clearInputAfter) {
                a4DialogBinding?.manualArtInput?.text?.clear()
            }
            if (refocusInput) focusA4Input()
            return A4BufferAddResult(A4BufferAddResult.Status.EMPTY, "")
        }
        val product = appContainer.productRepository.searchProductByCode(raw).getOrNull()
        val art = (product?.articul ?: raw)
            .trim()
            .uppercase()
        val result = mainViewModel.tryAddA4Item(art)
        product?.let {
            mainViewModel.upsertA4Details(
                A4ItemDetails(
                    art = art,
                    priceRub = it.priceRub,
                    totalMeters = it.stockRows.sumOf { row -> row.meters }
                )
            )
        }
        when (result.status) {
            A4BufferAddResult.Status.ADDED -> {
                Toast.makeText(requireContext(), "Добавлено в A4: ${result.art}", Toast.LENGTH_SHORT).show()
            }
            A4BufferAddResult.Status.DUPLICATE -> {
                flashA4Duplicate(result.index)
                Toast.makeText(requireContext(), "${result.art} уже в листе", Toast.LENGTH_SHORT).show()
            }
            A4BufferAddResult.Status.FULL -> {
                Toast.makeText(requireContext(), "Лист заполнен (10/10) — удалите лишнее", Toast.LENGTH_SHORT).show()
            }
            A4BufferAddResult.Status.EMPTY -> Unit
        }
        if (clearInputAfter && result.status != A4BufferAddResult.Status.FULL) {
            a4DialogBinding?.manualArtInput?.text?.clear()
        }
        if (refocusInput) {
            focusA4Input()
        }
        return result
    }

    private fun renderA4PreviewDialog() {
        val dialogBinding = a4DialogBinding ?: return
        val items = mainViewModel.a4Buffer.value
        val details = mainViewModel.a4Details.value
        val count = items.size
        dialogBinding.a4PreviewStatus.text = "$count/${MainViewModel.A4_BUFFER_LIMIT}"
        dialogBinding.a4PreviewHint.text = if (count == 0) {
            "Буфер A4 пуст"
        } else {
            "В листе $count уникальных позиций. Можно сканировать новые товары, удалять лишние и печатать готовый набор."
        }
        dialogBinding.a4Progress.progress = count * 10
        dialogBinding.printButton.isEnabled = count > 0
        dialogBinding.clearButton.isEnabled = count > 0

        // Build full slot list (always A4_BUFFER_LIMIT items, null art = empty slot)
        val slots = List(MainViewModel.A4_BUFFER_LIMIT) { i ->
            val art = items.getOrNull(i)
            val info = art?.let { details[it] }
            A4Slot(i, art, info?.priceRub, info?.totalMeters)
        }
        a4DialogAdapter?.submitList(slots)
    }

    private fun flashA4Duplicate(index: Int) {
        val rv = a4DialogBinding?.slotsGrid ?: return
        val holder = rv.findViewHolderForAdapterPosition(index) as? A4DialogAdapter.SlotViewHolder
        holder?.flashDuplicate()
        viewLifecycleOwner.lifecycleScope.launch {
            delay(450)
            if (a4DialogBinding != null) {
                holder?.resetStyle(A4Slot(index, mainViewModel.a4Buffer.value.getOrNull(index)))
            }
        }
    }

    private fun printA4Buffer(closeAfter: Boolean) {
        val items = mainViewModel.a4PrintItems()
        if (items.isEmpty()) {
            Toast.makeText(requireContext(), "Буфер A4 пуст", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val result = appContainer.printRepository.printA4(items)
            if (result.isSuccess) {
                Toast.makeText(requireContext(), result.getOrNull()?.message ?: "A4 передан в печать", Toast.LENGTH_SHORT).show()
                mainViewModel.clearA4Buffer()
                if (closeAfter) {
                    a4Dialog?.dismiss()
                }
            } else {
                Toast.makeText(
                    requireContext(),
                    result.exceptionOrNull()?.message ?: getString(R.string.error_print_failed),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun focusA4Input() {
        val dialogBinding = a4DialogBinding ?: return
        dialogBinding.manualArtInput.post {
            dialogBinding.manualArtInput.requestFocus()
            dialogBinding.manualArtInput.setSelection(dialogBinding.manualArtInput.text?.length ?: 0)
        }
    }

    private fun handleManagerQr(code: String) {
        if (ManagerQrCodes.isPromptOnly(code)) {
            (requireActivity() as MainActivity).showLoginDialog(customerMode = false)
            return
        }
        lifecycleScope.launch {
            val employee = mainViewModel.authenticateEmployeeQr(code)
            if (employee == null) {
                Toast.makeText(requireContext(), "QR сотрудника не распознан", Toast.LENGTH_LONG).show()
                (requireActivity() as MainActivity).showLoginDialog(customerMode = false)
                return@launch
            }
            mainViewModel.activateManagerEmployee(employee)
            Toast.makeText(requireContext(), "Менеджер: ${employee.name}", Toast.LENGTH_SHORT).show()
            (requireActivity() as MainActivity).openDocumentList(
                ru.whstock.app.domain.model.DocumentType.RECEIVE
            )
        }
    }

    // ════════════════════════════════════════════════
    //  СКРИНСЕЙВЕР: появляется при простое, исчезает
    //  от нажатия или сканирования штрихкода
    // ════════════════════════════════════════════════

    private fun setupScreensaver(view: View) {
        screensaverView = view.findViewById(R.id.screensaver_overlay) ?: return
        screensaverView?.setOnClickListener { dismissScreensaver() }
        resetIdleTimer()
    }

    private fun resetIdleTimer() {
        idleJob?.cancel()
        val overlay = screensaverView ?: return
        idleJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                delay(SCREENSAVER_DELAY_MS)
                val activityReady = isResumed && requireActivity().hasWindowFocus()
                val modalOpen = a4Dialog?.isShowing == true
                if (activityReady && !modalOpen) {
                    overlay.visibility = View.VISIBLE
                    return@launch
                }
            }
        }
    }

    private fun dismissScreensaver() {
        screensaverView?.let {
            if (it.visibility == View.VISIBLE) it.visibility = View.GONE
        }
        resetIdleTimer()
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).roundToInt()

    override fun onDestroyView() {
        windowFocusListener?.let { listener ->
            _binding?.root?.viewTreeObserver?.removeOnWindowFocusChangeListener(listener)
        }
        windowFocusListener = null
        idleJob?.cancel()
        a4Dialog?.dismiss()
        a4DialogAdapter = null
        a4DialogBinding = null
        a4PanelAdapter = null
        screensaverView = null
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        const val SCREENSAVER_DELAY_MS = 60_000L
    }
}
