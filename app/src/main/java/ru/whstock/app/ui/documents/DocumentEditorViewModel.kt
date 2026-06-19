package ru.whstock.app.ui.documents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.domain.model.DocumentAuditRecord
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.SyncState

enum class DocumentEditorBusyAction {
    SAVE_ITEM,
    DELETE_ITEM,
    TOGGLE_DOCUMENT_STATE,
    DELETE_DOCUMENT,
    QUEUE_SYNC,
    CANCEL_1C
}

@OptIn(ExperimentalCoroutinesApi::class)
class DocumentEditorViewModel(private val container: AppContainer) : ViewModel() {
    private val _docId = MutableStateFlow<String?>(null)
    val docId: StateFlow<String?> = _docId.asStateFlow()

    val document = _docId.filterNotNull()
        .flatMapLatest { container.documentRepository.observeDocument(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** true while a sync/cancel HTTP request is in flight — disables the button. */
    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    /** One-shot events: "success message" or "error message" for the UI to show as Snackbar. */
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val events = _events.asSharedFlow()
    private val _busyAction = MutableStateFlow<DocumentEditorBusyAction?>(null)
    val busyAction: StateFlow<DocumentEditorBusyAction?> = _busyAction.asStateFlow()
    val audit = _docId.filterNotNull()
        .flatMapLatest { container.documentAuditRepository.observeByDocument(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<DocumentAuditRecord>())

    private suspend fun runBusy(
        action: DocumentEditorBusyAction,
        block: suspend () -> Unit
    ) {
        if (_busyAction.value != null) return
        _busyAction.value = action
        try {
            block()
        } finally {
            _busyAction.value = null
        }
    }

    fun setDocumentId(id: String) {
        _docId.value = id
    }

    fun saveItem(item: DocumentItem) {
        val id = _docId.value ?: return
        viewModelScope.launch { container.documentRepository.saveItem(id, item) }
    }

    fun saveItem(item: DocumentItem, docWarehouse: String?) {
        val id = _docId.value ?: return
        viewModelScope.launch {
            runBusy(DocumentEditorBusyAction.SAVE_ITEM) {
                val employee = container.settingsRepository.activeEmployeeSession()
                if (!docWarehouse.isNullOrBlank()) {
                    container.documentRepository.setDocWarehouse(id, docWarehouse)
                }
                container.documentRepository.saveItem(
                    documentId = id,
                    item = item,
                    actorId = employee?.employeeId.orEmpty(),
                    actorName = employee?.employeeName.orEmpty()
                )
            }
        }
    }

    fun deleteItem(itemId: String) {
        viewModelScope.launch {
            runBusy(DocumentEditorBusyAction.DELETE_ITEM) {
                val employee = container.settingsRepository.activeEmployeeSession()
                container.documentRepository.deleteItem(
                    itemId = itemId,
                    actorId = employee?.employeeId.orEmpty(),
                    actorName = employee?.employeeName.orEmpty()
                )
            }
        }
    }

    fun closeOrReopen() {
        val document = document.value ?: return
        val evt = if (document.status.name == "ACTIVE") "doc_close_click" else "doc_reopen_click"
        container.logAppFlow(
            "$evt docId=${document.id} type=${document.type.name} statusBefore=${document.status.name} sync=${document.syncState.name}"
        )
        viewModelScope.launch {
            runBusy(DocumentEditorBusyAction.TOGGLE_DOCUMENT_STATE) {
                val employee = container.settingsRepository.activeEmployeeSession()
                if (document.status.name == "ACTIVE") {
                    container.documentRepository.closeDocument(
                        docId = document.id,
                        actorId = employee?.employeeId.orEmpty(),
                        actorName = employee?.employeeName.orEmpty()
                    )
                } else {
                    container.documentRepository.reopenDocument(
                        docId = document.id,
                        actorId = employee?.employeeId.orEmpty(),
                        actorName = employee?.employeeName.orEmpty()
                    )
                }
            }
        }
    }

    fun deleteDocument(onDeleted: () -> Unit) {
        val document = document.value ?: return
        viewModelScope.launch {
            runBusy(DocumentEditorBusyAction.DELETE_DOCUMENT) {
                val employee = container.settingsRepository.activeEmployeeSession()
                container.documentRepository.deleteDocument(
                    docId = document.id,
                    actorId = employee?.employeeId.orEmpty(),
                    actorName = employee?.employeeName.orEmpty()
                )
                onDeleted()
            }
        }
    }

    fun queueSync() {
        val document = document.value ?: return
        container.logAppFlow(
            "sync_to_1c_click docId=${document.id} type=${document.type.name} status=${document.status.name}"
        )
        if (document.status == DocumentStatus.ACTIVE) {
            _events.tryEmit("Сначала завершите документ")
            return
        }
        if (document.syncState == SyncState.PENDING || document.syncState == SyncState.QUEUED_ON_SERVER) {
            _events.tryEmit("Документ уже ожидает отправки")
            return
        }
        if (document.items.isEmpty()) {
            _events.tryEmit("Документ не содержит строк")
            return
        }
        viewModelScope.launch {
            runBusy(DocumentEditorBusyAction.QUEUE_SYNC) {
                _isSyncing.value = true
                try {
                    container.documentRepository.queueSync(document.id, document.type)
                    val (sent, errors) = container.syncRepository.flushOutbox().getOrDefault(0 to 0)
                    when {
                        errors > 0 -> _events.tryEmit("Ошибка отправки в 1С")
                        sent > 0 -> _events.tryEmit("Документ отправлен в 1С")
                        else -> _events.tryEmit("Документ поставлен в очередь отправки")
                    }
                } catch (e: Exception) {
                    _events.tryEmit("Ошибка: ${e.message ?: "неизвестно"}")
                } finally {
                    _isSyncing.value = false
                }
            }
        }
    }

    /**
     * Отменяет проведение документа в 1С УНФ.
     * Доступно только если документ имеет oneCRef (т.е. был успешно проведён).
     * После успеха: документ становится ACTIVE, syncStatus = NONE, oneCRef = null.
     */
    fun cancelInOneC() {
        val docId = _docId.value ?: return
        val ref = document.value?.oneCRef
        if (ref.isNullOrBlank()) {
            _events.tryEmit("Документ не проведён в 1С")
            return
        }
        viewModelScope.launch {
            runBusy(DocumentEditorBusyAction.CANCEL_1C) {
                _isSyncing.value = true
                try {
                    container.documentRepository.cancelInOneC(docId)
                        .onSuccess { _events.tryEmit("Проведение отменено в 1С") }
                        .onFailure { _events.tryEmit("Ошибка: ${it.message}") }
                } finally {
                    _isSyncing.value = false
                }
            }
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return DocumentEditorViewModel(container) as T
                }
            }
    }
}
