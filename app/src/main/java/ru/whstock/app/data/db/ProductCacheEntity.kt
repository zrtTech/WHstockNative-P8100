package ru.whstock.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "product_cache")
data class ProductCacheEntity(
    @PrimaryKey val cacheKey: String,
    val uid: String,
    val articul: String,
    val name: String,
    val namePrint: String,
    val fullName: String,
    val priceRub: Double,
    val priceUe: Double = 0.0,
    val width: String,
    val composition: String,
    val brand: String,
    val density: String,
    val qty: Double,
    val ean13: String,
    val imagesJson: String,
    val stockRowsJson: String,
    val characteristicsJson: String,
    val cachedAt: Long
)
