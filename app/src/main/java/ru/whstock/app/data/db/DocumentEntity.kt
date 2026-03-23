package ru.whstock.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey val id: String,
    val type: String,
    val name: String,
    val status: String,
    val createdAt: Long,
    val closedAt: Long?,
    val docWarehouse: String,
    val syncStatus: String,
    val sentAt: Long?
)
