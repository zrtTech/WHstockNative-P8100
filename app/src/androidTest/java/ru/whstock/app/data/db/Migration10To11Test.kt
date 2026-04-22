package ru.whstock.app.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented test for [Migrations.MIGRATION_10_11].
 *
 * Зачем: миграция добавляет колонку `idempotencyKey` в outbox. Это критичная защита от
 * дублей при повторных POST в 1С — если миграция не отработает на устройстве с v10
 * (например, версия после WRITEOFF/STOCKIN), приложение упадёт при чтении outbox.
 *
 * Поскольку схемы Room не экспортируются (`exportSchema = false`), стандартный
 * `MigrationTestHelper` неприменим. Создаём v10-выглядящую таблицу outbox вручную через
 * `SupportSQLiteOpenHelper` (in-memory), вставляем тестовую строку, прогоняем миграцию
 * и проверяем что:
 *   1) колонка `idempotencyKey` появилась;
 *   2) тип TEXT NOT NULL DEFAULT '';
 *   3) существующая строка не потерялась и получила пустой ключ
 *      (на стороне SyncRepository пустой ключ → fallback `doc:<id>:<addedAt>`).
 */
@RunWith(AndroidJUnit4::class)
class Migration10To11Test {

    private lateinit var helper: SupportSQLiteOpenHelper
    private lateinit var db: SupportSQLiteDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val callback = object : SupportSQLiteOpenHelper.Callback(10) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                // Воспроизводим схему outbox версии 10 (как создаёт MIGRATION_6_7).
                db.execSQL(
                    """
                    CREATE TABLE outbox (
                        docId TEXT NOT NULL,
                        docType TEXT NOT NULL,
                        attempts INTEGER NOT NULL,
                        lastError TEXT,
                        addedAt INTEGER NOT NULL,
                        lastAttemptAt INTEGER,
                        PRIMARY KEY(docId)
                    )
                    """.trimIndent()
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                // not used in this test
            }
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null) // null → in-memory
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
    fun migration_adds_idempotencyKey_column_with_empty_default() {
        // Существующая строка outbox v10 — без idempotencyKey.
        db.execSQL(
            "INSERT INTO outbox (docId, docType, attempts, lastError, addedAt, lastAttemptAt) " +
                "VALUES ('doc-legacy', 'RECEIVE_STOCKIN', 2, 'HTTP 500', 1700000000000, 1700000001000)"
        )

        Migrations.MIGRATION_10_11.migrate(db)

        // 1) Колонка появилась
        val columns = mutableMapOf<String, ColumnInfo>()
        db.query("PRAGMA table_info(outbox)").use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            val typeIdx = cursor.getColumnIndex("type")
            val notNullIdx = cursor.getColumnIndex("notnull")
            val defaultIdx = cursor.getColumnIndex("dflt_value")
            while (cursor.moveToNext()) {
                columns[cursor.getString(nameIdx)] = ColumnInfo(
                    type = cursor.getString(typeIdx),
                    notNull = cursor.getInt(notNullIdx) == 1,
                    default = cursor.getString(defaultIdx)
                )
            }
        }

        val info = columns["idempotencyKey"]
        assertNotNull("idempotencyKey column must exist after migration", info)
        assertEquals("TEXT", info!!.type)
        assertTrue("idempotencyKey must be NOT NULL", info.notNull)
        assertEquals("''", info.default)

        // 2) Существующая строка не потерялась, новая колонка = ''
        db.query("SELECT docId, idempotencyKey FROM outbox WHERE docId = 'doc-legacy'").use { cursor ->
            assertTrue("legacy row must survive migration", cursor.moveToFirst())
            assertEquals("doc-legacy", cursor.getString(0))
            assertEquals("", cursor.getString(1))
        }
    }

    @Test
    fun migration_on_empty_outbox_does_not_fail() {
        // Пустая outbox — миграция должна отработать без ошибок.
        Migrations.MIGRATION_10_11.migrate(db)

        db.query("SELECT COUNT(*) FROM outbox").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration_preserves_all_existing_columns() {
        Migrations.MIGRATION_10_11.migrate(db)

        val columns = mutableSetOf<String>()
        db.query("PRAGMA table_info(outbox)").use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                columns.add(cursor.getString(nameIdx))
            }
        }
        // v10 columns must all still be present
        assertTrue(columns.containsAll(listOf(
            "docId", "docType", "attempts", "lastError", "addedAt", "lastAttemptAt"
        )))
        assertTrue("new column added", columns.contains("idempotencyKey"))
    }

    private data class ColumnInfo(val type: String, val notNull: Boolean, val default: String?)
}
