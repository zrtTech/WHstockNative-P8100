package ru.whstock.app.ui.documents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentType

class DocumentEditorViewModel(private val container: AppContainer) : ViewModel() {
    private val _docId = MutableStateFlow<String?>(null)
    val docId: StateFlow<String?> = _docId.asStateFlow()

    val document = _docId.filterNotNull()
        .flatMapLatest { container.documentRepository.observeDocument(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setDocumentId(id: String) {
        _docId.value = id
    }

    fun saveItem(item: DocumentItem) {
        val id = _docId.value ?: return
        viewModelScope.launch { container.documentRepository.saveItem(id, item) }
    }

    fun deleteItem(itemId: String) {
        viewModelScope.launch { container.documentRepository.deleteItem(itemId) }
    }

    fun closeOrReopen() {
        val document = document.value ?: return
        viewModelScope.launch {
            if (document.status.name == "ACTIVE") {
                container.documentRepository.closeDocument(document.id)
            } else {
                container.documentRepository.reopenDocument(document.id)
            }
        }
    }

    fun deleteDocument(onDeleted: () -> Unit) {
        val document = document.value ?: return
        viewModelScope.launch {
            container.documentRepository.deleteDocument(document.id)
            onDeleted()
        }
    }

    fun queueSync() {
        val document = document.value ?: return
        viewModelScope.launch {
            container.documentRepository.queueSync(document.id, document.type)
            container.syncRepository.flushOutbox()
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
