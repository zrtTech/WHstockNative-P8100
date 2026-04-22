package ru.whstock.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import ru.whstock.app.R
import ru.whstock.app.databinding.ItemA4SlotBinding
import java.util.Locale

/** One slot in the A4 preview grid — always A4_BUFFER_LIMIT items, null art = empty slot */
data class A4Slot(
    val index: Int,
    val art: String?,
    val priceRub: Double? = null,
    val totalMeters: Double? = null
)

/**
 * Adapter for the A4 preview dialog slots grid.
 * Always renders exactly SLOT_COUNT items (including empty slots).
 * Replaces the old GridLayout + inflate-in-loop approach.
 */
class A4DialogAdapter(
    private val onDelete: (index: Int) -> Unit
) : ListAdapter<A4Slot, A4DialogAdapter.SlotViewHolder>(DIFF) {

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<A4Slot>() {
            override fun areItemsTheSame(a: A4Slot, b: A4Slot) = a.index == b.index
            override fun areContentsTheSame(a: A4Slot, b: A4Slot) = a == b
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SlotViewHolder {
        val binding = ItemA4SlotBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return SlotViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SlotViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class SlotViewHolder(private val binding: ItemA4SlotBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(slot: A4Slot) {
            val context = binding.root.context
            binding.slotNumber.text = (slot.index + 1).toString()
            binding.slotArt.text = slot.art.orEmpty()
            binding.slotPrice.text = slot.priceRub?.let { "Цена: ${formatRub(it)}" }.orEmpty()
            binding.slotMeters.text = slot.totalMeters?.let { "Остаток: ${formatMeters(it)} м" }.orEmpty()
            binding.deleteButton.isVisible = !slot.art.isNullOrBlank()
            binding.deleteButton.setOnClickListener { onDelete(slot.index) }

            if (slot.art.isNullOrBlank()) {
                binding.root.setCardBackgroundColor(
                    ContextCompat.getColor(context, R.color.surface_card)
                )
                binding.root.strokeColor = ContextCompat.getColor(context, R.color.divider_dark)
                binding.slotArt.setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                binding.slotPrice.setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                binding.slotMeters.setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            } else {
                binding.root.setCardBackgroundColor(
                    ContextCompat.getColor(context, R.color.primary_container)
                )
                binding.root.strokeColor = ContextCompat.getColor(context, R.color.primary)
                binding.slotArt.setTextColor(ContextCompat.getColor(context, R.color.primary))
                binding.slotPrice.setTextColor(ContextCompat.getColor(context, R.color.primary))
                binding.slotMeters.setTextColor(ContextCompat.getColor(context, R.color.primary))
            }
        }

        fun flashDuplicate() {
            val context = binding.root.context
            binding.root.setCardBackgroundColor(
                ContextCompat.getColor(context, R.color.warning_surface)
            )
            binding.root.strokeColor = ContextCompat.getColor(context, R.color.warning)
        }

        fun resetStyle(slot: A4Slot) = bind(slot)

        private fun formatMeters(value: Double): String =
            String.format(Locale.US, "%.2f", value)

        private fun formatRub(value: Double): String =
            String.format(Locale.US, "%.2f ₽", value)
    }
}
