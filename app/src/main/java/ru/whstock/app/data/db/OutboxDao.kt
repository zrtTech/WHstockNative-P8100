package ru.whstock.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: OutboxEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<OutboxEntity>)

    @Query("SELECT * FROM outbox ORDER BY addedAt ASC")
    suspend fun getAll(): List<OutboxEntity>

    @Query("SELECT * FROM outbox ORDER BY addedAt ASC")
    fun observeAll(): Flow<List<OutboxEntity>>

    @Query("DELETE FROM outbox WHERE docId = :docId")
    suspend fun delete(docId: String)

    @Query("DELETE FROM outbox")
    suspend fun clear()
}
