package ru.whstock.app.domain.model

data class DocumentAuditRecord(
    val id: String,
    val docId: String,
    val action: String,
    val employeeId: String,
    val employeeName: String,
    val createdAt: Long,
    val payloadJson: String
)
