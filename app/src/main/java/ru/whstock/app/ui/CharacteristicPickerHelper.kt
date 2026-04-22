package ru.whstock.app.ui

import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import ru.whstock.app.R
import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.ProductCharacteristic

/**
 * Показывает красивый BottomSheet для выбора характеристики товара.
 * Используется в KioskFragment, ProductCardFragment и DocumentEditorFragment.
 *
 * @param product товар с несколькими характеристиками
 * @param onSelected вызывается когда пользователь нажал «Выбрать»
 */
fun Fragment.showCharacteristicPicker(
    product: Product,
    onSelected: (Product) -> Unit
) {
    // Центральный диалог вместо BottomSheet — не нужно тянуть снизу
    val dialogView = layoutInflater.inflate(R.layout.dialog_characteristic_picker, null)

    dialogView.findViewById<android.widget.TextView>(R.id.picker_article).text =
        "Артикул: ${product.articul}"

    // Скрываем drag-ручку — она нужна только для BottomSheet
    dialogView.findViewById<android.view.View>(
        dialogView.resources.getIdentifier("drag_handle", "id", requireContext().packageName)
    )?.visibility = android.view.View.GONE

    var selectedIndex = 0

    val adapter = CharacteristicAdapter(
        characteristics = product.characteristics,
        selectedIndex = selectedIndex,
        onSelect = { index -> selectedIndex = index }
    )

    val rv = dialogView.findViewById<RecyclerView>(R.id.characteristics_list)
    rv.layoutManager = LinearLayoutManager(requireContext())
    rv.adapter = adapter

    val dialog = MaterialAlertDialogBuilder(requireContext())
        .setView(dialogView)
        .create()

    dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.picker_cancel)
        .setOnClickListener { dialog.dismiss() }

    dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.picker_confirm)
        .setOnClickListener {
            val selected = product.characteristics[selectedIndex]
            onSelected(
                product.copy(
                    selectedCharacteristicUid = selected.uid,
                    selectedCharacteristicName = selected.name,
                    priceRub = selected.priceRub,
                    stockRows = selected.stockRows
                )
            )
            dialog.dismiss()
        }

    dialog.show()
}

private class CharacteristicAdapter(
    private val characteristics: List<ProductCharacteristic>,
    private var selectedIndex: Int,
    private val onSelect: (Int) -> Unit
) : RecyclerView.Adapter<CharacteristicAdapter.ViewHolder>() {

    inner class ViewHolder(view: android.view.View) : RecyclerView.ViewHolder(view) {
        val card = view.findViewById<com.google.android.material.card.MaterialCardView>(R.id.char_card)
        val name = view.findViewById<android.widget.TextView>(R.id.char_name)
        val price = view.findViewById<android.widget.TextView>(R.id.char_price)
        val stock = view.findViewById<android.widget.TextView>(R.id.char_stock)
        val radio = view.findViewById<android.widget.RadioButton>(R.id.char_radio)
    }

    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): ViewHolder {
        val view = android.view.LayoutInflater.from(parent.context)
            .inflate(R.layout.item_characteristic, parent, false)
        return ViewHolder(view)
    }

    override fun getItemCount() = characteristics.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val ctx = holder.itemView.context
        val char = characteristics[position]
        val isSelected = position == selectedIndex

        holder.name.text = char.name.ifBlank { "Характеристика ${position + 1}" }
        holder.price.text = "${char.priceRub.toInt()} ₽"

        val totalMeters = char.stockRows.sumOf { it.meters }
        holder.stock.text = if (totalMeters > 0)
            "В наличии: ${"%.1f".format(totalMeters)} м"
        else
            "Нет в наличии"

        holder.radio.isChecked = isSelected

        holder.card.strokeColor = ContextCompat.getColor(ctx,
            if (isSelected) R.color.primary else R.color.divider)
        holder.card.strokeWidth = if (isSelected) 2 else 1
        holder.card.setCardBackgroundColor(ContextCompat.getColor(ctx,
            if (isSelected) R.color.primary_container else R.color.surface_card))

        holder.card.setOnClickListener {
            val prev = selectedIndex
            selectedIndex = position
            onSelect(position)
            notifyItemChanged(prev)
            notifyItemChanged(position)
        }
    }
}
