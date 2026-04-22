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
    val notes: String = "",
    val responsible: String = "",
    val oneCRef: String? = null,
    val items: List<DocumentItem> = emptyList()
)

/** Убирает префикс с названием типа («Приёмка 12.04…» → «12.04…»), если он совпадает с [DocumentType.title]. */
fun stripLeadingDocumentTypeTitle(name: String, type: DocumentType): String {
    val trimmed = name.trim()
    val typeTitle = type.title
    if (!trimmed.startsWith(typeTitle)) return trimmed
    val after = trimmed.removePrefix(typeTitle).trimStart()
    if (after.isEmpty()) return trimmed
    val cleaned = after.removePrefix("-").removePrefix("•").removePrefix(":").trimStart()
    return cleaned.ifBlank { trimmed }
}

fun WarehouseDocument.editorHeaderTitle(): String = stripLeadingDocumentTypeTitle(name, type)
