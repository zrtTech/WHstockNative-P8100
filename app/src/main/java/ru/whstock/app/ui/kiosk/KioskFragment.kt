package ru.whstock.app.ui.kiosk

import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.GridLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import ru.whstock.app.MainActivity
import ru.whstock.app.R
import ru.whstock.app.databinding.DialogA4PreviewBinding
import ru.whstock.app.databinding.FragmentKioskBinding
import ru.whstock.app.databinding.ItemA4SlotBinding
import ru.whstock.app.domain.model.Product
import ru.whstock.app.ui.A4BufferAddResult
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.appContainer
import ru.whstock.app.core.scanner.ScanConsumer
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
    private val a4SlotBindings = mutableListOf<ItemA4SlotBinding>()
    private var a4AutoAddJob: Job? = null
    private var a4PanelAdapter: A4PanelAdapter? = null

    // true — последний поиск был инициирован сканером штрихкода.
    // В этом случае характеристики не запрашиваем, т.к. штрихкод уже однозначен.
    private var lastSearchFromBarcode = false

    // Скринсейвер: показывается после SCREENSAVER_DELAY_MS бездействия
    private var screensaverView: View? = null
    private var idleJob: Job? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentKioskBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // Если в текущем layout есть встроенное поле поиска (планшет-ландшафт),
        // кнопка ищет напрямую из него, без диалога.
        val inlineInput = binding.manualSearchInput
        if (inlineInput != null) {
            binding.manualSearchButton.setOnClickListener {
                val value = inlineInput.text.toString().trim()
                if (value.isNotBlank()) searchFromInput(value)
            }
            inlineInput.setOnEditorActionListener { _, _, _ ->
                val value = inlineInput.text.toString().trim()
                if (value.isNotBlank()) searchFromInput(value)
                true
            }
        } else {
            // На телефоне — открываем диалог как раньше
            binding.manualSearchButton.setOnClickListener { showManualSearchDialog() }
        }
        binding.loginButton.setOnClickListener { (requireActivity() as MainActivity).showLoginDialog() }
        binding.a4ToggleButton.setOnClickListener {
            mainViewModel.setA4CollectMode(!mainViewModel.a4CollectMode.value)
        }
        binding.a4PreviewButton.setOnClickListener { showA4PreviewDialog() }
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
    }

    override fun onScan(code: String) {
        // Будим экран из скринсейвера
        dismissScreensaver()

        // QR-коды для запуска менеджерского режима прямо из киоска:
        // Распознаём форматы: LOGIN:xxx  MANAGER:xxx  WHMGR:xxx  или точное значение MANAGER_MODE
        if (isManagerQrCode(code)) {
            (requireActivity() as MainActivity).showLoginDialog()
            return
        }
        if (a4Dialog?.isShowing == true) {
            lifecycleScope.launch { collectA4Item(code, clearInputAfter = false, refocusInput = true) }
            return
        }
        // Режим сбора A4: только добавляем в буфер, НЕ открываем карточку товара
        if (mainViewModel.a4CollectMode.value) {
            lifecycleScope.launch { collectA4Item(code, clearInputAfter = false, refocusInput = false) }
            return
        }
        // Сканер штрихкода → характеристики не запрашиваем
        lastSearchFromBarcode = true
        viewModel.search(code)
    }

    /** Поиск по артикулу вручную из inline-поля (без диалога). */
    private fun searchFromInput(value: String) {
        resetIdleTimer()
        lastSearchFromBarcode = false
        // Очищаем поле после отправки
        binding.manualSearchInput?.text?.clear()
        viewModel.search(value, explicitType = "articul")
    }

    private fun showManualSearchDialog() {
        val input = EditText(requireContext()).apply {
            hint = "Артикул или штрихкод"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Поиск товара")
            .setView(input)
            .setPositiveButton("Найти") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotBlank()) {
                    lastSearchFromBarcode = false
                    viewModel.search(value, explicitType = if (value.contains("-")) null else "articul")
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun openProduct(product: Product) {
        // Штрихкод однозначно указывает на характеристику → сразу показываем без выбора.
        // Артикул с несколькими характеристиками → предлагаем выбрать.
        if (!lastSearchFromBarcode && product.characteristics.size > 1) {
            val items = product.characteristics.map { it.name.ifBlank { "Характеристика" } }.toTypedArray()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Выберите характеристику")
                .setItems(items) { _, which ->
                    val characteristic = product.characteristics[which]
                    showProduct(product.copy(
                        priceRub = characteristic.priceRub,
                        stockRows = characteristic.stockRows,
                        selectedCharacteristicUid = characteristic.uid,
                        selectedCharacteristicName = characteristic.name
                    ))
                }
                .show()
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
        mainViewModel.openProduct(product)
        (requireActivity() as MainActivity).openProductCard()
    }

    private fun setupInlinePanelIfPresent(view: View) {
        val panelList = view.findViewById<RecyclerView>(R.id.a4_panel_list) ?: return
        val adapter = A4PanelAdapter { article ->
            val index = mainViewModel.a4Buffer.value.indexOf(article)
            if (index >= 0) mainViewModel.removeA4Item(index)
        }
        a4PanelAdapter = adapter
        panelList.layoutManager = LinearLayoutManager(requireContext())
        panelList.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.a4Buffer.collectLatest { buffer ->
                adapter.submitList(buffer.toList())
            }
        }
    }

    private fun renderKioskA4Status() {
        if (_binding == null) return
        val count = mainViewModel.a4Buffer.value.size
        val collectMode = mainViewModel.a4CollectMode.value
        binding.a4Status.text = buildString {
            append("$count/${MainViewModel.A4_BUFFER_LIMIT}")
            if (collectMode) append(" ✓")
        }
        binding.a4ToggleButton.text =
            if (collectMode) "Режим сбора включён" else "Собрать лист этикеток"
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
        dialogBinding.manualArtInput.doAfterTextChanged { scheduleA4AutoAdd() }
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

        dialog.setOnDismissListener {
            a4AutoAddJob?.cancel()
            a4AutoAddJob = null
            a4SlotBindings.clear()
            a4DialogBinding = null
            a4Dialog = null
        }

        dialog.show()
        val dialogWidth = min((resources.displayMetrics.widthPixels * 0.94f).roundToInt(), 920.dp())
        dialog.window?.setLayout(dialogWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        renderA4PreviewDialog()
        focusA4Input()
    }

    private fun scheduleA4AutoAdd() {
        val dialogBinding = a4DialogBinding ?: return
        a4AutoAddJob?.cancel()
        val value = dialogBinding.manualArtInput.text?.toString()?.trim().orEmpty()
        if (value.length < 3) return
        a4AutoAddJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(220)
            if (a4Dialog?.isShowing == true) {
                addA4ItemFromManualInput()
            }
        }
    }

    private fun addA4ItemFromManualInput() {
        val dialogBinding = a4DialogBinding ?: return
        val code = dialogBinding.manualArtInput.text?.toString()?.trim().orEmpty()
        if (code.isBlank()) return
        a4AutoAddJob?.cancel()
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
        val art = runCatching { appContainer.productRepository.resolveCodeToArt(raw) }
            .getOrDefault(raw)
            .trim()
            .uppercase()
        val result = mainViewModel.tryAddA4Item(art)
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

        a4SlotBindings.clear()
        dialogBinding.slotsGrid.removeAllViews()
        repeat(MainViewModel.A4_BUFFER_LIMIT) { index ->
            val slotBinding = ItemA4SlotBinding.inflate(layoutInflater, dialogBinding.slotsGrid, false)
            val art = items.getOrNull(index)
            slotBinding.slotNumber.text = (index + 1).toString()
            slotBinding.deleteButton.isVisible = !art.isNullOrBlank()
            slotBinding.deleteButton.setOnClickListener {
                mainViewModel.removeA4Item(index)
                focusA4Input()
            }
            applyA4SlotStyle(slotBinding, art)
            dialogBinding.slotsGrid.addView(slotBinding.root, createA4SlotLayoutParams(index))
            a4SlotBindings += slotBinding
        }
    }

    private fun applyA4SlotStyle(slotBinding: ItemA4SlotBinding, art: String?) {
        if (art.isNullOrBlank()) {
            slotBinding.slotArt.text = ""
            slotBinding.root.setCardBackgroundColor(ContextCompat.getColor(requireContext(), R.color.surface_card))
            slotBinding.root.strokeColor = ContextCompat.getColor(requireContext(), R.color.divider_dark)
            slotBinding.slotArt.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
        } else {
            slotBinding.slotArt.text = art
            slotBinding.root.setCardBackgroundColor(ContextCompat.getColor(requireContext(), R.color.primary_container))
            slotBinding.root.strokeColor = ContextCompat.getColor(requireContext(), R.color.primary)
            slotBinding.slotArt.setTextColor(ContextCompat.getColor(requireContext(), R.color.primary_dark))
        }
    }

    private fun flashA4Duplicate(index: Int) {
        val slotBinding = a4SlotBindings.getOrNull(index) ?: return
        slotBinding.root.setCardBackgroundColor(ContextCompat.getColor(requireContext(), R.color.warning_surface))
        slotBinding.root.strokeColor = ContextCompat.getColor(requireContext(), R.color.warning)
        viewLifecycleOwner.lifecycleScope.launch {
            delay(450)
            if (a4DialogBinding != null) {
                applyA4SlotStyle(slotBinding, mainViewModel.a4Buffer.value.getOrNull(index))
            }
        }
    }

    private fun createA4SlotLayoutParams(index: Int): GridLayout.LayoutParams {
        val row = index / 5
        val column = index % 5
        return GridLayout.LayoutParams(
            GridLayout.spec(row, 1f),
            GridLayout.spec(column, 1f)
        ).apply {
            width = 0
            height = 88.dp()
            setMargins(4.dp(), 4.dp(), 4.dp(), 4.dp())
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
                Toast.makeText(requireContext(), "Лист A4 отправлен на печать", Toast.LENGTH_SHORT).show()
                mainViewModel.clearA4Buffer()
                if (closeAfter) {
                    a4Dialog?.dismiss()
                }
            } else {
                Toast.makeText(
                    requireContext(),
                    result.exceptionOrNull()?.message ?: "Ошибка печати",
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

    /**
     * Возвращает true, если сканированный код является QR-командой входа менеджера.
     * Поддерживаемые форматы (регистр не важен):
     *   LOGIN:anything   — классический
     *   MANAGER:anything — псевдоним
     *   WHMGR:anything   — короткий псевдоним
     *   MANAGER_MODE     — точное слово (удобно для простого QR)
     */
    private fun isManagerQrCode(code: String): Boolean {
        val upper = code.trim().uppercase()
        return upper.startsWith("LOGIN:") ||
            upper.startsWith("MANAGER:") ||
            upper.startsWith("WHMGR:") ||
            upper == "MANAGER_MODE"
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
            delay(SCREENSAVER_DELAY_MS)
            overlay.visibility = View.VISIBLE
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
        idleJob?.cancel()
        a4AutoAddJob?.cancel()
        a4Dialog?.dismiss()
        a4SlotBindings.clear()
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
