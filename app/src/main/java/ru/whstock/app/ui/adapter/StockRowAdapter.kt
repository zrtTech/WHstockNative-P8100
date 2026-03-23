package ru.whstock.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import ru.whstock.app.R
import ru.whstock.app.databinding.ItemStockRowBinding
import ru.whstock.app.domain.model.StockRow

class StockRowAdapter(
    private val onClick: ((StockRow) -> Unit)? = null
) : RecyclerView.Adapter<StockRowAdapter.StockRowViewHolder>() {
    private val items = mutableListOf<StockRow>()
    private var selectedPosition: Int = -1

    fun submitList(newItems: List<StockRow>) {
        items.clear()
        items.addAll(newItems)
        selectedPosition = -1
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StockRowViewHolder {
        val binding = ItemStockRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return StockRowViewHolder(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: StockRowViewHolder, position: Int) {
        holder.bind(items[position], position == selectedPosition)
    }

    inner class StockRowViewHolder(private val binding: ItemStockRowBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: StockRow, isSelected: Boolean) {
            binding.warehouse.text = item.warehouse.ifBlank { "Склад" }
            binding.cell.text = item.cell.ifBlank { "без ячейки" }
            binding.meters.text = String.format("%.2f м", item.meters)

            if (isSelected) {
                binding.root.setBackgroundColor(0x1A2196F3.toInt())
                binding.warehouse.setTextColor(0xFF1565C0.toInt())
                binding.meters.setTextColor(0xFF1565C0.toInt())
            } else {
                binding.root.background = ContextCompat.getDrawable(binding.root.context, R.drawable.bg_surface_card)
                binding.warehouse.setTextColor(ContextCompat.getColor(binding.root.context, R.color.text_primary))
                binding.meters.setTextColor(ContextCompat.getColor(binding.root.context, R.color.text_primary))
            }

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val prev = selectedPosition
                selectedPosition = pos
                if (prev >= 0) notifyItemChanged(prev)
                notifyItemChanged(pos)
                onClick?.invoke(item)
            }
        }
    }
}
