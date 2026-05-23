package ru.whstock.app.ui.product

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import ru.whstock.app.databinding.ItemQueueBinding
import ru.whstock.app.domain.usecase.ChangePreviewBuilder
import ru.whstock.app.domain.model.PendingProductEdit

/**
 * Адаптер списка очереди в накопительном режиме менеджера.
 * Каждая строка — артикул, краткое описание изменений, кнопка удаления.
 */
class QueueItemAdapter(
    private val onRemove: (PendingProductEdit) -> Unit
) : ListAdapter<PendingProductEdit, QueueItemAdapter.VH>(DIFF) {

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<PendingProductEdit>() {
            override fun areItemsTheSame(a: PendingProductEdit, b: PendingProductEdit) =
                a.articul.equals(b.articul, ignoreCase = true)
            override fun areContentsTheSame(a: PendingProductEdit, b: PendingProductEdit) = a == b
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemQueueBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(getItem(position))
    }

    inner class VH(private val binding: ItemQueueBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: PendingProductEdit) {
            val name = item.current.namePrint.ifBlank {
                item.current.name.ifBlank { item.current.articul }
            }
            binding.queueItemTitle.text = "${item.current.articul} • $name"
            binding.queueItemSummary.text = buildSummary(item)
            binding.queueItemRemove.setOnClickListener { onRemove(item) }
        }

        private fun buildSummary(item: PendingProductEdit): String {
            val preview = ChangePreviewBuilder.build(item.baseline, item.current)
            val parts = mutableListOf<String>()
            preview.priceLine?.let { parts += it }
            if (preview.stockLines.isNotEmpty()) {
                parts += "${preview.stockLines.size} изменений остатков"
            }
            if (preview.metadataLines.isNotEmpty()) {
                parts += "поля: ${preview.metadataLines.joinToString(", ")}"
            }
            if (preview.photoChanged) parts += "фото"
            return if (parts.isEmpty()) "без изменений" else parts.joinToString(" · ")
        }
    }
}
