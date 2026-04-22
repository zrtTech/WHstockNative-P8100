package ru.whstock.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.EmployeeIdentity
import ru.whstock.app.domain.model.Product

data class A4BufferAddResult(
    val status: Status,
    val art: String,
    val index: Int = -1
) {
    enum class Status {
        ADDED,
        DUPLICATE,
        FULL,
        EMPTY
    }
}

data class A4ItemDetails(
    val art: String,
    val priceRub: Double,
    val totalMeters: Double
)

class MainViewModel(val container: AppContainer) : ViewModel() {
    private val _managerLoggedIn = MutableStateFlow(false)
    val managerLoggedIn: StateFlow<Boolean> = _managerLoggedIn.asStateFlow()
    private val _activeEmployee = MutableStateFlow<EmployeeIdentity?>(null)
    val activeEmployee: StateFlow<EmployeeIdentity?> = _activeEmployee.asStateFlow()

    private val _selectedType = MutableStateFlow(DocumentType.RECEIVE)
    val selectedType: StateFlow<DocumentType> = _selectedType.asStateFlow()

    private val _currentProduct = MutableStateFlow<Product?>(null)
    val currentProduct: StateFlow<Product?> = _currentProduct.asStateFlow()

    private val _currentProductBaseline = MutableStateFlow<Product?>(null)
    val currentProductBaseline: StateFlow<Product?> = _currentProductBaseline.asStateFlow()

    private val _currentProductDirty = MutableStateFlow(false)
    val currentProductDirty: StateFlow<Boolean> = _currentProductDirty.asStateFlow()

    private val _temporaryManagerMode = MutableStateFlow(false)
    val temporaryManagerMode: StateFlow<Boolean> = _temporaryManagerMode.asStateFlow()

    private val _a4CollectMode = MutableStateFlow(false)
    val a4CollectMode: StateFlow<Boolean> = _a4CollectMode.asStateFlow()

    private val _a4Buffer = MutableStateFlow<List<String>>(emptyList())
    val a4Buffer: StateFlow<List<String>> = _a4Buffer.asStateFlow()
    private val _a4Details = MutableStateFlow<Map<String, A4ItemDetails>>(emptyMap())
    val a4Details: StateFlow<Map<String, A4ItemDetails>> = _a4Details.asStateFlow()

    // ── Outbox-счётчик ожидающих синхронизации документов ──
    val outboxCount: StateFlow<Int> = container.documentRepository
        .observeOutbox()
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /**
     * Счётчик документов, требующих внимания: исчерпан лимит попыток
     * автосинхронизации, либо последняя попытка завершилась явной ошибкой.
     * Используется для отдельного индикатора в overflow-меню.
     */
    val attentionCount: StateFlow<Int> = container.documentRepository
        .observeAttentionOutbox()
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    // ── Badge-счётчики активных документов по типам (как в web tab-badges) ──
    val badgeReceive: StateFlow<Int> = container.documentRepository
        .observeActiveCount(DocumentType.RECEIVE)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val badgeMove: StateFlow<Int> = container.documentRepository
        .observeActiveCount(DocumentType.MOVE)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val badgeWriteoff: StateFlow<Int> = container.documentRepository
        .observeActiveCount(DocumentType.WRITEOFF)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val badgeStockin: StateFlow<Int> = container.documentRepository
        .observeActiveCount(DocumentType.STOCKIN)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val badgePrice: StateFlow<Int> = container.documentRepository
        .observeActiveCount(DocumentType.PRICE)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init {
        refreshManagerState()
        refreshEmployeeState()
    }

    fun setSelectedType(type: DocumentType) {
        _selectedType.value = type
    }

    fun openProduct(product: Product) {
        _currentProductBaseline.value = product
        _currentProduct.value = product
        _currentProductDirty.value = false
    }

    fun setCurrentProduct(product: Product?) {
        _currentProduct.value = product
        _currentProductDirty.value = product != null && product != _currentProductBaseline.value
    }

    fun markCurrentProductSynced(product: Product) {
        _currentProductBaseline.value = product
        _currentProduct.value = product
        _currentProductDirty.value = false
    }

    fun clearCurrentProduct() {
        _currentProductBaseline.value = null
        _currentProduct.value = null
        _currentProductDirty.value = false
    }

    fun enableTemporaryManagerMode(enabled: Boolean) {
        _temporaryManagerMode.value = enabled
    }

    fun setA4CollectMode(enabled: Boolean) {
        _a4CollectMode.value = enabled
    }

    fun tryAddA4Item(art: String): A4BufferAddResult {
        val normalized = art.trim().uppercase()
        if (normalized.isBlank()) {
            return A4BufferAddResult(A4BufferAddResult.Status.EMPTY, "")
        }
        val current = _a4Buffer.value
        val duplicateIndex = current.indexOf(normalized)
        if (duplicateIndex >= 0) {
            return A4BufferAddResult(A4BufferAddResult.Status.DUPLICATE, normalized, duplicateIndex)
        }
        if (current.size >= A4_BUFFER_LIMIT) {
            return A4BufferAddResult(A4BufferAddResult.Status.FULL, normalized)
        }
        _a4Buffer.value = current + normalized
        return A4BufferAddResult(A4BufferAddResult.Status.ADDED, normalized, current.size)
    }

    fun removeA4Item(index: Int) {
        val current = _a4Buffer.value.toMutableList()
        if (index in current.indices) {
            val removed = current.removeAt(index)
            _a4Buffer.value = current
            _a4Details.value = _a4Details.value - removed
        }
    }

    fun clearA4Buffer() {
        _a4Buffer.value = emptyList()
        _a4Details.value = emptyMap()
    }

    fun a4PrintItems(): List<String> = _a4Buffer.value.distinct().take(A4_BUFFER_LIMIT)

    fun upsertA4Details(details: A4ItemDetails) {
        _a4Details.value = _a4Details.value + (details.art to details)
    }

    fun loginSuccess() {
        viewModelScope.launch {
            container.settingsRepository.login()
            _managerLoggedIn.value = true
        }
    }

    fun refreshManagerState() {
        viewModelScope.launch {
            _managerLoggedIn.value = container.settingsRepository.isLoggedIn()
        }
    }

    fun loginEmployee(identity: EmployeeIdentity) {
        viewModelScope.launch {
            container.settingsRepository.loginEmployee(identity)
            _activeEmployee.value = identity
        }
    }

    fun refreshEmployeeState() {
        viewModelScope.launch {
            val session = container.settingsRepository.activeEmployeeSession()
            _activeEmployee.value = session?.let {
                EmployeeIdentity(
                    id = it.employeeId,
                    name = it.employeeName,
                    pinHash = "",
                    active = true
                )
            }
        }
    }

    fun flushOutbox(onResult: (Result<Pair<Int, Int>>) -> Unit) {
        viewModelScope.launch {
            val result = container.syncRepository.flushOutbox()
            onResult(result)
        }
    }

    fun logout() {
        viewModelScope.launch {
            container.settingsRepository.logout()
            container.settingsRepository.logoutEmployee()
            _managerLoggedIn.value = false
            _activeEmployee.value = null
            _temporaryManagerMode.value = false
            clearCurrentProduct()
        }
    }

    companion object {
        const val A4_BUFFER_LIMIT = 10

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return MainViewModel(container) as T
                }
            }
    }
}
