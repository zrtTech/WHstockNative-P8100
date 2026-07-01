package ru.whstock.app.data.repo

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import ru.whstock.app.data.api.PostDocumentRequest
import ru.whstock.app.data.api.SimpleResult
import ru.whstock.app.data.api.WarehouseApi
import ru.whstock.app.data.db.OutboxEntity
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument

/**
 * Unit-tests for [SyncRepository.flushOutbox] — главный путь надёжности синхронизации.
 *
 * Сценарии:
 *  - короткие замыкания (blank URL, offline mode);
 *  - фильтрация по [MAX_SYNC_ATTEMPTS];
 *  - happy path — сохранение `oneCRef`;
 *  - HTTP-ошибка → `SyncState.ERROR` с `"HTTP <code>"`;
 *  - сетевой сбой (исключение от Retrofit) → `SyncState.ERROR` с `"Нет связи"`;
 *  - идемпотентность: ключ из БД пробрасывается в HTTP-заголовок;
 *  - идемпотентность: пустой ключ → fallback `doc:<docId>:<addedAt>`;
 *  - пропуск документов, которых нет в БД (getDocument == null), без падения.
 */
class SyncRepositoryFlushTest {

    private val api: WarehouseApi = mockk()
    private val apiFactory: ApiFactory = mockk()
    private val documentRepository: DocumentRepository = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk()
    private val logRepository: LogRepository = mockk(relaxed = true)

    private lateinit var sut: SyncRepository

    private val baseSettings = AppSettings(
        serverUrl = "http://test/",
        oneCOrganization = "ООО «Текстиль»",
        oneCDefaultUom = "м"
    )

    @Before
    fun setup() {
        sut = SyncRepository(apiFactory, documentRepository, settingsRepository, logRepository)
        coEvery { settingsRepository.getSettings() } returns baseSettings
        every { apiFactory.create(any()) } returns api
    }

    private fun outbox(
        docId: String = "doc-A",
        attempts: Int = 0,
        idempotencyKey: String = "",
        addedAt: Long = 1_700_000_000L
    ) = OutboxEntity(
        docId = docId,
        docType = DocumentType.RECEIVE.serverType,
        attempts = attempts,
        lastError = null,
        addedAt = addedAt,
        lastAttemptAt = null,
        idempotencyKey = idempotencyKey
    )

    private fun document(
        id: String = "doc-A",
        type: DocumentType = DocumentType.RECEIVE
    ) = WarehouseDocument(
        id = id,
        type = type,
        name = "Test ${type.name}",
        status = DocumentStatus.CLOSED,
        createdAt = 1_700_000_000_000L,
        items = listOf(
            DocumentItem(
                id = "i1",
                art = "A-1",
                timestamp = 1_700_000_000_000L,
                meters = 1.0
            )
        )
    )

    private fun successResponse(oneCRef: String?) =
        Response.success(SimpleResult(ok = true, oneCRef = oneCRef))

    private fun queuedResponse() =
        Response.success(SimpleResult(ok = true, queued = true, message = "queued", oneCRef = null))

    private fun errorResponse(code: Int) =
        Response.error<SimpleResult>(code, "{}".toResponseBody("application/json".toMediaType()))

    // ── short-circuits ─────────────────────────────────────────────────────

    @Test
    fun `serverUrl blank short-circuits to 0,0 and never touches API or DB`() = runTest {
        coEvery { settingsRepository.getSettings() } returns baseSettings.copy(serverUrl = "")

        val result = sut.flushOutbox().getOrThrow()

        assertEquals(0 to 0, result)
        coVerify(exactly = 0) { documentRepository.getPendingOutbox() }
        coVerify(exactly = 0) { api.postDocument(any(), any(), any()) }
    }

    @Test
    fun `developerOfflineMode short-circuits to 0,0`() = runTest {
        coEvery { settingsRepository.getSettings() } returns baseSettings.copy(developerOfflineMode = true)

        val result = sut.flushOutbox().getOrThrow()

        assertEquals(0 to 0, result)
        coVerify(exactly = 0) { api.postDocument(any(), any(), any()) }
    }

    // ── MAX_SYNC_ATTEMPTS filter ───────────────────────────────────────────

