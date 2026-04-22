package ru.whstock.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "documents",
    indices = [
        Index("type"),
        Index(value = ["type", "status"]),
        Index("syncStatus")
    ]
)
data class DocumentEntity(
    @PrimaryKey val id: String,
    val type: String,
    val name: String,
    val status: String,
    val createdAt: Long,
    val closedAt: Long?,
    val docWarehouse: String,
    val syncStatus: String,
    val sentAt: Long?,
    val notes: String = "",
    val responsible: String = "",
    /** GUID документа в 1С УНФ, возвращённый middleware после успешной проводки. */
    val oneCRef: String? = null
)
