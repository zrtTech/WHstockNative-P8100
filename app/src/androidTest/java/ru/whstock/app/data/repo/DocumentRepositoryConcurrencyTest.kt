package ru.whstock.app.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ru.whstock.app.data.db.DocumentEntity
import ru.whstock.app.data.db.WarehouseDatabase
import ru.whstock.app.domain.model.DocumentItem

@RunWith(AndroidJUnit4::class)
class DocumentRepositoryConcurrencyTest {

    private lateinit var db: WarehouseDatabase
    private lateinit var repository: DocumentRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, WarehouseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = DocumentRepository(
            database = db,
            logRepository = LogRepository(db.logDao())
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun setWarehouseAndSaveItem_inParallel_keepsSavedItems() = runBlocking {
        val docId = "doc-concurrent"
        db.documentDao().upsertDocument(
            DocumentEntity(
                id = docId,
                type = "WRITEOFF",
                name = "Concurrent",
                status = "ACTIVE",
                createdAt = 10L,
                closedAt = null,
                docWarehouse = "",
                syncStatus = "NONE",
                sentAt = null
            )
        )

        coroutineScope {
            (1..10).map { index ->
                async {
                    awaitAll(
                        async { repository.setDocWarehouse(docId, "WH-$index") },
                        async {
                            repository.saveItem(
                                docId,
                                DocumentItem(
                                    id = "item-$index",
                                    art = "A-$index",
                                    timestamp = index.toLong(),
                                    warehouse = "WH-$index",
                                    meters = 1.0
                                )
                            )
                        }
                    )
                }
            }.awaitAll()
        }

        assertEquals(10, db.documentDao().getItems(docId).size)
    }
}
