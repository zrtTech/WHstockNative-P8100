package ru.whstock.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import ru.whstock.app.R
import ru.whstock.app.databinding.ItemStockRowBinding
import ru.whstock.app.domain.model.StockRow

class StockRowAdapter(
    private val onClick: ((StockRow) -> Unit)? = null
) : ListAdapter<StockRow, StockRowAdapter.StockRowViewHolder>(DIFF) {

    private var selectedItem: StockRow? = null
    private var managerMode = false

    /** Показывает/скрывает иконку редактирования на всех строках */
    fun setManagerMode(enabled: Boolean) {
        if (managerMode == enabled) return
        managerMode = enabled
        notifyDataSetChanged()
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<StockRow>() {
            override fun areItemsTheSame(a: StockRow, b: StockRow) =
                a.warehouse == b.warehouse && a.cell == b.cell
            override fun areContentsTheSame(a: StockRow, b: StockRow) = a == b
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StockRowViewHolder {
        val binding = ItemStockRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return StockRowViewHolder(binding)
    }

    override fun onBindViewHolder(holder: StockRowViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class StockRowViewHolder(private val binding: ItemStockRowBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StockRow) {
            val isSelected = item == selectedItem
            val ctx = binding.root.context
            binding.warehouse.text = item.warehouse.ifBlank { "Склад" }
            binding.cell.text = item.cell.ifBlank { "—" }
            binding.meters.text = String.format("%.2f м", item.meters)
            binding.editIcon?.isVisible = managerMode

            // Иконка-бейдж по типу склада (магазин/склад/розница)
            val badgeRes = when {
                item.warehouse.contains("магазин", ignoreCase = true) -> R.drawable.ic_warehouse_shop
                item.warehouse.contains("розниц", ignoreCase = true) -> R.drawable.ic_warehouse_cart
                else -> R.drawable.ic_warehouse_box
            }
            binding.warehouseBadge?.setImageResource(badgeRes)

            if (isSelected) {
                binding.root.background = ContextCompat.getDrawable(ctx, R.drawable.bg_stock_row_selected)
                binding.warehouse.setTextColor(ContextCompat.getColor(ctx, R.color.accent_ink))
                binding.meters.setTextColor(ContextCompat.getColor(ctx, R.color.accent_ink))
            } else {
                binding.root.background = ContextCompat.getDrawable(ctx, R.drawable.bg_stock_row)
                binding.warehouse.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                binding.meters.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            }

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val prev = selectedItem
                selectedItem = item
                val prevPos = currentList.indexOf(prev)
                if (prevPos >= 0) notifyItemChanged(prevPos)
                notifyItemChanged(pos)
                onClick?.invoke(item)
            }
        }
    }
}
