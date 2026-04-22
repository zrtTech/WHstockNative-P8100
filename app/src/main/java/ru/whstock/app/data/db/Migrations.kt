package ru.whstock.app.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Room database migrations.
 * Add new migrations here when the DB schema changes.
 * NEVER use fallbackToDestructiveMigration() in production — it erases all user data.
 *
 * How to add a migration:
 *   val MIGRATION_X_Y = object : Migration(X, Y) {
 *       override fun migrate(db: SupportSQLiteDatabase) {
 *           db.execSQL("ALTER TABLE documents ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
 *       }
 *   }
 * Then register it in AppContainer: .addMigrations(MIGRATION_X_Y)
 */
object Migrations {
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE documents ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE documents ADD COLUMN responsible TEXT NOT NULL DEFAULT ''")
        }
    }

    /**
     * Migration 2 → 3:
     * 1. Change document_items.meters from TEXT to REAL (SQLite can't ALTER COLUMN, so recreate).
     * 2. Add composite indexes on documents(type), documents(type, status), documents(syncStatus).
     *    Note: the index on document_items(documentId) existed before and is recreated.
     */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Recreate document_items with meters as REAL
            db.execSQL("""
                CREATE TABLE document_items_new (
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
                    PRIMARY KEY(id),
                    FOREIGN KEY(documentId) REFERENCES documents(id) ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("""
                INSERT INTO document_items_new
                SELECT id, documentId, art, uid, charUid, charName, ts,
                       namePrint, fullName, width, density, brand, composition,
                       imagesJson, cutsJson, fromWarehouse, fromCell, toWarehouse, toCell,
                       warehouse, cell,
                       CAST(COALESCE(NULLIF(TRIM(meters), ''), '0') AS REAL),
                       newPrice, oldPrice
                FROM document_items
            """.trimIndent())
            db.execSQL("DROP TABLE document_items")
            db.execSQL("ALTER TABLE document_items_new RENAME TO document_items")
            // Restore FK index
            db.execSQL("CREATE INDEX index_document_items_documentId ON document_items(documentId)")
            // New composite indexes on documents
            db.execSQL("CREATE INDEX IF NOT EXISTS index_documents_type ON documents(type)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_documents_type_status ON documents(type, status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_documents_syncStatus ON documents(syncStatus)")
        }
    }

    /**
     * Migration 3 → 4: no schema changes.
     * Bumping version forces Room to re-write the identity hash with the correct
     * value for the current compiled entities (indexes on documents table).
     * Needed because the v3 hash stored in room_master_table doesn't match
     * the compiled entity hash after @Index annotations were added to DocumentEntity.
     */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // No schema changes — hash correction only.
            // Ensure all expected indexes exist (idempotent safety net).
            db.execSQL("CREATE INDEX IF NOT EXISTS index_documents_type ON documents(type)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_documents_type_status ON documents(type, status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_documents_syncStatus ON documents(syncStatus)")
        }
    }

    /**
     * Migration 4 → 5: safety patch for databases that skipped MIGRATION_1_2.
     *
     * Some devices have a version-2 database where notes/responsible were never
     * added (e.g., created via destructive fallback before MIGRATION_1_2 existed).
     * SQLite doesn't support "ALTER TABLE ADD COLUMN IF NOT EXISTS" on Android 6–9,
     * so we try each ALTER and silently ignore the error if the column already exists.
     */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // notes column — safe add (ignored if already present)
            try {
                db.execSQL("ALTER TABLE documents ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
            } catch (_: Exception) {}
            // responsible column — safe add (ignored if already present)
            try {
                db.execSQL("ALTER TABLE documents ADD COLUMN responsible TEXT NOT NULL DEFAULT ''")
            } catch (_: Exception) {}
        }
    }

    /**
     * Migration 5 → 6: safety patch for databases where document_items.meters is still TEXT.
     *
     * MIGRATION_2_3 was supposed to recreate document_items with meters REAL,
     * but some devices skipped it or had it rolled back. This migration performs
     * the same recreation unconditionally — it is safe to run even if meters is
     * already REAL because SQLite CAST('12.5' AS REAL) = 12.5 and CAST(12.5 AS REAL) = 12.5.
     */
    val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS document_items_new (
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
                    PRIMARY KEY(id),
                    FOREIGN KEY(documentId) REFERENCES documents(id) ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("""
                INSERT INTO document_items_new
                SELECT id, documentId, art, uid, charUid, charName, ts,
                       namePrint, fullName, width, density, brand, composition,
                       imagesJson, cutsJson, fromWarehouse, fromCell, toWarehouse, toCell,
                       warehouse, cell,
                       CAST(COALESCE(NULLIF(TRIM(meters), ''), '0') AS REAL),
                       newPrice, oldPrice
                FROM document_items
            """.trimIndent())
            db.execSQL("DROP TABLE document_items")
            db.execSQL("ALTER TABLE document_items_new RENAME TO document_items")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_document_items_documentId ON document_items(documentId)")
        }
    }

    /**
     * Migration 6 → 7: outbox table has extra columns (operationId, state) from a
     * different code branch. Recreate outbox with only the columns OutboxEntity defines.
     * Pending sync entries are preserved (docId, docType, attempts, lastError, addedAt,
     * lastAttemptAt); the extra columns are simply dropped.
     */
    val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE outbox_new (
                    docId TEXT NOT NULL,
                    docType TEXT NOT NULL,
                    attempts INTEGER NOT NULL,
                    lastError TEXT,
                    addedAt INTEGER NOT NULL,
                    lastAttemptAt INTEGER,
                    PRIMARY KEY(docId)
                )
            """.trimIndent())
            db.execSQL("""
                INSERT INTO outbox_new (docId, docType, attempts, lastError, addedAt, lastAttemptAt)
                SELECT docId, docType, attempts, lastError, addedAt, lastAttemptAt
                FROM outbox
            """.trimIndent())
            db.execSQL("DROP TABLE outbox")
            db.execSQL("ALTER TABLE outbox_new RENAME TO outbox")
        }
    }

    /**
     * Migration 7 → 8: добавляем oneCRef — GUID документа в 1С УНФ.
     * Поле NULL означает: документ ещё не проведён в 1С (или сервер не вернул Ref).
     * Заполняется при успешной синхронизации из тела ответа middleware.
     */
    val MIGRATION_7_8 = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE documents ADD COLUMN oneCRef TEXT")
        }
    }

    /**
     * Migration 8 → 9: add local audit trail for document actions.
     */
    val MIGRATION_8_9 = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS document_audit (
                    id TEXT NOT NULL,
                    docId TEXT NOT NULL,
                    action TEXT NOT NULL,
                    employeeId TEXT NOT NULL,
                    employeeName TEXT NOT NULL,
                    createdAt INTEGER NOT NULL,
                    payloadJson TEXT NOT NULL,
                    PRIMARY KEY(id)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_document_audit_docId ON document_audit(docId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_document_audit_docId_createdAt ON document_audit(docId, createdAt)")
        }
    }

    /**
     * Migration 9 → 10: PRICE line currency snapshots (fixed at save time, not from settings at sync).
     */
    val MIGRATION_9_10 = object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE document_items ADD COLUMN priceDocCurrency TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE document_items ADD COLUMN priceFxRate TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE document_items ADD COLUMN priceRubSnapshot TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE document_items ADD COLUMN priceUeSnapshot TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE document_items ADD COLUMN priceOldRubSnapshot TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE document_items ADD COLUMN priceOldUeSnapshot TEXT NOT NULL DEFAULT ''")
        }
    }

    /**
     * Migration 10 → 11: add `idempotencyKey` to outbox.
     *
     * Существующие строки получают пустой ключ. На стороне клиента (SyncRepository)
     * пустое значение распознаётся и заменяется на fallback `doc:<docId>:<addedAt>` —
     * это сохраняет идемпотентность даже для документов, застрявших в очереди до
     * обновления приложения. Новые документы получают UUID сразу при постановке
     * в очередь (см. DocumentRepository.closeAndQueueSync / queueSync).
     */
    val MIGRATION_10_11 = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE outbox ADD COLUMN idempotencyKey TEXT NOT NULL DEFAULT ''")
        }
    }

    val ALL = arrayOf<Migration>(
        MIGRATION_1_2,
        MIGRATION_2_3,
        MIGRATION_3_4,
        MIGRATION_4_5,
        MIGRATION_5_6,
        MIGRATION_6_7,
        MIGRATION_7_8,
        MIGRATION_8_9,
        MIGRATION_9_10,
        MIGRATION_10_11
    )
}
