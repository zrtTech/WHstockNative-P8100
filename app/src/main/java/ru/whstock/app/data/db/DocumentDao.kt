package ru.whstock.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents WHERE type = :type ORDER BY CASE WHEN status = 'ACTIVE' THEN 0 ELSE 1 END, createdAt DESC")
    fun observeDocuments(type: String): Flow<List<DocumentEntity>>

    @Transaction
    @Query("SELECT * FROM documents WHERE id = :id LIMIT 1")
    fun observeDocument(id: String): Flow<DocumentWithItems?>

    @Query("SELECT * FROM documents WHERE id = :id LIMIT 1")
    fun observeDocumentEntity(id: String): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :id LIMIT 1")
    suspend fun getDocument(id: String): DocumentEntity?

    @Transaction
    @Query("SELECT * FROM documents WHERE id = :id LIMIT 1")
    suspend fun getDocumentWithItems(id: String): DocumentWithItems?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDocument(entity: DocumentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDocuments(entities: List<DocumentEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItem(entity: DocumentItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItems(items: List<DocumentItemEntity>)

    @Delete
    suspend fun deleteItem(entity: DocumentItemEntity)

    @Query("DELETE FROM document_items WHERE id = :itemId")
    suspend fun deleteItemById(itemId: String)

    @Query("DELETE FROM documents WHERE id = :docId")
    suspend fun deleteDocumentById(docId: String)

    @Query("SELECT * FROM document_items WHERE documentId = :docId ORDER BY ts DESC")
    suspend fun getItems(docId: String): List<DocumentItemEntity>

    @Query("SELECT * FROM document_items WHERE documentId = :docId ORDER BY ts DESC")
    fun observeItems(docId: String): Flow<List<DocumentItemEntity>>

    @Query("SELECT * FROM documents ORDER BY createdAt DESC")
    suspend fun getAllDocuments(): List<DocumentEntity>

    @Query("SELECT * FROM document_items ORDER BY ts DESC")
    suspend fun getAllItems(): List<DocumentItemEntity>

    @Query("SELECT * FROM document_items ORDER BY ts DESC")
    fun observeAllItems(): Flow<List<DocumentItemEntity>>

    @Query("DELETE FROM document_items WHERE documentId = :docId")
    suspend fun clearItems(docId: String)

    @Query("DELETE FROM document_items")
    suspend fun clearAllItems()

    @Query("DELETE FROM documents")
    suspend fun clearAllDocuments()

    /** Количество активных документов указанного типа (для badge на нижней навигации) */
    @Query("SELECT COUNT(*) FROM documents WHERE type = :type AND status = 'ACTIVE'")
    fun observeActiveCount(type: String): Flow<Int>
}