    @Test
    fun `outbox row with attempts equal to MAX_SYNC_ATTEMPTS is skipped`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "dead", attempts = MAX_SYNC_ATTEMPTS)
        )

        val result = sut.flushOutbox().getOrThrow()

        assertEquals(0 to 0, result)
        coVerify(exactly = 0) { api.postDocument(any(), any(), any()) }
        coVerify(exactly = 0) { documentRepository.getDocument(any()) }
    }

    @Test
    fun `outbox row with attempts above limit is skipped`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "dead", attempts = MAX_SYNC_ATTEMPTS + 3)
        )

        val result = sut.flushOutbox().getOrThrow()

        assertEquals(0 to 0, result)
        coVerify(exactly = 0) { api.postDocument(any(), any(), any()) }
    }

    @Test
    fun `outbox row with attempts below limit IS sent`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "doc-A", attempts = MAX_SYNC_ATTEMPTS - 1, idempotencyKey = "key-A")
        )
        coEvery { documentRepository.getDocument("doc-A") } returns document(id = "doc-A")
        coEvery { api.postDocument(any(), any(), any()) } returns successResponse("ref-A")

        val result = sut.flushOutbox().getOrThrow()

        assertEquals(1 to 0, result)
    }

    // ── happy path ─────────────────────────────────────────────────────────

    @Test
    fun `successful POST updates SENT with oneCRef from response`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "doc-A", idempotencyKey = "key-A")
        )
        coEvery { documentRepository.getDocument("doc-A") } returns document(id = "doc-A")
        coEvery { api.postDocument(any(), any(), any()) } returns successResponse("1c-ref-XYZ")

        val (sent, errors) = sut.flushOutbox().getOrThrow()

        assertEquals(1, sent)
        assertEquals(0, errors)
        coVerify(exactly = 1) {
            documentRepository.updateSyncState("doc-A", SyncState.SENT, oneCRef = "1c-ref-XYZ")
        }
    }

    @Test
    fun `successful POST without oneCRef passes null to updateSyncState`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(idempotencyKey = "k")
        )
        coEvery { documentRepository.getDocument(any()) } returns document()
        coEvery { api.postDocument(any(), any(), any()) } returns successResponse(null)

        sut.flushOutbox().getOrThrow()

        coVerify(exactly = 1) {
            documentRepository.updateSyncState(any(), SyncState.SENT, oneCRef = null)
        }
    }

    // ── HTTP error branch ──────────────────────────────────────────────────

    @Test
    fun `HTTP 500 marks document ERROR with HTTP 500 string`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "doc-A", idempotencyKey = "k")
        )
        coEvery { documentRepository.getDocument("doc-A") } returns document(id = "doc-A")
        coEvery { api.postDocument(any(), any(), any()) } returns errorResponse(500)

        val (sent, errors) = sut.flushOutbox().getOrThrow()

        assertEquals(0, sent)
        assertEquals(1, errors)
        coVerify(exactly = 1) {
            documentRepository.updateSyncState(
                "doc-A",
                SyncState.ERROR,
                match { it?.contains("HTTP 500") == true },
                null,
                match { it?.httpCode == 500 && it.serverCode == "HTTP_500" },
                any()
            )
        }
    }

    @Test
    fun `network failure (exception thrown by api) marks ERROR with Нет связи`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "doc-A", idempotencyKey = "k")
        )
        coEvery { documentRepository.getDocument("doc-A") } returns document(id = "doc-A")
        coEvery { api.postDocument(any(), any(), any()) } throws java.net.SocketTimeoutException("timeout")

        val (sent, errors) = sut.flushOutbox().getOrThrow()

        assertEquals(0, sent)
        assertEquals(1, errors)
        coVerify(exactly = 1) {
            documentRepository.updateSyncState(
                "doc-A",
                SyncState.ERROR,
                match { it?.contains("Нет связи") == true },
                null,
                match { it?.serverCode == "NETWORK_ERROR" && it.retryable },
                any()
            )
        }
    }

    // ── idempotency key behavior ───────────────────────────────────────────

    @Test
    fun `existing idempotencyKey is forwarded to API header verbatim`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "doc-A", idempotencyKey = "stable-key-123")
        )
        coEvery { documentRepository.getDocument("doc-A") } returns document(id = "doc-A")
        val keySlot = slot<String>()
        coEvery { api.postDocument(capture(keySlot), any(), any()) } returns successResponse("ref")

        sut.flushOutbox().getOrThrow()

        assertEquals("stable-key-123", keySlot.captured)
    }

    @Test
    fun `empty idempotencyKey falls back to doc-id-addedAt format for legacy outbox rows`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "doc-LEGACY", addedAt = 99999L, idempotencyKey = "")
        )
        coEvery { documentRepository.getDocument("doc-LEGACY") } returns document(id = "doc-LEGACY")
        val keySlot = slot<String>()
        coEvery { api.postDocument(capture(keySlot), any(), any()) } returns successResponse("ref")

        sut.flushOutbox().getOrThrow()

        assertEquals(
            "legacy outbox row must get stable fallback key, not be sent without one",
            "doc:doc-LEGACY:99999",
            keySlot.captured
        )
    }

    @Test
    fun `blank-only idempotencyKey is treated as empty and falls back`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "doc-X", addedAt = 7L, idempotencyKey = "   ")
        )
        coEvery { documentRepository.getDocument("doc-X") } returns document(id = "doc-X")
        val keySlot = slot<String>()
        coEvery { api.postDocument(capture(keySlot), any(), any()) } returns successResponse("ref")

        sut.flushOutbox().getOrThrow()

        assertEquals("doc:doc-X:7", keySlot.captured)
    }

    // ── document body ──────────────────────────────────────────────────────

    @Test
    fun `posted body has serverType and document payload id`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "doc-A", idempotencyKey = "k")
        )
        coEvery { documentRepository.getDocument("doc-A") } returns document(id = "doc-A", type = DocumentType.MOVE).copy(
            items = listOf(
                DocumentItem(
                    id = "i1",
                    art = "A-1",
                    timestamp = 1_700_000_000_000L,
                    meters = 1.0,
                    fromWarehouse = "A",
                    toWarehouse = "B"
                )
            )
        )
        val bodySlot = slot<PostDocumentRequest>()
        coEvery { api.postDocument(any(), any(), capture(bodySlot)) } returns successResponse("ref")

        sut.flushOutbox().getOrThrow()

        assertEquals(DocumentType.MOVE.serverType, bodySlot.captured.type)
        assertEquals("doc-A", bodySlot.captured.data.id)
    }

    @Test
    fun `outbox row whose document was deleted is silently skipped (counts as error=false)`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "ghost", idempotencyKey = "k")
        )
        coEvery { documentRepository.getDocument("ghost") } returns null

        val (sent, errors) = sut.flushOutbox().getOrThrow()

        // The current contract counts the row as "not sent" via async returning false.
        // Ghost rows accumulate as errors so the manager sees them in attention screen.
        assertEquals(0, sent)
        assertEquals(1, errors)
        coVerify(exactly = 0) { api.postDocument(any(), any(), any()) }
        coVerify(exactly = 0) { documentRepository.updateSyncState(any(), any(), any(), any(), any(), any()) }
    }

    // ── mixed batch ────────────────────────────────────────────────────────

    @Test
    fun `mixed batch counts sent and errors independently`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "ok-1", idempotencyKey = "k1"),
            outbox(docId = "fail-1", idempotencyKey = "k2"),
            outbox(docId = "ok-2", idempotencyKey = "k3"),
            outbox(docId = "dead", attempts = MAX_SYNC_ATTEMPTS, idempotencyKey = "k-skip")
        )
        coEvery { documentRepository.getDocument("ok-1") } returns document(id = "ok-1")
        coEvery { documentRepository.getDocument("fail-1") } returns document(id = "fail-1")
        coEvery { documentRepository.getDocument("ok-2") } returns document(id = "ok-2")

        coEvery {
            api.postDocument(any(), any(), match { it.data.id == "ok-1" })
        } returns successResponse("ref-1")
        coEvery {
            api.postDocument(any(), any(), match { it.data.id == "ok-2" })
        } returns successResponse("ref-2")
        coEvery {
            api.postDocument(any(), any(), match { it.data.id == "fail-1" })
        } returns errorResponse(503)

        val (sent, errors) = sut.flushOutbox().getOrThrow()

        assertEquals(2, sent)
        assertEquals(1, errors)
        coVerify(exactly = 0) { documentRepository.getDocument("dead") }
        coVerify(exactly = 1) { documentRepository.updateSyncState("ok-1", SyncState.SENT, oneCRef = "ref-1") }
        coVerify(exactly = 1) { documentRepository.updateSyncState("ok-2", SyncState.SENT, oneCRef = "ref-2") }
        coVerify(exactly = 1) {
            documentRepository.updateSyncState(
                "fail-1",
                SyncState.ERROR,
                match { it?.contains("HTTP 503") == true },
                null,
                match { it?.httpCode == 503 && it.serverCode == "HTTP_503" },
                any()
            )
        }
    }

    @Test
    fun `2xx queued response without oneCRef marks QUEUED_ON_SERVER and does not count as sent or error`() = runTest {
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox(docId = "doc-A", idempotencyKey = "k")
        )
        coEvery { documentRepository.getDocument("doc-A") } returns document(id = "doc-A")
        coEvery { api.postDocument(any(), any(), any()) } returns queuedResponse()

        val (sent, errors) = sut.flushOutbox().getOrThrow()

        assertEquals(0, sent)
        assertEquals(0, errors)
        coVerify(exactly = 1) {
            documentRepository.updateSyncState(
                "doc-A",
                SyncState.QUEUED_ON_SERVER,
                oneCRef = null,
                errorInfo = match { it.serverCode == "QUEUED_ON_SERVER" },
                payloadJson = any()
            )
        }
    }

    @Test
    fun `price edits from same day are posted as one 1C document`() = runTest {
        val first = document(id = "price-1", type = DocumentType.PRICE).copy(
            createdAt = 1_700_000_000_000L,
            items = listOf(DocumentItem(id = "p1", art = "A-1", timestamp = 1L, newPrice = "10", priceDocCurrency = "UE"))
        )
        val second = document(id = "price-2", type = DocumentType.PRICE).copy(
            createdAt = 1_700_000_100_000L,
            items = listOf(DocumentItem(id = "p2", art = "A-2", timestamp = 2L, newPrice = "20", priceDocCurrency = "UE"))
        )
        coEvery { settingsRepository.getSettings() } returns baseSettings.copy(oneCDefaultPriceType = "Розничная")
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox("price-1", idempotencyKey = "k1"), outbox("price-2", idempotencyKey = "k2")
        )
        coEvery { documentRepository.getDocument("price-1") } returns first
        coEvery { documentRepository.getDocument("price-2") } returns second
        val body = slot<PostDocumentRequest>()
        coEvery { api.postDocument(any(), any(), capture(body)) } returns successResponse("price-ref")

        sut.flushOutbox().getOrThrow()

        coVerify(exactly = 1) { api.postDocument(any(), any(), any()) }
        assertEquals(2, body.captured.data.items.size)
        assertEquals(true, body.captured.data.upsertDailyPriceDocument)
        assertEquals(first.priceDailyBusinessKey(baseSettings.copy(oneCDefaultPriceType = "Розничная")), body.captured.data.priceBatchKey)
    }

    @Test
    fun `compatible price edits from different days are not merged`() = runTest {
        val day = 86_400_000L
        val first = document(id = "price-day-1", type = DocumentType.PRICE).copy(
            createdAt = 1_700_000_000_000L,
            items = listOf(DocumentItem(id = "p1", art = "A-1", timestamp = 1L, newPrice = "10", priceDocCurrency = "UE"))
        )
        val second = document(id = "price-day-2", type = DocumentType.PRICE).copy(
            createdAt = first.createdAt + day,
            items = listOf(DocumentItem(id = "p2", art = "A-2", timestamp = 2L, newPrice = "20", priceDocCurrency = "UE"))
        )
        coEvery { settingsRepository.getSettings() } returns baseSettings.copy(oneCDefaultPriceType = "Розничная")
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox("price-day-1", idempotencyKey = "k1"), outbox("price-day-2", idempotencyKey = "k2")
        )
        coEvery { documentRepository.getDocument("price-day-1") } returns first
        coEvery { documentRepository.getDocument("price-day-2") } returns second
        val bodies = mutableListOf<PostDocumentRequest>()
        coEvery { api.postDocument(any(), any(), capture(bodies)) } returns successResponse("price-ref")

        sut.flushOutbox().getOrThrow()

        coVerify(exactly = 2) { api.postDocument(any(), any(), any()) }
        assertEquals(listOf(1, 1), bodies.map { it.data.items.size }.sorted())
        assertNotEquals(bodies[0].data.id, bodies[1].data.id)
    }

    @Test
    fun `writeoffs from one warehouse are posted as one document`() = runTest {
        fun writeoff(id: String, art: String) = document(id, DocumentType.WRITEOFF).copy(
            items = listOf(DocumentItem(id = "item-$id", art = art, timestamp = 1L, warehouse = "Магазин", cell = "A1", meters = 1.0))
        )
        coEvery { settingsRepository.getSettings() } returns baseSettings.copy(oneCDefaultWriteoffReason = "Инвентаризация")
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox("w1", idempotencyKey = "w-key-1"), outbox("w2", idempotencyKey = "w-key-2")
        )
        coEvery { documentRepository.getDocument("w1") } returns writeoff("w1", "A-1")
        coEvery { documentRepository.getDocument("w2") } returns writeoff("w2", "A-2")
        val body = slot<PostDocumentRequest>()
        coEvery { api.postDocument(any(), any(), capture(body)) } returns successResponse("writeoff-ref")

        sut.flushOutbox().getOrThrow()

        coVerify(exactly = 1) { api.postDocument(any(), any(), any()) }
        assertEquals(2, body.captured.data.items.size)
    }

    @Test
    fun `moves with different warehouse directions stay separate`() = runTest {
        fun move(id: String, from: String, to: String) = document(id, DocumentType.MOVE).copy(
            items = listOf(DocumentItem(id = "item-$id", art = id, timestamp = 1L, fromWarehouse = from, toWarehouse = to, meters = 1.0))
        )
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox("m1", idempotencyKey = "m-key-1"), outbox("m2", idempotencyKey = "m-key-2")
        )
        coEvery { documentRepository.getDocument("m1") } returns move("m1", "Магазин", "Склад")
        coEvery { documentRepository.getDocument("m2") } returns move("m2", "Склад", "Магазин")
        coEvery { api.postDocument(any(), any(), any()) } returns successResponse("move-ref")

        sut.flushOutbox().getOrThrow()

        coVerify(exactly = 2) { api.postDocument(any(), any(), any()) }
    }

    @Test
    fun `repeated price edit keeps only latest line in merged document`() = runTest {
        fun priceDoc(id: String, timestamp: Long, value: String) = document(id, DocumentType.PRICE).copy(
            items = listOf(
                DocumentItem(
                    id = "item-$id",
                    art = "LP001",
                    uid = "product-1",
                    charUid = "char-1",
                    timestamp = timestamp,
                    newPrice = value,
                    priceUeSnapshot = value,
                    priceDocCurrency = "UE"
                )
            )
        )
        coEvery { settingsRepository.getSettings() } returns baseSettings.copy(oneCDefaultPriceType = "Розничная")
        coEvery { documentRepository.getPendingOutbox() } returns listOf(
            outbox("old-price", idempotencyKey = "old-key"), outbox("new-price", idempotencyKey = "new-key")
        )
        coEvery { documentRepository.getDocument("old-price") } returns priceDoc("old-price", 10L, "46.0")
        coEvery { documentRepository.getDocument("new-price") } returns priceDoc("new-price", 20L, "47.0")
        val body = slot<PostDocumentRequest>()
        coEvery { api.postDocument(any(), any(), capture(body)) } returns successResponse("price-ref")

        sut.flushOutbox().getOrThrow()

        assertEquals(1, body.captured.data.items.size)
        assertEquals("47.0", body.captured.data.items.single().price)
        assertEquals(true, body.captured.data.upsertDailyPriceDocument)
        assertEquals(priceDoc("old-price", 10L, "46.0").priceDailyBusinessKey(baseSettings.copy(oneCDefaultPriceType = "Розничная")), body.captured.data.priceBatchKey)
    }
}
