package ru.whstock.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentAuditDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DocumentAuditEntity)

    @Query("SELECT * FROM document_audit WHERE docId = :docId ORDER BY createdAt DESC")
    fun observeForDocument(docId: String): Flow<List<DocumentAuditEntity>>
}
