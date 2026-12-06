package xyz.robinjoon.agentdocs.workspace.application.service

import xyz.robinjoon.agentdocs.workspace.application.model.DocumentHead
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleConflictException
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalImpact
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleWriteResult
import xyz.robinjoon.agentdocs.workspace.application.port.input.PermissionDeniedException
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleAssignmentStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleRepository
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.InvalidLifecycleException
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import java.util.UUID

internal class LifecycleRemoval(
    private val definitions: LifecycleRepository,
    private val assignments: LifecycleAssignmentStore,
    private val documents: DocumentRepository,
) {
    fun impact(
        access: Access,
        definition: LifecycleDefinition,
        stateId: UUID,
    ): LifecycleRemovalImpact {
        definition.requireCustom()
        definition.requireState(stateId)
        val targets = targets(access, definition.id, stateId, lock = false)
        return LifecycleRemovalImpact(
            targets.size,
            definition.states.filter { it.id != stateId },
            token(definition, stateId, targets),
        )
    }

    fun remove(
        access: Access,
        definition: LifecycleDefinition,
        draft: LifecycleRemovalDraft,
    ): LifecycleWriteResult.Definition {
        val targets = targets(access, definition.id, draft.stateId, lock = true)
        requireSameTargets(definition, draft, targets)
        val destination = draft.destinationStateId
        if (targets.isNotEmpty() && destination == null) throw InvalidLifecycleException("choose one destination state")
        val next = definition.remove(draft.stateId, destination)
        if (destination != null) {
            targets.forEach { (id, target) ->
                assignments.save(id, target.assignment.change(definition.id, destination))
            }
        }
        definitions.update(next)
        return LifecycleWriteResult.Definition(next, targets.keys.toList())
    }

    fun requireReplayAccess(
        access: Access,
        affectedDocuments: List<DocumentId>,
    ) {
        editableHeads(access, affectedDocuments)
    }

    private fun targets(
        access: Access,
        definitionId: UUID,
        stateId: UUID,
        lock: Boolean,
    ): Map<DocumentId, LifecycleRemovalTarget> {
        val affected = assignments.list(definitionId, stateId)
        val ids = affected.keys.sortedBy(DocumentId::value)
        val heads = editableHeads(access, ids)
        if (!lock) return heads.associate { it.id to LifecycleRemovalTarget(affected.getValue(it.id), it.version) }
        return ids.associateWith { id ->
            LifecycleRemovalTarget(affected.getValue(id), lockVersion(access, id))
        }
    }

    // A busy document means the caller must recheck the impact. Never wait on another write's hierarchy locks.
    private fun lockVersion(
        access: Access,
        id: DocumentId,
    ): Int {
        val document = documents.lockIfFree(id) ?: throw LifecycleConflictException("lifecycle removal needs a fresh impact check")
        if (!access.allows(document.spaceId, Permission.EDIT)) throw unavailable()
        return document.version
    }

    private fun editableHeads(
        access: Access,
        ids: List<DocumentId>,
    ): List<DocumentHead> {
        if (ids.isEmpty()) return emptyList()
        val heads = documents.findHeads(ids)
        if (heads.size != ids.size || heads.any { !access.allows(it.spaceId, Permission.EDIT) }) throw unavailable()
        return heads
    }

    private fun requireSameTargets(
        definition: LifecycleDefinition,
        draft: LifecycleRemovalDraft,
        targets: Map<DocumentId, LifecycleRemovalTarget>,
    ) {
        val recordedCount = draft.expectedAffectedCount
        val matchCount = recordedCount == null || targets.size == recordedCount
        val matchTargets = draft.impactToken == token(definition, draft.stateId, targets)
        if (!matchCount || !matchTargets) throw LifecycleConflictException("lifecycle removal needs a fresh impact check")
    }

    private fun token(
        definition: LifecycleDefinition,
        stateId: UUID,
        targets: Map<DocumentId, LifecycleRemovalTarget>,
    ): String =
        lifecycleFingerprint(
            listOf(definition.id, definition.version, stateId) +
                targets.entries.sortedBy { it.key.value }.flatMap { (id, target) ->
                    listOf(id.value, target.assignment.version, target.documentVersion)
                },
        )

    private fun unavailable(): PermissionDeniedException = PermissionDeniedException(Permission.EDIT, "removing a lifecycle state")
}

private data class LifecycleRemovalTarget(
    val assignment: LifecycleAssignment,
    val documentVersion: Int,
)
