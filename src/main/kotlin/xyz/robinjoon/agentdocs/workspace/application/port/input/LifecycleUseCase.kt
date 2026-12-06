package xyz.robinjoon.agentdocs.workspace.application.port.input

import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleAssignmentView
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleAttachDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleBoard
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleDefinitionDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleMoveDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalImpact
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalResult
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleSelection
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import java.util.UUID

interface LifecycleUseCase {
    fun list(
        access: Access,
        space: SpaceSlug,
    ): List<LifecycleDefinition>

    fun listAttachable(
        access: Access,
        space: SpaceSlug,
    ): List<LifecycleDefinition>

    fun read(
        access: Access,
        space: SpaceSlug,
        definitionId: UUID,
    ): LifecycleDefinition

    fun save(
        context: WriteContext,
        space: SpaceSlug,
        draft: LifecycleDefinitionDraft,
    ): LifecycleDefinition

    fun board(
        access: Access,
        space: SpaceSlug,
        definitionId: UUID,
    ): LifecycleBoard

    fun getAssignment(
        access: Access,
        id: DocumentId,
    ): LifecycleAssignmentView?

    fun attach(
        context: WriteContext,
        id: DocumentId,
        draft: LifecycleAttachDraft,
    ): LifecycleAssignment

    fun move(
        context: WriteContext,
        id: DocumentId,
        draft: LifecycleMoveDraft,
    ): LifecycleAssignment

    fun removalImpact(
        access: Access,
        space: SpaceSlug,
        definition: LifecycleSelection,
        stateId: UUID,
    ): LifecycleRemovalImpact

    fun remove(
        context: WriteContext,
        space: SpaceSlug,
        definitionId: UUID,
        draft: LifecycleRemovalDraft,
    ): LifecycleRemovalResult

    // The document has been inserted by its creation transaction and is still invisible to other transactions.
    fun attachNew(
        context: WriteContext,
        document: Document,
        selection: LifecycleSelection,
    ): LifecycleAssignment
}

class LifecycleNotFoundException(
    reference: UUID,
) : RuntimeException("lifecycle definition not found: $reference")
