package ru.whstock.app.ui.documents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.domain.model.DocumentType

class DocumentListViewModel(private val container: AppContainer) : ViewModel() {
    private val _type = MutableStateFlow(DocumentType.RECEIVE)
    val type: StateFlow<DocumentType> = _type.asStateFlow()

    val documents = _type.flatMapLatest { container.documentRepository.observeDocuments(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setType(type: DocumentType) {
        _type.value = type
    }

    fun createDocument(name: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val id = container.documentRepository.createDocument(_type.value, name)
            onCreated(id)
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
