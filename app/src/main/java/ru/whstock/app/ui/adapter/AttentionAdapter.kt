package ru.whstock.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import ru.whstock.app.R
import ru.whstock.app.databinding.ItemAttentionBinding
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.ui.sync.AttentionRow

class AttentionAdapter(
    private val onOpen: (AttentionRow) -> Unit,
    private val onRetry: (AttentionRow) -> Unit
) : ListAdapter<AttentionRow, AttentionAdapter.VH>(DIFF) {

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<AttentionRow>() {
            override fun areItemsTheSame(a: AttentionRow, b: AttentionRow) = a.docId == b.docId
            override fun areContentsTheSame(a: AttentionRow, b: AttentionRow) = a == b
        }
        private val DATE_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue() = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemAttentionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(private val binding: ItemAttentionBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: AttentionRow) {
            val ctx = binding.root.context
            val typeColor = when (row.type) {
                DocumentType.RECEIVE -> R.color.secondary
                DocumentType.MOVE -> R.color.warning
                DocumentType.WRITEOFF -> R.color.danger
                DocumentType.STOCKIN -> R.color.primary
                DocumentType.PRICE -> R.color.success
            }
            binding.typeLabel.text = row.type.title
            binding.typeLabel.setTextColor(ContextCompat.getColor(ctx, typeColor))

            binding.title.text = row.documentName.ifBlank { row.type.title }

            binding.attemptsBadge.text = "Попыток: ${row.attempts}/${row.maxAttempts}"

            val lastAttempt = row.lastAttemptAt
            binding.lastAttempt.text = if (lastAttempt != null) {
                "Последняя попытка: ${DATE_FORMAT.get()!!.format(Date(lastAttempt))}"
            } else {
                "Ещё не отправлялся"
            }

            val detailLines = buildList {
                val source = sourceLabel(row.errorSource)
                val code = row.errorCode.ifBlank { if (row.isExhausted) "MAX_ATTEMPTS" else "" }
                add(recoveryTitle(row))
                add(recoveryAction(row))
                row.lastError?.takeIf { it.isNotBlank() }?.let { add("Причина: $it") }
                row.errorDetails.takeIf { it.isNotBlank() && it != row.lastError }?.let { add("Детали: $it") }
                if (source.isNotBlank() || code.isNotBlank()) {
                    add("Источник: ${listOf(source, code).filter { it.isNotBlank() }.joinToString(" • ")}")
                }
                row.correlationId.takeIf { it.isNotBlank() }?.let { add("Для поддержки: correlationId $it") }
                if (!row.retryable) add("Повтор отключён до исправления документа.")
            }
            binding.errorText.isVisible = detailLines.isNotEmpty()
            binding.errorText.text = detailLines.joinToString("\n")

            binding.openButton.setOnClickListener { onOpen(row) }
            binding.retryButton.isEnabled = row.retryable
            binding.retryButton.setOnClickListener { onRetry(row) }
        }

        private fun sourceLabel(raw: String): String = when (raw) {
            "NETWORK" -> "Сеть"
            "MIDDLEWARE" -> "Сервер"
            "ONE_C" -> "1С"
            "VALIDATION" -> "Данные"
            "DATABASE" -> "База"
            "PRINT" -> "Печать"
            "UNKNOWN" -> "Неизвестно"
            else -> raw
        }

        private fun recoveryTitle(row: AttentionRow): String = when {
            row.errorSource == "NETWORK" -> "Нет связи с сервером или 1С."
            row.errorSource == "VALIDATION" -> "В документе не хватает данных."
            row.errorSource == "ONE_C" -> "1С не приняла документ."
            row.errorSource == "MIDDLEWARE" -> "Middleware не завершил отправку."
            row.isExhausted -> "Автоповторы закончились."
            else -> "Документ не отправлен."
        }

        private fun recoveryAction(row: AttentionRow): String = when {
            !row.retryable -> "Откройте документ, исправьте поля и повторите отправку."
            row.errorSource == "NETWORK" -> "Проверьте Wi-Fi/сервер и нажмите «Повторить»."
            row.errorSource == "VALIDATION" -> "Откройте документ и заполните обязательные поля."
            row.errorSource == "ONE_C" -> "Проверьте справочники/права в 1С, затем повторите."
            row.errorSource == "MIDDLEWARE" -> "Проверьте middleware и нажмите «Повторить»."
            row.isExhausted -> "Нажмите «Повторить», чтобы снова включить отправку."
            else -> "Нажмите «Повторить» или откройте документ для проверки."
        }
    }
}
