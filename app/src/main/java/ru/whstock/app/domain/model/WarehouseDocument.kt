package ru.whstock.app.domain.model

data class WarehouseDocument(
    val id: String,
    val type: DocumentType,
    val name: String,
    val status: DocumentStatus = DocumentStatus.ACTIVE,
    val createdAt: Long,
    val closedAt: Long? = null,
    val docWarehouse: String = "",
    val syncState: SyncState = SyncState.NONE,
    val sentAt: Long? = null,
    val items: List<DocumentItem> = emptyList()
)
