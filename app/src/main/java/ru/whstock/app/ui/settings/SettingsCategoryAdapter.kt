package ru.whstock.app.ui.settings

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import ru.whstock.app.databinding.ItemSettingsCategoryBinding

/**
 * Адаптер мастер-панели: список категорий настроек с подсветкой выбранной.
 * Список фиксированный (enum), поэтому без DiffUtil — простой RecyclerView.Adapter.
 */
class SettingsCategoryAdapter(
    private val onClick: (SettingsCategory) -> Unit
) : RecyclerView.Adapter<SettingsCategoryAdapter.VH>() {

    private val items = SettingsCategory.entries
    private var selected: SettingsCategory = SettingsCategory.CONNECTION

    fun setSelected(category: SettingsCategory) {
        if (selected == category) return
        val old = items.indexOf(selected)
        val new = items.indexOf(category)
        selected = category
        if (old >= 0) notifyItemChanged(old)
        if (new >= 0) notifyItemChanged(new)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemSettingsCategoryBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position], items[position] == selected)
    }

    inner class VH(private val binding: ItemSettingsCategoryBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(category: SettingsCategory, isSelected: Boolean) {
            binding.categoryIcon.setImageResource(category.icon)
            binding.categoryTitle.text = category.title
            binding.categorySubtitle.text = category.subtitle
            binding.categoryRoot.isActivated = isSelected
            binding.categoryRoot.setOnClickListener { onClick(category) }
        }
    }
}
