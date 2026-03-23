package ru.whstock.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import ru.whstock.app.databinding.ItemA4PanelSlotBinding

class A4PanelAdapter(
    private val onRemove: (article: String) -> Unit
) : ListAdapter<String, A4PanelAdapter.ViewHolder>(DIFF) {

    inner class ViewHolder(private val b: ItemA4PanelSlotBinding) :
        RecyclerView.ViewHolder(b.root) {

        fun bind(article: String, position: Int) {
            b.slotNumber.text = (position + 1).toString()
            b.slotArticle.text = article
            b.slotClear.setOnClickListener { onRemove(article) }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val b = ItemA4PanelSlotBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(b)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position), position)
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<String>() {
            override fun areItemsTheSame(oldItem: String, newItem: String) = oldItem == newItem
            override fun areContentsTheSame(oldItem: String, newItem: String) = oldItem == newItem
        }
    }
}
