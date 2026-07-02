package ru.whstock.app.ui.product

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.databinding.SheetQueueBinding
import ru.whstock.app.domain.usecase.ChangePreviewBuilder
import ru.whstock.app.ui.MainViewModel
import ru.whstock.app.ui.appContainer

/**
 * Диалог со списком очереди правок (накопительный режим).
 * Менеджер видит, какие товары накопил, может удалить отдельные позиции,
 * либо отправить всё в 1С одной пачкой через большую кнопку.
 *
 * Сама логика отправки централизована в [MainViewModel.flushPendingQueue] — она идемпотентна
 * (документы по каждой правке создаются один раз) и используется также при выходе/logout.
 *
 * Важно: это больше не BottomSheet. Очередь открывается по центру экрана,
 * чтобы не провоцировать жесты Android из нижней системной зоны.
 */
class QueueDialogFragment : DialogFragment() {

    private var _binding: SheetQueueBinding? = null
    private val binding get() = _binding!!
    private var flushInFlight = false

    private val mainViewModel by activityViewModels<MainViewModel> { MainViewModel.factory(appContainer) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, 0)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = SheetQueueBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        val screenWidth = resources.displayMetrics.widthPixels
        val widthFactor = if (screenWidth >= 1200) 0.74f else 0.94f
        val width = (screenWidth * widthFactor).toInt()
        dialog?.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val adapter = QueueItemAdapter { item ->
            mainViewModel.removeFromQueue(item)
        }
        binding.queueList.layoutManager = LinearLayoutManager(requireContext())
        binding.queueList.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.pendingQueue.collect { queue ->
                adapter.submitList(queue)
                binding.queueTitle.text = "Очередь правок (${queue.size})"
                val totalDocs = queue.sumOf {
                    ChangePreviewBuilder.build(it.baseline, it.current).totalDocsCount
                }
                binding.queueSummary.text = when {
                    flushInFlight -> "Отправляем правки в 1С. Если сеть пропадёт, очередь останется для повтора."
                    queue.isEmpty() -> "Все локальные правки отправлены или очередь ещё не создана."
                    else -> "Готово к отправке: $totalDocs документов 1С. При ошибке данные останутся локально."
                }
                binding.queueSendAll.isEnabled = queue.isNotEmpty() && !flushInFlight
                binding.queueClear.isEnabled = queue.isNotEmpty() && !flushInFlight
                if (!flushInFlight) {
                    if (queue.isEmpty()) {
                        binding.queueSendAll.text = "Очередь пуста"
                    } else {
                        binding.queueSendAll.text = "Синхронизировать всё (${queue.size})"
                    }
                }
            }
        }

        binding.queueClear.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Очистить очередь?")
                .setMessage("Все ${mainViewModel.pendingQueue.value.size} накопленных правок будут отброшены без отправки в 1С.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Очистить") { _, _ ->
                    mainViewModel.clearQueue()
                }
                .show()
        }

        binding.queueSendAll.setOnClickListener {
            val queue = mainViewModel.pendingQueue.value
            if (queue.isEmpty()) return@setOnClickListener
            val totalDocs = queue.sumOf {
                ChangePreviewBuilder.build(it.baseline, it.current).totalDocsCount
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Отправить ${queue.size} товаров в 1С?")
                .setMessage("Будет создано документов: $totalDocs.\nЭто действие нельзя отменить.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Отправить") { _, _ -> startFlush() }
                .show()
        }
    }

    private fun startFlush() {
        flushInFlight = true
        binding.queueSendAll.isEnabled = false
        binding.queueClear.isEnabled = false
        binding.queueSendAll.text = "Отправка..."
        binding.queueSummary.text = "Отправляем в 1С. Не закрывайте приложение до завершения."
        viewLifecycleOwner.lifecycleScope.launch {
            // Идемпотентная отправка: удаление успешных и счётчик сессии — внутри flushPendingQueue.
            val (success, failed) = mainViewModel.flushPendingQueue()
            flushInFlight = false
            android.widget.Toast.makeText(
                requireContext(),
                "Отправлено: $success" + if (failed > 0) ", ошибок: $failed" else "",
                android.widget.Toast.LENGTH_LONG
            ).show()
            if (failed == 0) {
                dismiss()
            } else {
                binding.queueSendAll.isEnabled = true
                binding.queueClear.isEnabled = true
                binding.queueSendAll.text = "Повторить отправку"
                binding.queueSummary.text = "Не отправлено: $failed. Данные сохранены локально, можно повторить."
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "QueueDialogFragment"
    }
}
