package ru.whstock.app.ui.adapter

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.roundToInt
import ru.whstock.app.R
import ru.whstock.app.databinding.ItemDocumentLineBinding
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentType

class DocumentItemAdapter(
    private val type: DocumentType,
    private val onEdit: (DocumentItem) -> Unit,
    private val onDelete: (DocumentItem) -> Unit,
    private val onPrint: (DocumentItem) -> Unit
) : ListAdapter<DocumentItem, DocumentItemAdapter.DocumentItemViewHolder>(DIFF) {

    var editable: Boolean = true
        private set
    var editingItemId: String? = null
        private set

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<DocumentItem>() {
            override fun areItemsTheSame(a: DocumentItem, b: DocumentItem) = a.id == b.id
            override fun areContentsTheSame(a: DocumentItem, b: DocumentItem) = a == b
        }

        /** Lightweight payload to trigger partial rebind for edit-state changes only. */
        private object EditStatePayload
    }

    fun submitList(
        newItems: List<DocumentItem>,
        editable: Boolean = this.editable,
        editingItemId: String? = this.editingItemId
    ) {
        val stateChanged = this.editable != editable || this.editingItemId != editingItemId
        this.editable = editable
        this.editingItemId = editingItemId
        if (stateChanged && newItems == currentList) {
            // Only edit-state changed, list unchanged — use payload to avoid full rebind
            notifyItemRangeChanged(0, itemCount, EditStatePayload)
        } else {
            super.submitList(newItems)
            if (stateChanged) notifyItemRangeChanged(0, itemCount, EditStatePayload)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DocumentItemViewHolder {
        val binding = ItemDocumentLineBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return DocumentItemViewHolder(binding)
    }

    override fun onBindViewHolder(holder: DocumentItemViewHolder, position: Int) {
        holder.bind(getItem(position), position)
    }

    /** Partial bind — called when only EditStatePayload is in payloads list. */
    override fun onBindViewHolder(holder: DocumentItemViewHolder, position: Int, payloads: List<Any>) {
        if (payloads.any { it === EditStatePayload }) {
            val item = getItem(position)
            holder.updateEditState(editable, item.id == editingItemId)
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    inner class DocumentItemViewHolder(private val binding: ItemDocumentLineBinding) :
        RecyclerView.ViewHolder(binding.root) {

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

        /** Partial rebind — only update edit-state visuals, skip text/data rebind. */
        fun updateEditState(isEditable: Boolean, isEditing: Boolean) {
            val context = binding.root.context
            binding.editButton.isVisible = isEditable
            binding.deleteButton.isVisible = isEditable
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
            DocumentType.MOVE -> "${item.fromWarehouse} → ${item.toWarehouse} • ${formatMeters(item.meters)} м"
            DocumentType.WRITEOFF -> "${item.warehouse} • ${item.cell.ifBlank { "без ячейки" }} • ${formatMeters(item.meters)} м"
            DocumentType.STOCKIN -> "${item.warehouse} • ${item.cell.ifBlank { "без ячейки" }} • +${formatMeters(item.meters)} м"
            DocumentType.PRICE -> {
                val ue = item.priceUeSnapshot.trim()
                val rub = "${item.oldPrice.ifBlank { "?" }}₽ → ${item.newPrice}₽"
                if (ue.isNotBlank()) "$rub (У.Е. $ue)" else rub
            }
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

        private fun dpToPx(value: Int, context: Context): Int =
            (value * context.resources.displayMetrics.density).roundToInt()
    }
}
