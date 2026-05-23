package ru.whstock.app.ui

import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import ru.whstock.app.R
import ru.whstock.app.core.common.BrandRules

object BrandFieldHelper {
    fun configure(
        field: AutoCompleteTextView,
        brands: List<String>,
        onSelected: (() -> Unit)? = null
    ) {
        field.setTag(R.id.brand_input, brands)
        if (field.getTag(R.id.brand_block) == true) {
            refreshAdapter(field, show = false)
            return
        }
        field.setTag(R.id.brand_block, true)
        field.threshold = 1
        field.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_CAP_WORDS or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

        refreshAdapter(field, show = false)
        field.setOnClickListener { refreshAdapter(field, show = true) }
        field.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) refreshAdapter(field, show = true) else field.dismissDropDown()
        }
        field.setOnItemClickListener { _, _, _, _ ->
            field.error = null
            onSelected?.invoke()
        }
        field.addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (field.hasFocus()) refreshAdapter(field, show = true)
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            }
        )
    }

    private fun refreshAdapter(field: AutoCompleteTextView, show: Boolean) {
        @Suppress("UNCHECKED_CAST")
        val brands = field.getTag(R.id.brand_input) as? List<String> ?: emptyList()
        val suggestions = BrandRules.suggestions(field.text?.toString().orEmpty(), brands)
        field.setAdapter(ArrayAdapter(field.context, android.R.layout.simple_list_item_1, suggestions))
        if (show && suggestions.isNotEmpty()) field.showDropDown()
    }
}
