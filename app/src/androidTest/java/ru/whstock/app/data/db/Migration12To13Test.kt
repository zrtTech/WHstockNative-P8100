package ru.whstock.app.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration12To13Test {
    private lateinit var helper: SupportSQLiteOpenHelper
    private lateinit var db: SupportSQLiteDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val callback = object : SupportSQLiteOpenHelper.Callback(12) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE outbox (
                        docId TEXT NOT NULL,
                        docType TEXT NOT NULL,
                        attempts INTEGER NOT NULL,
                        lastError TEXT,
                        addedAt INTEGER NOT NULL,
                        lastAttemptAt INTEGER,
                        idempotencyKey TEXT NOT NULL DEFAULT '',
                        PRIMARY KEY(docId)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE document_items (
                        id TEXT NOT NULL,
                        documentId TEXT NOT NULL,
                        art TEXT NOT NULL,
                        uid TEXT,
                        charUid TEXT,
                        charName TEXT,
                        ts INTEGER NOT NULL,
                        namePrint TEXT NOT NULL,
                        fullName TEXT NOT NULL,
                        width TEXT NOT NULL,
                        density TEXT NOT NULL,
                        brand TEXT NOT NULL,
                        composition TEXT NOT NULL,
                        imagesJson TEXT NOT NULL,
                        cutsJson TEXT NOT NULL,
                        fromWarehouse TEXT NOT NULL,
                        fromCell TEXT NOT NULL,
                        toWarehouse TEXT NOT NULL,
                        toCell TEXT NOT NULL,
                        warehouse TEXT NOT NULL,
                        cell TEXT NOT NULL,
                        meters REAL NOT NULL DEFAULT 0,
                        newPrice TEXT NOT NULL,
                        oldPrice TEXT NOT NULL,
                        priceDocCurrency TEXT NOT NULL DEFAULT '',
                        priceFxRate TEXT NOT NULL DEFAULT '',
                        priceRubSnapshot TEXT NOT NULL DEFAULT '',
                        priceUeSnapshot TEXT NOT NULL DEFAULT '',
                        priceOldRubSnapshot TEXT NOT NULL DEFAULT '',
                        priceOldUeSnapshot TEXT NOT NULL DEFAULT '',
                        PRIMARY KEY(id)
                    )
                    """.trimIndent()
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(callback)
            .build()
        helper = FrameworkSQLiteOpenHelperFactory().create(config)
        db = helper.writableDatabase
    }

    @After
    fun tearDown() {
        helper.close()
    }

    @Test
    fun migration_preserves_legacy_lastError_as_structured_details() {
        db.execSQL(
            """
            INSERT INTO outbox (docId, docType, attempts, lastError, addedAt, lastAttemptAt, idempotencyKey)
            VALUES ('doc-1', 'RECEIVE', 2, 'HTTP 500', 1700000000000, 1700000001000, 'idem-1')
            """.trimIndent()
        )

        Migrations.MIGRATION_12_13.migrate(db)

        db.query(
            """
            SELECT lastError, lastErrorSource, lastErrorSeverity, lastErrorCode, lastErrorDetails,
                   lastErrorRetryable, lastPayloadJson
            FROM outbox WHERE docId = 'doc-1'
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("HTTP 500", cursor.getString(0))
            assertEquals("UNKNOWN", cursor.getString(1))
            assertEquals("ERROR", cursor.getString(2))
            assertEquals("LEGACY_ERROR", cursor.getString(3))
            assertEquals("HTTP 500", cursor.getString(4))
            assertEquals(1, cursor.getInt(5))
            assertEquals("", cursor.getString(6))
        }
    }
}
