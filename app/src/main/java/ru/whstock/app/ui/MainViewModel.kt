package ru.whstock.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import ru.whstock.app.AppContainer
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.EmployeeIdentity
import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.A4ItemDetails
import ru.whstock.app.domain.model.PendingProductEdit
import ru.whstock.app.domain.model.PriceLineSnapshots
import ru.whstock.app.domain.usecase.AutoDocumentGenerator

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

    /** Добавить товар в очередь. Если товар уже есть — заменяет существующую запись. */
    fun addToQueue(baseline: Product, current: Product) {
        val edit = PendingProductEdit(
            articul = current.articul,
            baseline = baseline,
            current = current
        )
        _pendingQueue.value = _pendingQueue.value
            .filter { !it.articul.equals(current.articul, ignoreCase = true) } + edit
        viewModelScope.launch { container.uiStateRepository.upsertPendingProductEdit(edit) }
    }

    fun removeFromQueue(articul: String) {
        _pendingQueue.value = _pendingQueue.value
            .filter { !it.articul.equals(articul, ignoreCase = true) }
        viewModelScope.launch { container.uiStateRepository.deletePendingProductEdit(articul) }
    }

    fun clearQueue() {
        _pendingQueue.value = emptyList()
        viewModelScope.launch { container.uiStateRepository.clearPendingProductEdits() }
    }

    fun pendingQueueSize(): Int = _pendingQueue.value.size

    /**
     * Создаёт документы остатков (WRITEOFF/STOCKIN/MOVE) и документ цены (PRICE) для правки.
     * Только локальные записи Room → outbox; реальная отправка в 1С идёт через WorkManager.
     * Вынесено из ProductCardFragment, чтобы и немедленная отправка, и flush очереди,
     * и выход/logout использовали одну реализацию.
     */
    private suspend fun generateStockAndPriceDocs(
        product: Product,
        baseline: Product,
        operationId: String? = null
    ) {
        val docRepo = container.documentRepository
        AutoDocumentGenerator(docRepo).generate(
            articul = product.articul,
            uid = product.uid,
            oldRows = baseline.stockRows,
            newRows = product.stockRows,
            operationId = operationId
        )
        val priceDiff = kotlin.math.abs(product.priceRub - baseline.priceRub)
        if (priceDiff > 0.001 && product.priceRub > 0) {
            val settings = container.settingsRepository.getSettings()
            val snaps = if (product.priceUe > 0) {
                PriceLineSnapshots.fromUeAmounts(product.priceUe, baseline.priceUe, settings)
            } else {
                PriceLineSnapshots.fromRubAmounts(product.priceRub, baseline.priceRub, settings).getOrNull()
            }
            if (snaps != null) {
                val item = DocumentItem(
                    id = "",
                    art = product.articul,
                    uid = product.uid,
                    charUid = product.selectedCharacteristicUid,
                    charName = product.selectedCharacteristicName,
                    timestamp = System.currentTimeMillis(),
                    // "p" / "oldP" → цена в валюте документа (у.е.), именно её ждёт 1С:УНФ
                    newPrice = snaps.ueNewFormatted,
                    oldPrice = snaps.ueOldFormatted,
                    priceDocCurrency = snaps.docCurrency,
                    priceFxRate = snaps.fxRateFormatted,
                    priceRubSnapshot = snaps.rubNewFormatted,
                    priceUeSnapshot = snaps.ueNewFormatted,
                    priceOldRubSnapshot = snaps.rubOldFormatted,
                    priceOldUeSnapshot = snaps.ueOldFormatted
                )
                if (operationId == null) {
                    val docId = docRepo.createDocument(DocumentType.PRICE, "Авто-цена ${product.articul}")
                    docRepo.saveItem(docId, item.copy(id = UUID.randomUUID().toString()))
                    docRepo.closeAndQueueSync(docId, DocumentType.PRICE)
                } else {
                    docRepo.ensureAutoDocumentQueued(
                        docId = stableUuid("auto-price-doc:$operationId"),
                        type = DocumentType.PRICE,
                        name = "Авто-цена ${product.articul}",
                        item = item.copy(id = stableUuid("auto-price-item:$operationId")),
                        idempotencyKey = "auto-price:$operationId"
                    )
                }
            }
        }
    }

    /**
     * Немедленная отправка одной правки (бесшовный режим): сначала документы (локально, в outbox),
     * затем push метаданных/цены в 1С. Документы-первыми → при сбое push изменения не теряются:
     * документы уже в outbox и доедут через WorkManager. Бросает исключение при ошибке push.
     *
     * operationId детерминирован по паре baseline/current → повтор того же изменения при retry
     * не создаёт дубли, а другое изменение из того же baseline получает отдельный набор документов.
     */
    suspend fun applyEdit(product: Product, baseline: Product) {
        val operationId = stableUuid(seamlessOperationSeed(product, baseline))
        generateStockAndPriceDocs(product, baseline, operationId)
        val push = container.productRepository.pushProductChanges(product)
        if (push.isFailure) throw push.exceptionOrNull() ?: RuntimeException("push failed")
    }

    private fun seamlessOperationSeed(product: Product, baseline: Product): String =
        buildString {
            append("seamless:")
            append(product.articul.trim().uppercase()).append('|')
            append("baseline=").append(productFingerprint(baseline)).append('|')
            append("current=").append(productFingerprint(product))
        }

    private fun productFingerprint(product: Product): String =
        listOf(
            product.articul.trim().uppercase(),
            product.uid.trim(),
            product.namePrint.trim(),
            product.name.trim(),
            product.fullName.trim(),
            product.priceRub.toString(),
            product.priceUe.toString(),
            product.width.trim(),
            product.composition.trim(),
            product.brand.trim(),
            product.density.trim(),
            product.selectedCharacteristicUid.orEmpty().trim(),
            product.selectedCharacteristicName.orEmpty().trim(),
            product.stockRows
                .sortedWith(compareBy({ it.warehouse.trim().lowercase() }, { it.cell.trim().lowercase() }))
                .joinToString(";") { row ->
                    "${row.warehouse.trim().lowercase()},${row.cell.trim().lowercase()},${row.meters}"
                },
            product.pendingPhotoBase64.orEmpty().hashCode().toString()
        ).joinToString("|")

    /**
     * Добавляет в очередь правку у которой документы остатков/цены уже созданы
     * (бесшовный режим: push упал ПОСЛЕ того как generateStockAndPriceDocs завершился).
     * При flush очередь пропустит создание документов (documentsCreated=true) и повторит
     * только pushProductChanges — метаданные и фото дойдут при следующей попытке.
     */
    fun addToQueueWithDocsCreated(baseline: Product, current: Product) {
        val edit = PendingProductEdit(
            articul = current.articul,
            baseline = baseline,
            current = current,
            documentsCreated = true
        )
        _pendingQueue.value = _pendingQueue.value
            .filter { !it.articul.equals(current.articul, ignoreCase = true) } + edit
        viewModelScope.launch { container.uiStateRepository.upsertPendingProductEdit(edit) }
    }

    /**
     * Отправка одной накопленной правки из очереди. Идемпотентна: документы создаются один раз
     * (флаг documentsCreated), повторный push по абсолютным значениям безопасен. Это защищает
     * от дублирования документов, если push упал уже после создания документов.
     */
    suspend fun applyPendingEdit(edit: PendingProductEdit): Result<Unit> = runCatching {
        if (!edit.documentsCreated) {
            generateStockAndPriceDocs(edit.current, edit.baseline, edit.editId)
            markEditDocumentsCreated(edit)
        }
        val push = container.productRepository.pushProductChanges(edit.current)
        if (push.isFailure) throw push.exceptionOrNull() ?: RuntimeException("push failed")
    }

    private fun stableUuid(seed: String): String =
        UUID.nameUUIDFromBytes(seed.toByteArray(StandardCharsets.UTF_8)).toString()

    private suspend fun markEditDocumentsCreated(edit: PendingProductEdit) {
        val updated = edit.copy(documentsCreated = true)
        _pendingQueue.value = _pendingQueue.value.map { if (it.editId == edit.editId) updated else it }
        container.uiStateRepository.upsertPendingProductEdit(updated)
    }

    /**
     * Отправляет всю очередь правок в 1С. Успешные удаляются из очереди (Room + память),
     * неуспешные остаются для повторной попытки. Возвращает (успешно, ошибок).
     */
    suspend fun flushPendingQueue(): Pair<Int, Int> {
        val items = _pendingQueue.value.toList()
        var ok = 0
        var fail = 0
        for (edit in items) {
            applyPendingEdit(edit).fold(
                onSuccess = {
                    ok++
                    removeFromQueue(edit.articul)
                },
                onFailure = { fail++ }
            )
        }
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
