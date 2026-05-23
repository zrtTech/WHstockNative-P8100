package ru.whstock.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "a4_buffer_items",
    indices = [Index(value = ["position"])]
)
data class A4BufferEntity(
    @PrimaryKey val art: String,
    val position: Int,
    val priceRub: Double,
    val totalMeters: Double,
    val updatedAt: Long
)
