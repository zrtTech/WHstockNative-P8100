package ru.whstock.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "document_audit",
    indices = [
        Index("docId"),
        Index(value = ["docId", "createdAt"])
    ]
)
data class DocumentAuditEntity(
    @PrimaryKey val id: String,
    val docId: String,
    val action: String,
    val employeeId: String,
    val employeeName: String,
    val createdAt: Long,
    val payloadJson: String = ""
)
