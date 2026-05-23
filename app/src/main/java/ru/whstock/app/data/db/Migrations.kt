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

    /**
     * Migration 11 → 12: add priceUe column to product_cache.
     * Existing rows default to 0.0 (no UE price known yet).
     */
    val MIGRATION_11_12 = object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE product_cache ADD COLUMN priceUe REAL NOT NULL DEFAULT 0.0")
        }
    }

    /**
     * Migration 12 -> 13: structured outbox error diagnostics.
     *
     * Existing `lastError` strings are preserved and copied into `lastErrorDetails`.
     * New fields let the UI and export distinguish network / middleware / 1C /
     * validation failures without parsing Russian human text.
     */
    val MIGRATION_12_13 = object : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE outbox ADD COLUMN lastErrorSource TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE outbox ADD COLUMN lastErrorSeverity TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE outbox ADD COLUMN lastErrorRetryable INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE outbox ADD COLUMN lastErrorHttpCode INTEGER")
            db.execSQL("ALTER TABLE outbox ADD COLUMN lastErrorCode TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE outbox ADD COLUMN lastErrorDetails TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE outbox ADD COLUMN lastCorrelationId TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE outbox ADD COLUMN lastPayloadJson TEXT NOT NULL DEFAULT ''")
            db.execSQL(
                """
                UPDATE outbox
                SET lastErrorSource = CASE WHEN lastError IS NULL OR lastError = '' THEN '' ELSE 'UNKNOWN' END,
                    lastErrorSeverity = CASE WHEN lastError IS NULL OR lastError = '' THEN '' ELSE 'ERROR' END,
                    lastErrorCode = CASE WHEN lastError IS NULL OR lastError = '' THEN '' ELSE 'LEGACY_ERROR' END,
                    lastErrorDetails = COALESCE(lastError, '')
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_lastAttemptAt ON outbox(lastAttemptAt)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_attempts ON outbox(attempts)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_lastErrorCode ON outbox(lastErrorCode)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_document_items_art ON document_items(art)")
        }
    }

    /**
     * Migration 13 -> 14: persist short-lived UI work queues.
     *
     * A4 label collection and manager accumulated edits used to live only in
     * MainViewModel memory. Persisting them prevents losing scanned work after
     * process death, device sleep, or app restart.
     */
    val MIGRATION_13_14 = object : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS a4_buffer_items (
                    art TEXT NOT NULL,
                    position INTEGER NOT NULL,
                    priceRub REAL NOT NULL,
                    totalMeters REAL NOT NULL,
                    updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(art)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_a4_buffer_items_position ON a4_buffer_items(position)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS pending_product_edits (
                    articul TEXT NOT NULL,
                    baselineJson TEXT NOT NULL,
                    currentJson TEXT NOT NULL,
                    timestamp INTEGER NOT NULL,
                    PRIMARY KEY(articul)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_pending_product_edits_timestamp ON pending_product_edits(timestamp)")
        }
    }

    /**
     * Migration 14 -> 15: idempotency for accumulated manager edits.
     *
     * `editId` — стабильный id правки (для трассируемости и идемпотентности).
     * `documentsCreated` — флаг, что документы остатков/цены уже созданы в outbox;
     * защищает от дублирования документов при повторной отправке очереди, если
     * сетевой push упал уже после создания документов.
     *
     * Существующие строки получают стабильный editId и documentsCreated = 0.
     */
    val MIGRATION_14_15 = object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE pending_product_edits ADD COLUMN editId TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE pending_product_edits ADD COLUMN documentsCreated INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE pending_product_edits SET editId = lower(hex(randomblob(16))) WHERE editId = ''")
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
        MIGRATION_10_11,
        MIGRATION_11_12,
        MIGRATION_12_13,
        MIGRATION_13_14,
        MIGRATION_14_15
    )
}
