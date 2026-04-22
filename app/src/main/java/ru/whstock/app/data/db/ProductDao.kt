package ru.whstock.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface ProductDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProductCacheEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<ProductCacheEntity>)

    @Query("SELECT * FROM product_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun getByKey(cacheKey: String): ProductCacheEntity?

    @Query("SELECT * FROM product_cache ORDER BY cachedAt DESC")
    suspend fun getAll(): List<ProductCacheEntity>

    @Query("DELETE FROM product_cache WHERE cachedAt < :expiryTime")
    suspend fun evictOlderThan(expiryTime: Long)

    @Query("DELETE FROM product_cache")
    suspend fun clear()
}
