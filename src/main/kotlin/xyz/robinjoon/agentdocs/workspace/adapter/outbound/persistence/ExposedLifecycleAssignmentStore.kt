package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.upsert
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleAssignmentStore
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import java.util.UUID

class ExposedLifecycleAssignmentStore : LifecycleAssignmentStore {
    override fun find(document: DocumentId): LifecycleAssignment? =
        LifecycleAssignmentsTable
            .selectAll()
            .where { LifecycleAssignmentsTable.documentId eq document.value }
            .singleOrNull()
            ?.let(::assignmentOf)

    override fun list(
        definitionId: UUID,
        stateId: UUID?,
    ): Map<DocumentId, LifecycleAssignment> {
        val query = LifecycleAssignmentsTable.selectAll().where { LifecycleAssignmentsTable.definitionId eq definitionId }
        if (stateId != null) query.andWhere { LifecycleAssignmentsTable.stateId eq stateId }
        return query.orderBy(LifecycleAssignmentsTable.documentId).associate {
            DocumentId(it[LifecycleAssignmentsTable.documentId]) to
                assignmentOf(it)
        }
    }

    override fun listInSpace(
        definitionId: UUID,
        spaceId: SpaceId,
    ): Map<DocumentId, LifecycleAssignment> =
        LifecycleAssignmentsTable
            .join(DocumentsTable, JoinType.INNER, LifecycleAssignmentsTable.documentId, DocumentsTable.id)
            .selectAll()
            .where { (LifecycleAssignmentsTable.definitionId eq definitionId) and (DocumentsTable.spaceId eq spaceId.value) }
            .orderBy(LifecycleAssignmentsTable.documentId)
            .associate { DocumentId(it[LifecycleAssignmentsTable.documentId]) to assignmentOf(it) }

    override fun save(
        document: DocumentId,
        assignment: LifecycleAssignment,
    ) {
        LifecycleAssignmentsTable.upsert(LifecycleAssignmentsTable.documentId) {
            it[documentId] = document.value
            it[definitionId] = assignment.definitionId
            it[stateId] = assignment.stateId
            it[version] = assignment.version
        }
    }

    private fun assignmentOf(row: ResultRow): LifecycleAssignment =
        LifecycleAssignment(
            row[LifecycleAssignmentsTable.definitionId],
            row[LifecycleAssignmentsTable.stateId],
            row[LifecycleAssignmentsTable.version],
        )
}
