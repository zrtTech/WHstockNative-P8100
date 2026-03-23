package ru.whstock.app.ui.adapter

import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import android.view.LayoutInflater
import android.view.ViewGroup
import ru.whstock.app.R
import ru.whstock.app.databinding.ItemDocumentLineBinding
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentType
import kotlin.math.roundToInt

class DocumentItemAdapter(
    private val type: DocumentType,
    private val onEdit: (DocumentItem) -> Unit,
    private val onDelete: (DocumentItem) -> Unit,
    private val onPrint: (DocumentItem) -> Unit
) : RecyclerView.Adapter<DocumentItemAdapter.DocumentItemViewHolder>() {
    private val items = mutableListOf<DocumentItem>()
    private var editable = true
    private var editingItemId: String? = null

    fun submitList(
        newItems: List<DocumentItem>,
        editable: Boolean = this.editable,
        editingItemId: String? = this.editingItemId
    ) {
        items.clear()
        items.addAll(newItems)
        this.editable = editable
        this.editingItemId = editingItemId
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DocumentItemViewHolder {
        val binding = ItemDocumentLineBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return DocumentItemViewHolder(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: DocumentItemViewHolder, position: Int) {
        holder.bind(items[position], position)
    }

    inner class DocumentItemViewHolder(private val binding: ItemDocumentLineBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: DocumentItem, position: Int) {
            val context = binding.root.context
            val isEditing = item.id == editingItemId
            binding.title.text = "#${position + 1} ${item.art}"
            binding.subtitle.text = subtitleFor(item)

            val detailText = detailFor(item)
            binding.detail.isVisible = detailText.isNotBlank()
            binding.detail.text = detailText

            binding.editButton.isVisible = editable
            binding.deleteButton.isVisible = editable
            binding.printButton.setOnClickListener { onPrint(item) }
            binding.editButton.setOnClickListener { onEdit(item) }
            binding.deleteButton.setOnClickListener { onDelete(item) }
            binding.lineCard.setOnClickListener {
                if (editable) onEdit(item)
            }

            val background = if (isEditing) R.color.primary_container else R.color.surface_card
            val stroke = if (isEditing) R.color.primary else R.color.divider
            binding.lineCard.setCardBackgroundColor(ContextCompat.getColor(context, background))
            binding.lineCard.strokeColor = ContextCompat.getColor(context, stroke)
            binding.lineCard.strokeWidth = if (isEditing) dpToPx(2, context) else dpToPx(1, context)
        }

        private fun subtitleFor(item: DocumentItem): String = when (type) {
            DocumentType.RECEIVE -> {
                val totalMeters = item.cuts.sumOf { it.meters }
                val photoSuffix = if (item.images.isNotEmpty()) " • фото: ${item.images.size}" else ""
                "${item.cuts.size} отр. • ${formatMeters(totalMeters)} м$photoSuffix"
            }
            DocumentType.MOVE -> "${item.fromWarehouse} → ${item.toWarehouse} • ${item.meters} м"
            DocumentType.WRITEOFF -> "${item.warehouse} • ${item.cell.ifBlank { "без ячейки" }} • ${item.meters} м"
            DocumentType.STOCKIN -> "${item.warehouse} • ${item.cell.ifBlank { "без ячейки" }} • +${item.meters} м"
            DocumentType.PRICE -> "${item.oldPrice.ifBlank { "?" }} → ${item.newPrice}"
        }

        private fun detailFor(item: DocumentItem): String = when (type) {
            DocumentType.RECEIVE -> item.cuts.joinToString("  ") {
                "${it.warehouse.ifBlank { "-" }} ${it.cell.ifBlank { "-" }} ${formatMeters(it.meters)} м"
            }
            DocumentType.MOVE -> buildString {
                if (item.fromCell.isNotBlank() || item.toCell.isNotBlank()) {
                    append("Ячейки: ${item.fromCell.ifBlank { "-" }} → ${item.toCell.ifBlank { "-" }}")
                }
            }
            DocumentType.WRITEOFF, DocumentType.STOCKIN -> ""
            DocumentType.PRICE -> item.charName.orEmpty()
        }

        private fun formatMeters(value: Double): String {
            val rounded = (value * 100.0).roundToInt() / 100.0
            return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
        }

        private fun dpToPx(value: Int, context: android.content.Context): Int {
            return (value * context.resources.displayMetrics.density).roundToInt()
        }
    }
}
