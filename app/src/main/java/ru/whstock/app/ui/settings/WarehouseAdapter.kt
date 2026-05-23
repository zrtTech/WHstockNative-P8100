package ru.whstock.app.ui.settings

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import ru.whstock.app.databinding.ItemSettingsWarehouseBinding

/**
 * Список складов в настройках. Заменяет прежний программный addView.
 * Названия складов уникальны (нормализованы), поэтому строка = идентичность для DiffUtil.
 */
class WarehouseAdapter(
    private val onMoveUp: (Int) -> Unit,
    private val onMoveDown: (Int) -> Unit,
    private val onDelete: (String) -> Unit
) : ListAdapter<String, WarehouseAdapter.VH>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemSettingsWarehouseBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(getItem(position), position, itemCount)
    }

    inner class VH(private val binding: ItemSettingsWarehouseBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(name: String, position: Int, count: Int) {
            binding.warehouseName.text = name
            binding.moveUpButton.isEnabled = position > 0
            binding.moveDownButton.isEnabled = position < count - 1
            binding.moveUpButton.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onMoveUp(pos)
            }
            binding.moveDownButton.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onMoveDown(pos)
            }
            binding.removeWarehouseButton.setOnClickListener { onDelete(name) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<String>() {
            override fun areItemsTheSame(oldItem: String, newItem: String) = oldItem == newItem
            override fun areContentsTheSame(oldItem: String, newItem: String) = oldItem == newItem
        }
    }
}
