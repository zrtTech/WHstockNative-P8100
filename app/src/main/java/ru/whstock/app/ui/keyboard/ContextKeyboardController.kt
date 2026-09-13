package ru.whstock.app.ui.keyboard

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import com.google.android.material.button.MaterialButton
import ru.whstock.app.R
import kotlin.math.max

/** Нижняя контекстная клавиатура терминала. Не вызывает системную IME. */
class ContextKeyboardController(
    private val activity: Activity,
    private val kioskModeProvider: () -> Boolean = { false }
) {
    private var dock: View? = null
    private var target: EditText? = null
    private var original = ""
    private var watcher: SimpleWatcher? = null
    private var shiftedView: View? = null
    private var originalTranslationY = 0f
    private var originalTint: ColorStateList? = null

    var enabled = true
        set(value) { field = value; if (!value) dismiss() }
    val isShowing get() = dock?.isShown == true

    fun handleTouch(field: EditText) {
        if (field is AutoCompleteTextView && isSelectionOnly(field)) {
            field.showSoftInputOnFocus = false
            hideSystemKeyboard(field)
            dismiss()
        } else if (enabled) {
            field.showSoftInputOnFocus = false
            field.post { showFor(field) }
        } else field.showSoftInputOnFocus = true
    }

    fun bind(root: View?) {
        if (root == null) return
        if (root is ViewGroup) for (i in 0 until root.childCount) bind(root.getChildAt(i))
        if (root is EditText) {
            root.showSoftInputOnFocus = !enabled
            if (enabled) hideSystemKeyboard(root)
            root.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) handleTouch(root)
                false
            }
        }
    }

    fun showFor(field: EditText) {
        if (!enabled || !field.isEnabled || !field.isFocusable) return
        hideSystemKeyboard(field)
        if (target === field && isShowing) return
        dismiss()
        target = field
        original = field.text?.toString().orEmpty()
        field.showSoftInputOnFocus = false
        field.requestFocus()
        field.setSelection(field.text?.length ?: 0)
        originalTint = field.backgroundTintList
        field.backgroundTintList = ColorStateList.valueOf(color(R.color.primary))

        val kind = kindOf(field)
        val panel = buildDock(field, kind)
        val root = field.rootView as? ViewGroup ?: activity.window.decorView as ViewGroup
        dock = panel
        root.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        panel.alpha = 0f
        panel.translationY = dp(32).toFloat()
        panel.animate().alpha(1f).translationY(0f).setDuration(220).start()
        panel.post { keepFieldVisible(field, panel) }
    }

    fun dismiss() {
        watcher?.let { target?.removeTextChangedListener(it) }
        watcher = null
        target?.backgroundTintList = originalTint
        originalTint = null
        target = null
        shiftedView?.animate()?.cancel()
        shiftedView?.translationY = originalTranslationY
        shiftedView = null
        dock?.animate()?.cancel()
        dock?.let { (it.parent as? ViewGroup)?.removeView(it) }
        dock = null
    }

    fun contains(rawX: Int, rawY: Int): Boolean {
        val view = dock ?: return false
        val p = IntArray(2).also(view::getLocationOnScreen)
        return view.isShown && rawX in p[0]..p[0] + view.width && rawY in p[1]..p[1] + view.height
    }

    fun dismissOnBack(): Boolean {
        if (!isShowing) return false
        dismiss()
        return true
    }

    private fun buildDock(field: EditText, kind: Kind) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        elevation = dp(16).toFloat()
        background = GradientDrawable().apply {
            setColor(color(R.color.surface_card))
            setStroke(dp(1), color(R.color.outline))
            cornerRadii = floatArrayOf(dp(20f), dp(20f), dp(20f), dp(20f), 0f, 0f, 0f, 0f)
        }
        val context = fieldContext(field, kind)
        contentDescription = context.title
        addView(header(field, kind, context))
        addView(if (kind in listOf(Kind.PIN, Kind.INTEGER, Kind.DECIMAL)) numericKeys(kind) else characterKeys(kind))
        addView(actions())
    }

    private fun header(field: EditText, kind: Kind, context: FieldContext) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(context.title, 13f, R.color.primary, bold = true).apply { letterSpacing = .08f })
        addView(label(context.label, 18f, R.color.on_surface, bold = true).apply { setPadding(0, dp(2), 0, dp(6)) })
        addView(TextView(activity).apply {
            text = displayValue(field, kind, field.text?.toString().orEmpty())
            textSize = 20f
            maxLines = 1
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            typeface = Typeface.MONOSPACE
            setTextColor(color(R.color.on_surface))
            setPadding(dp(16), 0, dp(16), 0)
            background = GradientDrawable().apply {
                setColor(color(R.color.surface_info)); cornerRadius = dp(12f); setStroke(dp(2), color(R.color.primary))
            }
            watcher = SimpleWatcher { text = displayValue(field, kind, it) }.also(field::addTextChangedListener)
        })
        addView(label(context.helper, 13f, R.color.on_surface_variant).apply { setPadding(0, dp(4), 0, dp(8)) })
    }

    private fun numericKeys(kind: Kind) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        listOf("123", "456", "789").forEach { addView(keyRow(it.map(Char::toString))) }
        addView(keyRow(listOf(if (kind == Kind.DECIMAL) "," else "Очистить", "0", "⌫")))
    }

    private fun characterKeys(kind: Kind) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        // Коды и киоск всегда используют одну предсказуемую EN-раскладку.
        listOf("1234567890", "QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM").forEach { addView(keyRow(it.map(Char::toString))) }
        addView(keyRow(listOf("-", if (kind == Kind.TEXT) "Пробел" else "SPACE", "⌫"), true))
    }

    private fun keyRow(labels: List<String>, service: Boolean = false) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(-1, dp(50))
        labels.forEach { text -> addView(key(text, service && text in listOf("Пробел", "SPACE"))) }
    }

    private fun key(label: String, wide: Boolean) = MaterialButton(activity).apply {
        text = label
        isAllCaps = false
        textSize = if (label.length > 2) 13f else 18f
        minWidth = 0; minimumWidth = 0; minHeight = dp(48); minimumHeight = dp(48)
        insetTop = 0; insetBottom = 0; setPadding(0, 0, 0, 0)
        layoutParams = LinearLayout.LayoutParams(0, dp(48), if (wide) 4f else 1f).apply { setMargins(dp(2), dp(1), dp(2), dp(1)) }
        contentDescription = when (label) { "⌫" -> "Удалить символ"; "Пробел", "SPACE" -> "Пробел"; else -> label }
        setOnClickListener { applyKey(label) }
    }

    private fun actions() = LinearLayout(activity).apply {
        gravity = Gravity.END
        setPadding(0, dp(6), 0, 0)
        addView(actionButton(if (kioskModeProvider()) "CLEAR" else "Очистить") { target?.text?.clear() })
        addView(actionButton(if (kioskModeProvider()) "CANCEL" else "Отмена") {
            target?.setText(original); target?.setSelection(target?.text?.length ?: 0); dismiss()
        })
        addView(actionButton(if (kioskModeProvider()) "DONE" else "Готово") { commit() })
    }

    private fun actionButton(label: String, action: () -> Unit) = MaterialButton(activity).apply {
        text = label; isAllCaps = false; minHeight = dp(48); minimumHeight = dp(48)
        layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
        setOnClickListener { action() }
    }

    private fun applyKey(value: String) {
        val field = target ?: return
        when (value) {
            "⌫" -> {
                val start = max(0, field.selectionStart); val end = max(start, field.selectionEnd)
                if (end > start) field.text.delete(start, end) else if (start > 0) field.text.delete(start - 1, start)
            }
            "Очистить" -> field.text.clear()
            "Пробел", "SPACE" -> insert(" ")
            "," -> insert(if (field.text.contains('.') || field.text.contains(',')) "" else ".")
            else -> insert(value)
        }
    }

    private fun insert(value: String) {
        if (value.isEmpty()) return
        val field = target ?: return
        val start = max(0, field.selectionStart); val end = max(start, field.selectionEnd)
        field.text.replace(start, end, value)
    }

    private fun commit() {
        val field = target ?: return dismiss()
        dismiss()
        field.onEditorAction(EditorInfo.IME_ACTION_DONE)
        field.clearFocus()
    }

    private fun keepFieldVisible(field: EditText, panel: View) {
        val fp = IntArray(2).also(field::getLocationOnScreen)
        val pp = IntArray(2).also(panel::getLocationOnScreen)
        val overlap = fp[1] + field.height + dp(16) - pp[1]
        if (overlap <= 0) return
        val root = field.rootView as? ViewGroup ?: return
        val candidate = (0 until root.childCount).map(root::getChildAt).firstOrNull { it !== panel } ?: return
        shiftedView = candidate
        originalTranslationY = candidate.translationY
        candidate.animate().translationY(originalTranslationY - overlap.coerceAtMost(dp(280))).setDuration(220).start()
    }

    private fun displayValue(field: EditText, kind: Kind, value: String): CharSequence = when {
        value.isBlank() -> field.hint ?: if (kioskModeProvider()) "Enter value" else "Введите значение"
        kind == Kind.PIN -> "•".repeat(value.length)
        else -> value // Артикул и штрихкод всегда видимы, не маскируются.
    }

    private fun fieldContext(field: EditText, kind: Kind): FieldContext {
        val hint = field.hint?.toString()?.trim().orEmpty()
        val d = descriptor(field)
        val kiosk = kioskModeProvider()
        return when (kind) {
            Kind.PIN -> FieldContext(if (kiosk) "EMPLOYEE LOGIN" else "ВХОД", if (kiosk) "PIN or employee code" else "PIN или код сотрудника", if (kiosk) "Numbers only" else "Введите цифры или отсканируйте QR")
            Kind.INTEGER -> FieldContext(if (kiosk) "QUANTITY" else "КОЛИЧЕСТВО", hint.ifBlank { if (kiosk) "Quantity" else "Количество" }, if (kiosk) "Whole numbers" else "Только целые числа")
            Kind.DECIMAL -> FieldContext(if (kiosk) "VALUE" else "ЗНАЧЕНИЕ", hint.ifBlank { if (kiosk) "Numeric value" else "Числовое значение" }, if (kiosk) "Use a decimal point if needed" else "Можно использовать десятичную точку")
            Kind.CODE -> {
                val article = listOf("артикул", "article", "barcode", "штрих").any(d::contains)
                FieldContext(if (kiosk && article) "SEARCH PRODUCT" else if (kiosk) "ENTER CODE" else "ВВОД КОДА", hint.ifBlank { if (article) "Article or barcode" else if (kiosk) "Code" else "Код" }, if (kiosk) "Latin letters and numbers" else "Латинские буквы, цифры и дефис")
            }
            Kind.TEXT -> FieldContext(if (kiosk) "ENTER TEXT" else "РЕДАКТОР ТЕКСТА", hint.ifBlank { if (kiosk) "Text" else "Текстовое поле" }, if (kiosk) "Latin letters and numbers" else "Латинские буквы, цифры и символы")
        }
    }

    private fun kindOf(field: EditText): Kind {
        val typeClass = field.inputType and InputType.TYPE_MASK_CLASS
        val d = descriptor(field)
        if (listOf("pin", "пин", "password").any(d::contains)) return Kind.PIN
        if (typeClass == InputType.TYPE_CLASS_NUMBER) return if (field.inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0) Kind.DECIMAL else Kind.INTEGER
        if (listOf("код", "штрих", "barcode", "артикул", "article", "ячейк", "cell", "qr").any(d::contains)) return Kind.CODE
        return Kind.TEXT
    }

    private fun descriptor(field: EditText): String {
        val id = runCatching { activity.resources.getResourceEntryName(field.id) }.getOrDefault("")
        return "$id ${field.hint}".lowercase()
    }

    private fun isSelectionOnly(field: AutoCompleteTextView): Boolean {
        if (field.inputType == InputType.TYPE_NULL) return true
        val d = descriptor(field)
        return listOf("warehouse", "_wh_", "склад", "printer", "принтер", "date_filter", "дата", "document_type", "тип документа", "writeoff_reason", "причина списания", "price_type", "вид цены").any(d::contains)
    }

    private fun label(value: String, size: Float, colorId: Int, bold: Boolean = false) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(color(colorId)); if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun hideSystemKeyboard(field: EditText) = activity.getSystemService<InputMethodManager>()?.hideSoftInputFromWindow(field.windowToken, 0)
    private fun color(id: Int) = ContextCompat.getColor(activity, id)
    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
    private fun dp(value: Float) = value * activity.resources.displayMetrics.density

    private enum class Kind { PIN, INTEGER, DECIMAL, CODE, TEXT }
    private data class FieldContext(val title: String, val label: String, val helper: String)
}

private class SimpleWatcher(private val changed: (String) -> Unit) : android.text.TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = changed(s?.toString().orEmpty())
    override fun afterTextChanged(s: android.text.Editable?) = Unit
}
