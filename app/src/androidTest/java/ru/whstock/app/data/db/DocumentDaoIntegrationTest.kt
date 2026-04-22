package ru.whstock.app.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentDaoIntegrationTest {

    private lateinit var db: WarehouseDatabase
    private lateinit var dao: DocumentDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, WarehouseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.documentDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun updateDocumentFields_doesNotDeleteItems() = runBlocking {
        val docId = "doc-1"
        dao.upsertDocument(baseDocument(docId))
        dao.upsertItems(
            listOf(
                baseItem("i1", docId),
                baseItem("i2", docId),
                baseItem("i3", docId)
            )
        )

        dao.updateDocumentWarehouse(docId, "Основной")
        dao.updateDocumentStatus(docId, "CLOSED", 123L)
        dao.updateSyncFields(docId, "PENDING", null, null)

        assertEquals(3, dao.getItems(docId).size)
    }

    private fun baseDocument(id: String) = DocumentEntity(
        id = id,
        type = "WRITEOFF",
        name = "Test",
        status = "ACTIVE",
        createdAt = 1L,
        closedAt = null,
        docWarehouse = "",
        syncStatus = "NONE",
        sentAt = null
    )

    private fun baseItem(id: String, docId: String) = DocumentItemEntity(
        id = id,
        documentId = docId,
        art = "A-$id",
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
}
