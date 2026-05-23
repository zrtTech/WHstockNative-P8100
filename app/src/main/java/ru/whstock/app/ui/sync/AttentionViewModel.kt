package ru.whstock.app.ui.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.data.repo.MAX_SYNC_ATTEMPTS
import ru.whstock.app.domain.model.DocumentType

/**
 * ViewModel экрана «Требуют внимания».
 *
 * Источник данных: `outboxDao.observeAttention` (все строки с `attempts >= MAX` ИЛИ
 * `lastError != null`). Для имени документа подтягиваем [ru.whstock.app.data.db.DocumentEntity]
 * через `documentRepository.observeOutbox()` + `getDocument()` на каждой строке
 * (их заведомо мало — до десятка, не сотен).
 */
class AttentionViewModel(private val container: AppContainer) : ViewModel() {

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    val rows: StateFlow<List<AttentionRow>> =
        container.documentRepository.observeAttentionOutbox(MAX_SYNC_ATTEMPTS)
            .map { outboxList ->
                outboxList.map { out ->
                    val doc = container.documentRepository.getDocument(out.docId)
                    AttentionRow(
                        docId = out.docId,
                        type = DocumentType.fromName(out.docType),
                        documentName = doc?.name.orEmpty(),
                        attempts = out.attempts,
                        lastError = out.lastError,
                        errorSource = out.lastErrorSource,
                        errorCode = out.lastErrorCode,
                        errorDetails = out.lastErrorDetails,
                        retryable = out.lastErrorRetryable,
                        idempotencyKey = out.idempotencyKey,
                        correlationId = out.lastCorrelationId,
                        lastAttemptAt = out.lastAttemptAt,
                        maxAttempts = MAX_SYNC_ATTEMPTS
                    )
                }
            }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun retry(row: AttentionRow) {
        if (!row.retryable) {
            _events.tryEmit("Исправьте данные документа перед повтором")
            return
        }
        viewModelScope.launch {
            container.documentRepository.resetSyncAttempts(row.docId)
            // Триггерим in-process flush немедленно, чтобы если сеть есть —
            // документ ушёл прямо сейчас (в дополнение к OneTimeWork).
            val result = container.syncRepository.flushOutbox()
            result.onSuccess { (sent, errors) ->
                if (sent > 0) _events.tryEmit("Документ отправлен в 1С")
                else if (errors > 0) _events.tryEmit("Снова ошибка — проверьте сеть и 1С")
                else _events.tryEmit("Поставлено в очередь на отправку")
            }.onFailure {
                _events.tryEmit("Ошибка: ${it.message ?: "неизвестная"}")
            }
        }
    }

    fun retryAll() {
        viewModelScope.launch {
            rows.value.filter { it.retryable }.forEach {
                container.documentRepository.resetSyncAttempts(it.docId)
            }
            val result = container.syncRepository.flushOutbox()
            result.onSuccess { (sent, errors) ->
                _events.tryEmit("Отправлено: $sent, ошибок: $errors")
            }.onFailure {
                _events.tryEmit("Ошибка: ${it.message ?: "неизвестная"}")
            }
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    AttentionViewModel(container) as T
            }
    }
}
