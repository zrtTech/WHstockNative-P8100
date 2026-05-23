package ru.whstock.app.domain.usecase

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ru.whstock.app.data.db.WarehouseDatabase
import ru.whstock.app.data.repo.DocumentRepository
import ru.whstock.app.data.repo.LogRepository
import ru.whstock.app.domain.model.StockRow

@RunWith(AndroidJUnit4::class)
class AutoDocumentGeneratorIdempotencyTest {
    private lateinit var db: WarehouseDatabase
    private lateinit var generator: AutoDocumentGenerator

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, WarehouseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        generator = AutoDocumentGenerator(DocumentRepository(db, LogRepository(db.logDao())))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun repeatedGenerationWithSameOperationIdDoesNotDuplicateDocumentsOrOutbox() = runBlocking {
        val oldRows = listOf(StockRow(warehouse = "Магазин", cell = "A1", meters = 5.0))
        val newRows = listOf(StockRow(warehouse = "Магазин", cell = "A1", meters = 7.0))

        generator.generate(
            articul = "LP001",
            uid = "uid-1",
            oldRows = oldRows,
            newRows = newRows,
            operationId = "edit-id-1"
        )
        generator.generate(
            articul = "LP001",
            uid = "uid-1",
            oldRows = oldRows,
            newRows = newRows,
            operationId = "edit-id-1"
        )

        val documents = db.documentDao().getAllDocuments()
        val outbox = db.outboxDao().getAll()

        assertEquals(1, documents.size)
        assertEquals(1, outbox.size)
        assertEquals(documents.first().id, outbox.first().docId)
        assertTrue(outbox.first().idempotencyKey.contains("edit-id-1"))
    }

    @Test
    fun differentOperationIdsFromSameBaselineCreateSeparateAutoDocuments() = runBlocking {
        val oldRows = listOf(StockRow(warehouse = "Магазин", cell = "A1", meters = 5.0))
        val firstChange = listOf(StockRow(warehouse = "Магазин", cell = "A1", meters = 7.0))
        val secondChange = listOf(StockRow(warehouse = "Магазин", cell = "A1", meters = 8.0))

        generator.generate(
            articul = "LP001",
            uid = "uid-1",
            oldRows = oldRows,
            newRows = firstChange,
            operationId = "same-baseline-change-1"
        )
        generator.generate(
            articul = "LP001",
            uid = "uid-1",
            oldRows = oldRows,
            newRows = secondChange,
            operationId = "same-baseline-change-2"
        )

        val documents = db.documentDao().getAllDocuments()
        val outbox = db.outboxDao().getAll()

        assertEquals(2, documents.size)
        assertEquals(2, outbox.size)
        assertTrue(outbox.any { it.idempotencyKey.contains("same-baseline-change-1") })
        assertTrue(outbox.any { it.idempotencyKey.contains("same-baseline-change-2") })
    }
}
