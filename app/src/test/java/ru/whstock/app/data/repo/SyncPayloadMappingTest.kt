package ru.whstock.app.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.ReceiveCut
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument

/**
 * Pure-JVM unit tests for `WarehouseDocument.toPayload` / `DocumentItem.toPayload`.
 *
 * Цель — зафиксировать контракт сериализации на middleware для всех 5 типов документов
 * (RECEIVE / MOVE / WRITEOFF / STOCKIN / PRICE) и защититься от регрессий при
 * переименовании полей и удалении веток маппинга.
 */
class SyncPayloadMappingTest {

    private val baseSettings = AppSettings(
        serverUrl = "http://test/",
        oneCOrganization = "ООО «Текстиль»",
        oneCDefaultUom = "м",
        oneCAccountingCurrency = "UE",
        oneCDefaultWriteoffReason = "Брак",
        oneCDefaultPriceType = "Оптовая",
        rubPerAccountingUnit = 100.0
    )

    private fun item(
        id: String = "i1",
        art: String = "A-1",
        meters: Double = 0.0,
        newPrice: String = "",
        oldPrice: String = "",
        priceUeSnapshot: String = "",
        priceOldUeSnapshot: String = "",
        priceRubSnapshot: String = "",
        priceOldRubSnapshot: String = "",
        priceFxRate: String = "",
        priceDocCurrency: String = "",
        warehouse: String = "",
        cell: String = "",
        fromWarehouse: String = "",
        toWarehouse: String = "",
        fromCell: String = "",
        toCell: String = "",
        cuts: List<ReceiveCut> = emptyList(),
        images: List<String> = emptyList()
    ) = DocumentItem(
        id = id,
        art = art,
        timestamp = 1_700_000_000_000L,
        meters = meters,
        newPrice = newPrice,
        oldPrice = oldPrice,
        priceUeSnapshot = priceUeSnapshot,
        priceOldUeSnapshot = priceOldUeSnapshot,
        priceRubSnapshot = priceRubSnapshot,
        priceOldRubSnapshot = priceOldRubSnapshot,
        priceFxRate = priceFxRate,
        priceDocCurrency = priceDocCurrency,
        warehouse = warehouse,
        cell = cell,
        fromWarehouse = fromWarehouse,
        toWarehouse = toWarehouse,
        fromCell = fromCell,
        toCell = toCell,
        cuts = cuts,
        images = images
    )

    private fun doc(
        type: DocumentType,
        items: List<DocumentItem> = emptyList(),
        docWarehouse: String = "",
        closedAt: Long? = null,
        sentAt: Long? = null,
        notes: String = "",
        responsible: String = "",
        syncState: SyncState = SyncState.PENDING,
        status: DocumentStatus = DocumentStatus.CLOSED
    ) = WarehouseDocument(
        id = "doc-1",
        type = type,
        name = "Test ${type.name}",
        status = status,
        createdAt = 1_700_000_000_000L,
        closedAt = closedAt,
        docWarehouse = docWarehouse,
        syncState = syncState,
        sentAt = sentAt,
        notes = notes,
        responsible = responsible,
        items = items
    )

    // ── DocumentPayload level ──────────────────────────────────────────────

