package ru.whstock.app.data.repo

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ru.whstock.app.data.db.DocumentAuditDao
import ru.whstock.app.data.model.toDomain
import ru.whstock.app.domain.model.DocumentAuditRecord

class DocumentAuditRepository(
    private val auditDao: DocumentAuditDao
) {
    fun observeByDocument(docId: String): Flow<List<DocumentAuditRecord>> =
        auditDao.observeForDocument(docId).map { list -> list.map { it.toDomain() } }
}
