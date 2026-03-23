package ru.whstock.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import ru.whstock.app.databinding.ItemDocumentBinding
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument

class DocumentAdapter(
    private val onClick: (WarehouseDocument) -> Unit
) : RecyclerView.Adapter<DocumentAdapter.DocumentViewHolder>() {
    private val items = mutableListOf<WarehouseDocument>()
    private val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

    fun submitList(newItems: List<WarehouseDocument>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DocumentViewHolder {
        val binding = ItemDocumentBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return DocumentViewHolder(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: DocumentViewHolder, position: Int) {
        holder.bind(items[position])
    }

    inner class DocumentViewHolder(private val binding: ItemDocumentBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: WarehouseDocument) {
            binding.title.text = item.name
            binding.subtitle.text = "${dateFormat.format(Date(item.createdAt))} • ${item.items.size} строк"
            binding.status.text = if (item.status == DocumentStatus.ACTIVE) "Открыт" else "Завершён"
            binding.sync.text = when (item.syncState) {
                SyncState.NONE -> "Не отправлен"
                SyncState.PENDING -> "В очереди"
                SyncState.SENT -> "Проведён"
                SyncState.ERROR -> "Ошибка"
            }
            binding.root.setOnClickListener { onClick(item) }
        }
    }
}