    @Test
    fun `RECEIVE payload includes organization and no priceType or writeoffReason`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 5.0, warehouse = "Склад1", cell = "A1")))
        val p = d.toPayload(baseSettings)
        assertEquals("doc-1", p.id)
        assertEquals("closed", p.status)
        assertEquals("ООО «Текстиль»", p.organization)
        assertNull("RECEIVE must NOT send writeoffReason", p.writeoffReason)
        assertNull("RECEIVE must NOT send priceType", p.priceType)
        assertNull("RECEIVE must NOT send currency", p.currency)
        assertEquals(1, p.items.size)
    }

    @Test
    fun `MOVE payload has no writeoffReason or priceType`() {
        val d = doc(DocumentType.MOVE, items = listOf(
            item(meters = 3.0, fromWarehouse = "A", toWarehouse = "B", fromCell = "1", toCell = "2")
        ))
        val p = d.toPayload(baseSettings)
        assertNull(p.writeoffReason)
        assertNull(p.priceType)
        assertEquals("A", p.items[0].fromWarehouse)
        assertEquals("B", p.items[0].toWarehouse)
        assertEquals("1", p.items[0].fromCell)
        assertEquals("2", p.items[0].toCell)
    }

    @Test
    fun `WRITEOFF payload carries writeoffReason from settings and no priceType`() {
        val d = doc(DocumentType.WRITEOFF, items = listOf(item(meters = 1.0, warehouse = "Склад1")))
        val p = d.toPayload(baseSettings)
        assertEquals("Брак", p.writeoffReason)
        assertNull(p.priceType)
        assertNull(p.currency)
    }

    @Test
    fun `WRITEOFF omits writeoffReason when setting is blank`() {
        val d = doc(DocumentType.WRITEOFF, items = listOf(item(meters = 1.0)))
        val p = d.toPayload(baseSettings.copy(oneCDefaultWriteoffReason = ""))
        assertNull("blank writeoffReason must be omitted, not sent as empty", p.writeoffReason)
    }

    @Test
    fun `STOCKIN payload has no writeoffReason or priceType`() {
        val d = doc(DocumentType.STOCKIN, items = listOf(item(meters = 2.0, warehouse = "Склад1", cell = "B3")))
        val p = d.toPayload(baseSettings)
        assertNull(p.writeoffReason)
        assertNull(p.priceType)
        assertNull(p.currency)
        assertEquals("Склад1", p.items[0].warehouse)
        assertEquals("B3", p.items[0].cell)
    }

    @Test
    fun `PRICE payload carries priceType and currency`() {
        val d = doc(DocumentType.PRICE, items = listOf(
            item(art = "A-1", newPrice = "123.45")
        ))
        val p = d.toPayload(baseSettings)
        assertEquals("Оптовая", p.priceType)
        assertEquals("UE", p.currency)
        assertEquals(true, p.upsertDailyPriceDocument)
        assertNotNull(p.priceBatchKey)
        assertTrue(p.priceBatchKey!!.startsWith("PRICE|"))
        assertTrue(p.priceBatchKey!!.contains("|ооо «текстиль»|оптовая|ue"))
        assertNull(p.writeoffReason)
    }

    @Test
    fun `PRICE currency prefers line snapshot over settings`() {
        val d = doc(DocumentType.PRICE, items = listOf(
            item(priceDocCurrency = "USD", priceUeSnapshot = "10")
        ))
        val p = d.toPayload(baseSettings)
        assertEquals("USD", p.currency)
    }

    @Test
    fun `PRICE currency falls back to UE when settings currency is blank`() {
        val d = doc(DocumentType.PRICE, items = listOf(item(newPrice = "5")))
        val p = d.toPayload(baseSettings.copy(oneCAccountingCurrency = ""))
        assertEquals("UE", p.currency)
    }

    @Test
    fun `docWarehouse blank is serialized as null`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 1.0)), docWarehouse = "")
        val p = d.toPayload(baseSettings)
        assertNull(p.docWarehouse)
    }

    @Test
    fun `docWarehouse is passed through when non-blank`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 1.0)), docWarehouse = "Основной")
        val p = d.toPayload(baseSettings)
        assertEquals("Основной", p.docWarehouse)
    }

    @Test
    fun `status ACTIVE maps to active and CLOSED maps to closed`() {
        val active = doc(DocumentType.RECEIVE, status = DocumentStatus.ACTIVE).toPayload(baseSettings)
        val closed = doc(DocumentType.RECEIVE, status = DocumentStatus.CLOSED).toPayload(baseSettings)
        assertEquals("active", active.status)
        assertEquals("closed", closed.status)
    }

    @Test
    fun `organization blank is serialized as null`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 1.0)))
        val p = d.toPayload(baseSettings.copy(oneCOrganization = ""))
        assertNull(p.organization)
    }

    // ── DocumentItemPayload level ──────────────────────────────────────────

    @Test
    fun `meters greater than zero is formatted with 2 decimals and uom is attached`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 3.5)))
        val p = d.toPayload(baseSettings)
        assertEquals("3.50", p.items[0].meters)
        assertEquals("м", p.items[0].uom)
    }

    @Test
    fun `meters zero is null and uom is null`() {
        val d = doc(DocumentType.PRICE, items = listOf(item(newPrice = "1.0")))
        val p = d.toPayload(baseSettings)
        assertNull(p.items[0].meters)
        assertNull(p.items[0].uom)
    }

    @Test
    fun `PRICE item uses snapshot when present over current newPrice`() {
        val d = doc(DocumentType.PRICE, items = listOf(
            item(
                newPrice = "999",
                priceUeSnapshot = "10.5",
                priceOldUeSnapshot = "9.0",
                priceRubSnapshot = "1050",
                priceOldRubSnapshot = "900",
                priceFxRate = "100",
                priceDocCurrency = "UE"
            )
        ))
        val p = d.toPayload(baseSettings).items[0]
        assertEquals("10.5", p.price)
        assertEquals("9.0", p.oldPrice)
        assertEquals("1050", p.priceRub)
        assertEquals("900", p.priceRubOld)
        assertEquals("100", p.fxRate)
        assertEquals("UE", p.currency)
    }

    @Test
    fun `PRICE item falls back to newPrice oldPrice when no snapshot`() {
        val d = doc(DocumentType.PRICE, items = listOf(
            item(newPrice = "50", oldPrice = "40")
        ))
        val p = d.toPayload(baseSettings).items[0]
        assertEquals("50", p.price)
        assertEquals("40", p.oldPrice)
        assertNull("no snapshot → priceRub null", p.priceRub)
        assertNull("no snapshot → fxRate null", p.fxRate)
    }

    @Test
    fun `non-PRICE item does NOT carry priceRub or fxRate or line currency`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(
            item(
                meters = 5.0,
                newPrice = "100",
                priceUeSnapshot = "ignored",
                priceRubSnapshot = "ignored",
                priceFxRate = "ignored",
                priceDocCurrency = "ignored"
            )
        ))
        val p = d.toPayload(baseSettings).items[0]
        assertEquals("100", p.price)
        assertNull(p.priceRub)
        assertNull(p.priceRubOld)
        assertNull(p.fxRate)
        assertNull(p.currency)
    }

    @Test
    fun `RECEIVE cuts are serialized through ReceiveCutPayload`() {
        val cuts = listOf(ReceiveCut(warehouse = "Склад1", meters = 2.25, cell = "A1"))
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 2.25, cuts = cuts)))
        val payload = d.toPayload(baseSettings).items[0]
        assertNotNull(payload.cuts)
        assertEquals(1, payload.cuts!!.size)
        assertEquals("Склад1", payload.cuts!![0].warehouse)
        assertEquals(2.25, payload.cuts!![0].meters, 0.0001)
        assertEquals("A1", payload.cuts!![0].cell)
    }

    @Test
    fun `empty cuts become null in payload`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 1.0)))
        val p = d.toPayload(baseSettings).items[0]
        assertNull(p.cuts)
    }

    @Test
    fun `empty images become null in payload`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 1.0)))
        val p = d.toPayload(baseSettings).items[0]
        assertNull(p.images)
    }

    @Test
    fun `non-empty images pass through`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 1.0, images = listOf("photo-1.jpg"))))
        val p = d.toPayload(baseSettings).items[0]
        assertEquals(listOf("photo-1.jpg"), p.images)
    }

    @Test
    fun `meters formatting uses dot separator regardless of JVM default locale`() {
        // Regression guard: String.format without Locale uses default locale; in ru-RU that
        // would emit "3,50" which breaks JSON / 1C parsing. toPayload's formatting must be
        // locale-independent.
        val defaultLocale = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ru-RU"))
            val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 3.5)))
            val p = d.toPayload(baseSettings).items[0]
            assertFalse("meters must use dot, not comma — got ${p.meters}", p.meters!!.contains(","))
            assertTrue(p.meters!!.contains("."))
        } finally {
            java.util.Locale.setDefault(defaultLocale)
        }
    }

    @Test
    fun `closedAt null is omitted from payload`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 1.0)), closedAt = null)
        val p = d.toPayload(baseSettings)
        assertNull(p.closedAt)
    }

    @Test
    fun `closedAt is serialized as ISO when set`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 1.0)), closedAt = 1_700_000_000_000L)
        val p = d.toPayload(baseSettings)
        assertNotNull(p.closedAt)
        assertTrue("ISO format expected", p.closedAt!!.endsWith("Z"))
    }

    @Test
    fun `responsible and notes blank are serialized as null`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 1.0)), notes = "", responsible = "")
        val p = d.toPayload(baseSettings)
        assertNull(p.notes)
        assertNull(p.responsible)
    }

    @Test
    fun `responsible and notes non-blank pass through`() {
        val d = doc(DocumentType.RECEIVE, items = listOf(item(meters = 1.0)), notes = "срочно", responsible = "Иванов")
        val p = d.toPayload(baseSettings)
        assertEquals("срочно", p.notes)
        assertEquals("Иванов", p.responsible)
    }
}
