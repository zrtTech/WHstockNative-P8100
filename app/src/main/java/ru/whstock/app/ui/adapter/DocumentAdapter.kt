package ru.whstock.app.ui.adapter

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import ru.whstock.app.R
import ru.whstock.app.databinding.ItemDocumentBinding
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument

/** Правильное склонение: 1 строка, 2 строки, 5 строк */
private fun pluralItems(n: Int): String {
    val mod100 = n % 100
    val mod10 = n % 10
    return when {
        mod100 in 11..19 -> "$n строк"
        mod10 == 1       -> "$n строка"
        mod10 in 2..4    -> "$n строки"
        else             -> "$n строк"
    }
}

class DocumentAdapter(
    private val onClick: (WarehouseDocument) -> Unit,
    private val onDelete: (WarehouseDocument) -> Unit
) : ListAdapter<WarehouseDocument, DocumentAdapter.DocumentViewHolder>(DIFF) {

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<WarehouseDocument>() {
            override fun areItemsTheSame(a: WarehouseDocument, b: WarehouseDocument) = a.id == b.id
            override fun areContentsTheSame(a: WarehouseDocument, b: WarehouseDocument) =
                a.name == b.name &&
                a.status == b.status &&
                a.syncState == b.syncState &&
                a.items.size == b.items.size &&
                a.items == b.items &&
                a.createdAt == b.createdAt
        }

        // ThreadLocal — thread-safe, no object creation per bind (API 23 compatible)
        private val DATE_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat {
                return SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
            }
        }

        private fun TextView.applyBadge(backgroundColorRes: Int, textColorRes: Int) {
            val density = resources.displayMetrics.density
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(ContextCompat.getColor(context, backgroundColorRes))
            }
            setTextColor(ContextCompat.getColor(context, textColorRes))
            setPadding((9f * density).toInt(), (4f * density).toInt(), (9f * density).toInt(), (4f * density).toInt())
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DocumentViewHolder {
        val binding = ItemDocumentBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return DocumentViewHolder(binding)
    }

    override fun onBindViewHolder(holder: DocumentViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class DocumentViewHolder(private val binding: ItemDocumentBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: WarehouseDocument) {
            val context = binding.root.context

            // ── Document type label (color-coded by type) ──────────────
            val typeName = item.type.title
            val (typeColor, typeContainer) = when (item.type) {
                DocumentType.RECEIVE -> R.color.secondary to R.color.secondary_container
                DocumentType.MOVE -> R.color.warning to R.color.warning_surface
                DocumentType.WRITEOFF -> R.color.danger to R.color.danger_container
                DocumentType.STOCKIN -> R.color.primary to R.color.primary_container
                DocumentType.PRICE -> R.color.success to R.color.success_container
            }
            binding.typeLabel.text = typeName
            binding.typeLabel.applyBadge(typeContainer, typeColor)

            // ── Document name ──────────────────────────────────────────
            binding.title.text = item.name.ifBlank { typeName }
            binding.itemSummary.text = documentSummary(item)
            binding.itemSummary.isVisible = item.items.isNotEmpty()

            // ── Date (subtitle) ─────────────────────────────────────────
            val dateStr = DATE_FORMAT.get()!!.format(Date(item.createdAt))
            binding.subtitle.text = dateStr

            val metaParts = mutableListOf<String>()
            if (item.docWarehouse.isNotBlank()) metaParts += item.docWarehouse
            if (item.responsible.isNotBlank()) metaParts += item.responsible
            if (!item.oneCRef.isNullOrBlank()) metaParts += "1С"
            binding.meta.text = metaParts.joinToString(" • ")
            binding.meta.isVisible = metaParts.isNotEmpty() && context.resources.getBoolean(R.bool.document_item_show_meta)

            // ── Items count badge ──────────────────────────────────────
            binding.itemsCount.text = pluralItems(item.items.size)
            binding.itemsCount.applyBadge(R.color.cream_line_soft, R.color.text_secondary)

            // ── Document status — color-coded ──────────────────────────
            val isActive = item.status == DocumentStatus.ACTIVE
            binding.status.text = context.getString(
                if (isActive) R.string.doc_status_active else R.string.doc_status_closed
            )
            binding.status.applyBadge(
                if (isActive) R.color.success_container else R.color.cream_line_soft,
                if (isActive) R.color.success else R.color.text_secondary
            )

            // ── Sync state — color-coded ───────────────────────────────
            val (syncResId, syncColor, syncContainer) = when (item.syncState) {
                SyncState.NONE -> Triple(R.string.sync_none, R.color.text_secondary, R.color.cream_line_soft)
                SyncState.PENDING -> Triple(R.string.sync_pending, R.color.warning, R.color.warning_surface)
                SyncState.QUEUED_ON_SERVER -> Triple(R.string.sync_queued_on_server, R.color.warning, R.color.warning_surface)
                SyncState.SENT -> Triple(R.string.sync_sent, R.color.success, R.color.success_container)
                SyncState.ERROR -> Triple(R.string.sync_error, R.color.danger, R.color.danger_container)
            }
            binding.sync.text = context.getString(syncResId)
            binding.sync.applyBadge(syncContainer, syncColor)

            binding.root.setOnClickListener { onClick(item) }
            binding.deleteButton.setOnClickListener { onDelete(item) }
        }

        private fun documentSummary(document: WarehouseDocument): String {
            val parts = document.items.take(2).map { item ->
                when (document.type) {
                    DocumentType.RECEIVE -> {
                        val cuts = item.cuts.takeIf { it.isNotEmpty() }
                        if (cuts != null) {
                            val meters = cuts.sumOf { it.meters }
                            val wh = cuts.firstOrNull()?.warehouse.orEmpty()
                            "${item.art} • $wh • +${formatMeters(meters)} м"
                        } else {
                            "${item.art} • ${item.warehouse.ifBlank { item.toWarehouse }} • +${formatMeters(item.meters)} м"
                        }
                    }
                    DocumentType.MOVE ->
                        "${item.art} • ${item.fromWarehouse} ${item.fromCell} → ${item.toWarehouse} ${item.toCell} • ${formatMeters(item.meters)} м"
                    DocumentType.WRITEOFF ->
                        "${item.art} • ${item.warehouse} ${item.cell} • -${formatMeters(item.meters)} м"
                    DocumentType.STOCKIN ->
                        "${item.art} • ${item.warehouse} ${item.cell} • +${formatMeters(item.meters)} м"
                    DocumentType.PRICE -> {
                        val old = item.priceOldUeSnapshot.ifBlank { item.oldPrice.ifBlank { "?" } }
                        val new = item.priceUeSnapshot.ifBlank { item.newPrice.ifBlank { "?" } }
                        "${item.art} • $old → $new ${item.priceDocCurrency.ifBlank { "" }}".trim()
                    }
                }.replace(Regex("\\s+"), " ").trim()
            }.toMutableList()
            val rest = document.items.size - parts.size
            if (rest > 0) parts += "+ $rest строк"
            return parts.joinToString("  ·  ")
        }

        private fun formatMeters(value: Double): String =
            String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
    }
}
