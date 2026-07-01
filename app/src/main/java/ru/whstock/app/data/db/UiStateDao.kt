package ru.whstock.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface UiStateDao {
    @Query("SELECT * FROM a4_buffer_items ORDER BY position ASC")
    fun observeA4Buffer(): Flow<List<A4BufferEntity>>

    @Query("SELECT * FROM pending_product_edits ORDER BY timestamp ASC")
    fun observePendingProductEdits(): Flow<List<PendingProductEditEntity>>

    @Query("SELECT * FROM pending_product_edits ORDER BY timestamp ASC")
    suspend fun getPendingProductEdits(): List<PendingProductEditEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertA4Items(items: List<A4BufferEntity>)

    @Query("DELETE FROM a4_buffer_items")
    suspend fun clearA4Buffer()

    @Transaction
    suspend fun replaceA4Buffer(items: List<A4BufferEntity>) {
        clearA4Buffer()
        if (items.isNotEmpty()) insertA4Items(items)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingProductEdit(item: PendingProductEditEntity)

    @Query("DELETE FROM pending_product_edits WHERE UPPER(articul) = UPPER(:legacyArticul)")
    suspend fun deleteLegacyPendingProductEdit(legacyArticul: String)

    @Query("DELETE FROM pending_product_edits WHERE editId = :editId")
    suspend fun deletePendingProductEditById(editId: String)

    @Query("DELETE FROM pending_product_edits")
    suspend fun clearPendingProductEdits()
}
