package ru.whstock.app.ui.documents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.WarehouseDocument

@OptIn(ExperimentalCoroutinesApi::class)
class DocumentListViewModel(private val container: AppContainer) : ViewModel() {
    private val _type = MutableStateFlow(DocumentType.RECEIVE)
    val type: StateFlow<DocumentType> = _type.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val allDocuments = _type.flatMapLatest { container.documentRepository.observeDocuments(it) }

    /**
     * Filtered document list — filtering runs on Dispatchers.Default, never on the main thread.
     * This replaces the in-Fragment renderDocuments() with its 200ms debounce.
     */
    /**
     * Filtered document list — runs on Dispatchers.Default, never on main thread.
     *
     * SharingStarted.Lazily — upstream Room query starts on first subscriber and is NEVER
     * cancelled, even if the view is temporarily destroyed (e.g., DocumentEditor on back-stack).
     * This prevents the brief emptyList() flash that WhileSubscribed(5_000) caused when the
     * user spent >5 s in the editor and returned to the list.
     */
    val documents: StateFlow<List<WarehouseDocument>> =
        combine(allDocuments, _searchQuery) { docs, query ->
            if (query.isBlank()) docs
            else docs.filter { doc ->
                doc.name.contains(query, ignoreCase = true) ||
                    doc.items.any { item -> item.art.contains(query, ignoreCase = true) }
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun setType(type: DocumentType) {
        _type.value = type
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query.trim()
    }

    fun createDocument(name: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val employee = container.settingsRepository.activeEmployeeSession()
            val id = container.documentRepository.createDocument(
                type = _type.value,
                name = name,
                responsible = employee?.employeeName.orEmpty(),
                actorId = employee?.employeeId.orEmpty(),
                actorName = employee?.employeeName.orEmpty()
            )
            onCreated(id)
        }
    }

    fun deleteDocument(document: WarehouseDocument, onResult: (String) -> Unit) {
        if (document.syncState == SyncState.SENT || !document.oneCRef.isNullOrBlank()) {
            onResult("Документ уже проведён в 1С")
            return
        }
        viewModelScope.launch {
            runCatching {
                val employee = container.settingsRepository.activeEmployeeSession()
                container.documentRepository.deleteDocument(
                    docId = document.id,
                    actorId = employee?.employeeId.orEmpty(),
                    actorName = employee?.employeeName.orEmpty()
                )
            }.onSuccess {
                onResult("Документ удалён")
            }.onFailure {
                onResult("Не удалось удалить: ${it.message ?: "ошибка"}")
            }
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return DocumentListViewModel(container) as T
                }
            }
    }
}
