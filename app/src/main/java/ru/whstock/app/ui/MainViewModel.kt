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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.EmployeeIdentity
import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.A4ItemDetails
import ru.whstock.app.domain.model.PendingProductEdit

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

    /** Счётчик товаров, отредактированных и сохранённых в текущей сессии менеджера. */
    private val _managerSessionEdits = MutableStateFlow(0)
    val managerSessionEdits: StateFlow<Int> = _managerSessionEdits.asStateFlow()

    /** Очередь правок в накопительном режиме. Восстанавливается из Room после перезапуска. */
    private val _pendingQueue = MutableStateFlow<List<PendingProductEdit>>(emptyList())
    val pendingQueue: StateFlow<List<PendingProductEdit>> = _pendingQueue.asStateFlow()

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
        restorePersistentUiState()
    }

    fun setSelectedType(type: DocumentType) {
        _selectedType.value = type
    }

    fun openProduct(product: Product) {
        val pending = _pendingQueue.value.firstOrNull {
            it.articul.equals(product.articul, ignoreCase = true) &&
                sameCharacteristic(it.current, product)
        }
        val visibleProduct = pending?.current ?: product
        _currentProductBaseline.value = visibleProduct
        _currentProduct.value = visibleProduct
        _currentProductDirty.value = false
    }

    private fun sameCharacteristic(left: Product, right: Product): Boolean {
        val leftUid = left.selectedCharacteristicUid.orEmpty().trim()
        val rightUid = right.selectedCharacteristicUid.orEmpty().trim()
        return leftUid.isBlank() || rightUid.isBlank() || leftUid.equals(rightUid, ignoreCase = true)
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

    fun incrementSessionEdits() {
        _managerSessionEdits.value = _managerSessionEdits.value + 1
    }

    fun incrementSessionEditsBy(n: Int) {
        if (n <= 0) return
        _managerSessionEdits.value = _managerSessionEdits.value + n
    }

    fun resetSessionEdits() {
        _managerSessionEdits.value = 0
    }

    /** Добавить товар в очередь. Запись в Room завершается до возврата вызывающему коду. */
    suspend fun enqueueEdit(baseline: Product, current: Product): PendingProductEdit {
        val existing = _pendingQueue.value.firstOrNull {
            it.articul.equals(current.articul, ignoreCase = true) && sameCharacteristic(it.current, current)
        }
        val edit = when {
            existing == null -> PendingProductEdit(
                articul = current.articul,
                baseline = baseline,
                current = current
            )
            !existing.documentsCreated -> existing.copy(current = current, timestamp = System.currentTimeMillis())
            else -> PendingProductEdit(
                articul = current.articul,
                baseline = existing.current,
                current = current
            )
        }
        container.uiStateRepository.upsertPendingProductEdit(edit)
        _pendingQueue.value = _pendingQueue.value
            .filterNot {
                it.articul.equals(current.articul, ignoreCase = true) && sameCharacteristic(it.current, current)
            } + edit
        return edit
    }

    fun addToQueue(baseline: Product, current: Product) {
        viewModelScope.launch { enqueueEdit(baseline, current) }
    }

    /**
     * Сохраняет правку локально, сразу готовит документы/outbox и будит WorkManager.
     * Если сети нет, outbox останется в Room и будет отправлен следующей попыткой.
     */
    suspend fun enqueueEditAndScheduleSync(baseline: Product, current: Product): PendingProductEdit {
        val edit = enqueueEdit(baseline, current)
        val prepared = container.productEditCoordinator.prepare(edit)
        container.syncScheduler.scheduleImmediate()
        _pendingQueue.value = _pendingQueue.value
            .filterNot { it.editId == prepared.editId } + prepared
        return prepared
    }

    fun removeFromQueue(edit: PendingProductEdit) {
        _pendingQueue.value = _pendingQueue.value
            .filterNot { it.editId == edit.editId }
        viewModelScope.launch {
            container.uiStateRepository.deletePendingProductEdit(edit.editId)
        }
    }

    fun clearQueue() {
        _pendingQueue.value = emptyList()
        viewModelScope.launch { container.uiStateRepository.clearPendingProductEdits() }
    }

    fun pendingQueueSize(): Int = _pendingQueue.value.size

    /**
     * Отправляет всю очередь правок в 1С. Успешные удаляются из очереди (Room + память),
     * неуспешные остаются для повторной попытки. Возвращает (успешно, ошибок).
     */
    suspend fun flushPendingQueue(): Pair<Int, Int> {
        val prepared = container.productEditCoordinator.prepareAll()
        if (prepared.isNotEmpty()) container.syncScheduler.scheduleImmediate()
        val (ok, fail) = container.productEditCoordinator.pushPreparedMetadata()
        _pendingQueue.value = container.uiStateRepository.getPendingProductEdits()
        incrementSessionEditsBy(ok)
        return ok to fail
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
        persistA4Buffer()
        return A4BufferAddResult(A4BufferAddResult.Status.ADDED, normalized, current.size)
    }

    fun removeA4Item(index: Int) {
        val current = _a4Buffer.value.toMutableList()
        if (index in current.indices) {
            val removed = current.removeAt(index)
            _a4Buffer.value = current
            _a4Details.value = _a4Details.value - removed
            persistA4Buffer()
        }
    }

    fun clearA4Buffer() {
        _a4Buffer.value = emptyList()
        _a4Details.value = emptyMap()
        persistA4Buffer()
    }

    fun a4PrintItems(): List<String> = _a4Buffer.value.distinct().take(A4_BUFFER_LIMIT)

    fun upsertA4Details(details: A4ItemDetails) {
        _a4Details.value = _a4Details.value + (details.art to details)
        persistA4Buffer()
    }

    private fun persistA4Buffer() {
        val arts = _a4Buffer.value
        val details = _a4Details.value
        viewModelScope.launch { container.uiStateRepository.replaceA4Buffer(arts, details) }
    }

    private fun restorePersistentUiState() {
        viewModelScope.launch {
            container.uiStateRepository.observeA4Arts()
                .distinctUntilChanged()
                .collect { arts ->
                    if (_a4Buffer.value != arts) {
                        _a4Buffer.value = arts
                    }
                }
        }
        viewModelScope.launch {
            container.uiStateRepository.observeA4Details()
                .distinctUntilChanged()
                .collect { details ->
                    if (_a4Details.value != details) {
                        _a4Details.value = details
                    }
                }
        }
        viewModelScope.launch {
            container.uiStateRepository.observePendingProductEdits()
                .distinctUntilChanged()
                .collect { edits ->
                    if (_pendingQueue.value != edits) {
                        _pendingQueue.value = edits
                        val current = _currentProduct.value
                        if (current != null && !_currentProductDirty.value) {
                            val pending = edits.firstOrNull {
                                it.articul.equals(current.articul, ignoreCase = true) &&
                                    sameCharacteristic(it.current, current)
                            }
                            if (pending != null) {
                                _currentProductBaseline.value = pending.current
                                _currentProduct.value = pending.current
                            }
                        }
                    }
                }
        }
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

    suspend fun authenticateEmployeeQr(code: String): EmployeeIdentity? =
        container.settingsRepository.verifyEmployeeByPinOrQr(code)

    suspend fun activateTemporaryEmployee(identity: EmployeeIdentity) {
        container.settingsRepository.loginEmployee(identity)
        _activeEmployee.value = identity
        _temporaryManagerMode.value = true
    }

    suspend fun activateManagerEmployee(identity: EmployeeIdentity) {
        container.settingsRepository.login()
        container.settingsRepository.loginEmployee(identity)
        _activeEmployee.value = identity
        _managerLoggedIn.value = true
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
            resetSessionEdits()
            // ВАЖНО: очередь правок НЕ стираем — это потеря данных. Очередь переживает logout
            // и восстанавливается при следующем входе. Защитный диалог при выходе с непустой
            // очередью реализован в UI (MainActivity / ProductCardFragment).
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
