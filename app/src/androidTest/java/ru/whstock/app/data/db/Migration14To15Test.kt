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
class Migration14To15Test {
    private lateinit var helper: SupportSQLiteOpenHelper
    private lateinit var db: SupportSQLiteDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val callback = object : SupportSQLiteOpenHelper.Callback(14) {
            override fun onCreate(db: SupportSQLiteDatabase) = Unit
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
    fun migration_backfills_pending_edit_operation_fields_without_data_loss() {
        db.execSQL(
            """
            CREATE TABLE pending_product_edits (
                articul TEXT NOT NULL PRIMARY KEY,
                baselineJson TEXT NOT NULL,
                currentJson TEXT NOT NULL,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO pending_product_edits (articul, baselineJson, currentJson, timestamp)
            VALUES ('LP001', '{"old":true}', '{"new":true}', 1700000000000)
            """.trimIndent()
        )

        Migrations.MIGRATION_14_15.migrate(db)

        db.query(
            """
            SELECT articul, baselineJson, currentJson, timestamp, editId, documentsCreated
            FROM pending_product_edits
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("LP001", cursor.getString(0))
            assertEquals("""{"old":true}""", cursor.getString(1))
            assertEquals("""{"new":true}""", cursor.getString(2))
            assertEquals(1700000000000, cursor.getLong(3))
            assertTrue(cursor.getString(4).isNotBlank())
            assertEquals(0, cursor.getInt(5))
        }
    }
}
