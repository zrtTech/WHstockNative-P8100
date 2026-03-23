package ru.whstock.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "outbox")
data class OutboxEntity(
    @PrimaryKey val docId: String,
    val docType: String,
    val attempts: Int,
    val lastError: String?,
    val addedAt: Long,
    val lastAttemptAt: Long?
)
