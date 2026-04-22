package ru.whstock.app.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ru.whstock.app.data.db.DocumentEntity
import ru.whstock.app.data.db.DocumentItemEntity
import ru.whstock.app.data.db.WarehouseDatabase

@RunWith(AndroidJUnit4::class)
class DocumentRepositoryObserveTest {

    private lateinit var db: WarehouseDatabase
    private lateinit var repository: DocumentRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, WarehouseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = DocumentRepository(db, LogRepository(db.logDao()))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun observeDocument_returnsDocumentWithItems() = runBlocking {
        val docId = "doc-observe"
        db.documentDao().upsertDocument(
            DocumentEntity(
                id = docId,
                type = "RECEIVE",
                name = "Observe",
                status = "ACTIVE",
                createdAt = 1L,
                closedAt = null,
                docWarehouse = "",
                syncStatus = "NONE",
                sentAt = null
            )
        )
        db.documentDao().upsertItem(
            DocumentItemEntity(
                id = "item-1",
                documentId = docId,
                art = "A-1",
                uid = null,
                charUid = null,
                charName = null,
                ts = 1L,
                namePrint = "",
                fullName = "",
                width = "",
                density = "",
                brand = "",
                composition = "",
                imagesJson = "[]",
                cutsJson = "[]",
                fromWarehouse = "",
                fromCell = "",
                toWarehouse = "",
                toCell = "",
                warehouse = "",
                cell = "",
                meters = 1.0,
                newPrice = "",
                oldPrice = ""
            )
        )

        val document = repository.observeDocument(docId).first()
        assertNotNull(document)
        assertEquals(1, document?.items?.size)
    }
}
