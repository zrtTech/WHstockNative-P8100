package ru.whstock.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: AppLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<AppLogEntity>)

    @Query("SELECT * FROM app_logs ORDER BY timestamp DESC LIMIT 300")
    fun observeLogs(): Flow<List<AppLogEntity>>

    @Query("SELECT * FROM app_logs ORDER BY timestamp DESC LIMIT 300")
    suspend fun getAll(): List<AppLogEntity>

    @Query(
        """
        DELETE FROM app_logs
        WHERE id NOT IN (
            SELECT id FROM app_logs ORDER BY timestamp DESC, id DESC LIMIT :keepLatest
        )
        """
    )
    suspend fun trimToLatest(keepLatest: Int)

    @Query("DELETE FROM app_logs")
    suspend fun clear()
}
