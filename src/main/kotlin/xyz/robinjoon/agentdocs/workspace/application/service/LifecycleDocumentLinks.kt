package xyz.robinjoon.agentdocs.workspace.application.service

import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleAssignmentView
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleAttachDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleConflictException
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleMoveDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleSelection
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleWriteResult
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleAssignmentStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleRepository
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment

internal class LifecycleDocumentLinks(
    private val definitions: LifecycleRepository,
    private val assignments: LifecycleAssignmentStore,
    private val documents: DocumentRepository,
    private val permissions: LifecycleAccess,
    private val writes: LifecycleWrites,
) {
    fun read(
        access: Access,
        id: DocumentId,
    ): LifecycleAssignmentView? {
        val head = documents.findHead(id)?.takeIf { access.sees(it.spaceId) } ?: throw DocumentNotFoundException(id)
        val assignment = assignments.find(head.id) ?: return null
        val definition = definitions.find(assignment.definitionId) ?: return null
        if (definition.spaceId?.let(access::sees) == false) return null
        return LifecycleAssignmentView(assignment, definition)
    }

    fun attach(
        context: WriteContext,
        id: DocumentId,
        draft: LifecycleAttachDraft,
    ): LifecycleAssignment {
        requireEditableHead(context.access, id)
        val operation = LifecycleOperation("lifecycle.attach", lifecycleFingerprint(listOf(id.value, draft)))
        replay(context, id, operation)?.let { return it }
        val document = permissions.editable(context.access, id)
        val current = assignments.find(id)
        val locked = permissions.lockDefinitions(setOfNotNull(current?.definitionId, draft.definitionId))
        val definition = permissions.inSpace(locked[draft.definitionId], document.spaceId, draft.definitionId)
        definition.requireCustom()
        definition.checkVersion(draft.definitionVersion)
        definition.requireState(draft.stateId)
        if (document.version != draft.documentVersion) throw LifecycleConflictException("document version has changed")
        val visibleVersion = current?.takeIf { locked[it.definitionId]?.spaceId?.let(context.access::sees) ?: true }?.version
        if (visibleVersion != draft.assignmentVersion) throw changed()
        val next = current?.change(definition.id, draft.stateId) ?: LifecycleAssignment(definition.id, draft.stateId, 1)
        if (next != current) assignments.save(id, next)
        return writes.remember(context, operation, id.value, LifecycleWriteResult.Assignment(next)).value
    }

    fun move(
        context: WriteContext,
        id: DocumentId,
        draft: LifecycleMoveDraft,
    ): LifecycleAssignment {
        requireEditableHead(context.access, id)
        val operation = LifecycleOperation("lifecycle.move", lifecycleFingerprint(listOf(id.value, draft)))
        replay(context, id, operation)?.let { return it }
        permissions.editable(context.access, id)
        val current = movingAssignment(id, draft)
        val definition = permissions.visible(definitions.lock(current.definitionId), context.access, current.definitionId)
        definition.checkVersion(draft.definitionVersion)
        definition.requireState(draft.stateId)
        val next = current.change(current.definitionId, draft.stateId)
        if (next != current) assignments.save(id, next)
        return writes.remember(context, operation, id.value, LifecycleWriteResult.Assignment(next)).value
    }

    fun attachNew(
        context: WriteContext,
        document: Document,
        selection: LifecycleSelection,
    ): LifecycleAssignment {
        Permissions.require(context.access, document.spaceId, Permission.EDIT, "creating a document with a lifecycle")
        val definition = permissions.inSpace(definitions.lock(selection.definitionId), document.spaceId, selection.definitionId)
        definition.requireCustom()
        definition.checkVersion(selection.version)
        if (document.isTrashed || assignments.find(document.id) != null) throw changed()
        val assignment = LifecycleAssignment(definition.id, definition.startStateId, 1)
        assignments.save(document.id, assignment)
        return assignment
    }

    private fun requireEditableHead(
        access: Access,
        id: DocumentId,
    ) {
        val head = documents.findHead(id)?.takeIf { access.sees(it.spaceId) && !it.isTrashed } ?: throw DocumentNotFoundException(id)
        Permissions.require(access, head.spaceId, Permission.EDIT, "changing a document's lifecycle")
    }

    private fun replay(
        context: WriteContext,
        id: DocumentId,
        operation: LifecycleOperation,
    ): LifecycleAssignment? {
        val result = writes.replay(context, operation.kind, operation.fingerprint) ?: return null
        permissions.editable(context.access, id)
        val assignment = (result as LifecycleWriteResult.Assignment).value
        permissions.visible(definitions.find(assignment.definitionId), context.access, assignment.definitionId)
        return assignment
    }

    private fun movingAssignment(
        id: DocumentId,
        draft: LifecycleMoveDraft,
    ): LifecycleAssignment =
        assignments.find(id)?.takeIf {
            it.definitionId == draft.definitionId && it.stateId == draft.expectedStateId && it.version == draft.version
        } ?: throw changed()

    private fun changed(): LifecycleConflictException = LifecycleConflictException("document lifecycle assignment has changed")
}
