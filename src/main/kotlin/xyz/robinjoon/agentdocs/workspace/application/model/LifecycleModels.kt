package xyz.robinjoon.agentdocs.workspace.application.model

import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleState
import java.util.UUID

data class LifecycleDefinitionDraft(
    val id: UUID?,
    val version: Int?,
    val name: String,
    val startStateId: UUID,
    val states: List<LifecycleState>,
    val scope: LibraryScope? = null,
)

data class LifecycleSelection(
    val definitionId: UUID,
    val version: Int,
)

data class LifecycleAttachDraft(
    val definitionId: UUID,
    val definitionVersion: Int,
    val stateId: UUID,
    val documentVersion: Int,
    val assignmentVersion: Int? = null,
)

data class LifecycleMoveDraft(
    val definitionId: UUID,
    val definitionVersion: Int,
    val expectedStateId: UUID,
    val stateId: UUID,
    val version: Int,
)

data class LifecycleRemovalDraft(
    val stateId: UUID,
    val version: Int,
    val destinationStateId: UUID?,
    val expectedAffectedCount: Int? = null,
    val impactToken: String,
)

data class LifecycleBoard(
    val definition: LifecycleDefinition,
    val cards: List<LifecycleCard>,
)

data class LifecycleAssignmentView(
    val assignment: LifecycleAssignment,
    val definition: LifecycleDefinition,
)

data class LifecycleCard(
    val id: DocumentId,
    val title: String,
    val stateId: UUID,
    val version: Int,
    val editable: Boolean = false,
    val excerpt: String? = null,
)

data class LifecycleRemovalImpact(
    val affectedCount: Int,
    val destinations: List<LifecycleState>,
    val impactToken: String,
)

data class LifecycleRemovalResult(
    val definition: LifecycleDefinition,
    val movedCount: Int,
)

class LifecycleConflictException(
    message: String,
) : RuntimeException(message)
