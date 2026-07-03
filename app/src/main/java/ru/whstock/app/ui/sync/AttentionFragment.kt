package ru.whstock.app.ui.sync

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.launch
import ru.whstock.app.MainActivity
import ru.whstock.app.databinding.FragmentAttentionBinding
import ru.whstock.app.ui.adapter.AttentionAdapter
import ru.whstock.app.ui.appContainer

/**
 * Экран «Требуют внимания» — список документов, застрявших в outbox: либо исчерпан
 * лимит автосинхронизации (`MAX_SYNC_ATTEMPTS`), либо последняя попытка завершилась
 * явной ошибкой (HTTP/связь). Менеджер может:
 *   - открыть документ для просмотра содержимого;
 *   - сбросить счётчик и повторно отправить — `idempotencyKey` сохраняется,
 *     поэтому даже если предыдущая попытка успела провести документ в 1С, дубля
 *     не будет (middleware вернёт сохранённый Ref).
 */
class AttentionFragment : Fragment() {
    private var _binding: FragmentAttentionBinding? = null
    private val binding get() = _binding!!

    private val viewModel by viewModels<AttentionViewModel> { AttentionViewModel.factory(appContainer) }
    private lateinit var adapter: AttentionAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentAttentionBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = AttentionAdapter(
            onOpen = { row ->
                (requireActivity() as MainActivity).openDocumentEditor(
                    documentId = row.docId,
                    documentName = row.documentName,
                    documentType = row.type
                )
            },
            onRetry = { row -> viewModel.retry(row) }
        )
        binding.list.layoutManager = LinearLayoutManager(requireContext())
        binding.list.adapter = adapter
        binding.retryAllButton.setOnClickListener { viewModel.retryAll() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.rows.collect { rows ->
                adapter.submitList(rows)
                binding.emptyView.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
                val retryable = rows.count { it.retryable }
                binding.summaryText.text = if (rows.isEmpty()) {
                    "Очередь ошибок пуста"
                } else {
                    "Требуют внимания: ${rows.size}. Можно повторить сейчас: $retryable."
                }
                binding.retryAllButton.isEnabled = retryable > 0
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.events.collect { msg ->
                Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
