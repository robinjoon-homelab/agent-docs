package xyz.robinjoon.agentdocs.workspace.application.port.output

import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import java.util.UUID

interface LifecycleAssignmentStore {
    fun find(document: DocumentId): LifecycleAssignment?

    fun list(
        definitionId: UUID,
        stateId: UUID? = null,
    ): Map<DocumentId, LifecycleAssignment>

    fun listInSpace(
        definitionId: UUID,
        spaceId: SpaceId,
    ): Map<DocumentId, LifecycleAssignment>

    fun save(
        document: DocumentId,
        assignment: LifecycleAssignment,
    )
}
