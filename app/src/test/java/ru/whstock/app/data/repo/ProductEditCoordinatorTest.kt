package ru.whstock.app.data.repo

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import ru.whstock.app.domain.model.PendingProductEdit
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.Product

class ProductEditCoordinatorTest {
    private val documents: DocumentRepository = mockk(relaxed = true)
    private val products: ProductRepository = mockk(relaxed = true)
    private val settings: SettingsRepository = mockk(relaxed = true)
    private val uiState: UiStateRepository = mockk(relaxed = true)
    private val coordinator = ProductEditCoordinator(documents, products, settings, uiState)

    @Test
    fun `worker prepares previous day but keeps current day batch open`() = runTest {
        val now = 1_700_000_000_000L
        val old = edit("OLD", now - 86_400_000L, "old-id")
        val current = edit("CURRENT", now, "current-id")
        coEvery { uiState.getPendingProductEdits() } returns listOf(old, current)

        val prepared = coordinator.preparePreviousDays(now)

        assertEquals(listOf("OLD"), prepared.map { it.articul })
        coVerify(exactly = 1) { uiState.upsertPendingProductEdit(match { it.editId == "old-id" && it.documentsCreated }) }
        coVerify(exactly = 0) { uiState.upsertPendingProductEdit(match { it.editId == "current-id" }) }
    }

    @Test
    fun `successful metadata retry deletes only matching edit version`() = runTest {
        val edit = edit("LP001", 1L, "stable-edit").copy(documentsCreated = true)
        coEvery { uiState.getPendingProductEdits() } returns listOf(edit)
        coEvery { products.pushProductChanges(edit.current) } returns Result.success(Unit)

        assertEquals(1 to 0, coordinator.pushPreparedMetadata())

        coVerify(exactly = 1) { uiState.deletePendingProductEdit("stable-edit") }
    }

    @Test
    fun `prepared price document keeps original edit day timestamp`() = runTest {
        val timestamp = 1_700_000_000_000L
        val edit = PendingProductEdit(
            articul = "LP001",
            baseline = Product(articul = "LP001", priceRub = 4_500.0, priceUe = 45.0),
            current = Product(articul = "LP001", priceRub = 4_600.0, priceUe = 46.0),
            timestamp = timestamp,
            editId = "price-edit"
        )
        coEvery { settings.getSettings() } returns AppSettings(rubPerAccountingUnit = 100.0)

        coordinator.prepare(edit)

        coVerify(exactly = 1) {
            documents.ensureAutoDocumentQueued(
                any(),
                DocumentType.PRICE,
                any(),
                any(),
                any(),
                false,
                timestamp
            )
        }
    }

    private fun edit(art: String, timestamp: Long, id: String) = PendingProductEdit(
        articul = art,
        baseline = Product(articul = art, width = "150"),
        current = Product(articul = art, width = "151"),
        timestamp = timestamp,
        editId = id
    )
}
