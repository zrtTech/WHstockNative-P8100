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
class Migration13To14Test {
    private lateinit var helper: SupportSQLiteOpenHelper
    private lateinit var db: SupportSQLiteDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val callback = object : SupportSQLiteOpenHelper.Callback(13) {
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
    fun migration_creates_persistent_ui_state_tables() {
        Migrations.MIGRATION_13_14.migrate(db)

        db.execSQL(
            """
            INSERT INTO a4_buffer_items (art, position, priceRub, totalMeters, updatedAt)
            VALUES ('LP001', 0, 4590.0, 10.7, 1700000000000)
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO pending_product_edits (articul, baselineJson, currentJson, timestamp)
            VALUES ('LP001', '{}', '{}', 1700000000000)
            """.trimIndent()
        )

        db.query("SELECT art, position, priceRub, totalMeters FROM a4_buffer_items").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("LP001", cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
            assertEquals(4590.0, cursor.getDouble(2), 0.001)
            assertEquals(10.7, cursor.getDouble(3), 0.001)
        }
        db.query("SELECT articul FROM pending_product_edits").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("LP001", cursor.getString(0))
        }
    }
}
