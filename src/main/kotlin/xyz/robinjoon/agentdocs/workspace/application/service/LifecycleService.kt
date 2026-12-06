package xyz.robinjoon.agentdocs.workspace.application.service

import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleAssignmentView
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleAttachDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleBoard
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleCard
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleConflictException
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleDefinitionDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleMoveDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalImpact
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalResult
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleSelection
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleWriteResult
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.LifecycleUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleAssignmentStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleReplayStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.document.Paragraph
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.InvalidLifecycleException
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleState
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import java.util.UUID

@Transactional(readOnly = true)
class LifecycleService(
    private val definitions: LifecycleRepository,
    private val assignments: LifecycleAssignmentStore,
    private val documents: DocumentRepository,
    spaces: SpaceRepository,
    journal: WriteJournal,
    replays: LifecycleReplayStore,
) : LifecycleUseCase {
    private val permissions = LifecycleAccess(definitions, documents, spaces)
    private val writes = LifecycleWrites(journal, replays)
    private val removal = LifecycleRemoval(definitions, assignments, documents)
    private val links = LifecycleDocumentLinks(definitions, assignments, documents, permissions, writes)

    override fun list(
        access: Access,
        space: SpaceSlug,
    ): List<LifecycleDefinition> = definitions.list(permissions.space(access, space))

    override fun listAttachable(
        access: Access,
        space: SpaceSlug,
    ): List<LifecycleDefinition> = list(access, space).filterNot(LifecycleDefinition::builtIn)

    override fun read(
        access: Access,
        space: SpaceSlug,
        definitionId: UUID,
    ): LifecycleDefinition {
        val scope = permissions.space(access, space)
        return permissions.inSpace(definitions.find(definitionId), scope, definitionId)
    }

    @Transactional
    override fun save(
        context: WriteContext,
        space: SpaceSlug,
        draft: LifecycleDefinitionDraft,
    ): LifecycleDefinition {
        val spaceId = permissions.space(context.access, space)
        val original = draft.id?.let { permissions.inSpace(definitions.lock(it), spaceId, it) }
        original?.requireCustom()
        val scope = original?.scope ?: draft.scope ?: LibraryScope.SPACE
        Permissions.requireLibraryWrite(context.access, spaceId, scope)
        if (original != null && draft.scope != null && draft.scope != scope) {
            throw InvalidLifecycleException("lifecycle scope cannot change; save a copy")
        }
        val operation = LifecycleOperation("lifecycle.save", lifecycleSaveFingerprint(spaceId, draft, scope))
        replayDefinition(context, spaceId, operation)?.let { return it.value }
        val saved = if (original == null) addDefinition(scope.spaceId(spaceId), draft) else changeDefinition(original, draft)
        return writes.remember(context, operation, saved.id, LifecycleWriteResult.Definition(saved)).value
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun board(
        access: Access,
        space: SpaceSlug,
        definitionId: UUID,
    ): LifecycleBoard {
        val spaceId = permissions.space(access, space)
        val definition = permissions.inSpace(definitions.find(definitionId), spaceId, definitionId)
        val entries = assignments.listInSpace(definitionId, spaceId)
        val visible = documents.findHeads(entries.keys.toList()).filter { it.spaceId == spaceId && !it.isTrashed }
        val documentsById = documents.findByIds(visible.map { it.id }).associateBy(Document::id)
        val cards =
            visible.map { head ->
                val assignment = entries.getValue(head.id)
                val excerpt = documentsById[head.id]?.blocks?.firstNotNullOfOrNull(::paragraphExcerpt)
                LifecycleCard(
                    head.id,
                    head.header.title,
                    assignment.stateId,
                    assignment.version,
                    access.allows(head.spaceId, Permission.EDIT),
                    excerpt,
                )
            }
        return LifecycleBoard(definition, cards)
    }

    private fun paragraphExcerpt(block: Block): String? =
        (block as? Paragraph)
            ?.plainText()
            ?.trim()
            ?.takeIf(String::isNotBlank)
            ?.take(160)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getAssignment(
        access: Access,
        id: DocumentId,
    ): LifecycleAssignmentView? = links.read(access, id)

    @Transactional
    override fun attach(
        context: WriteContext,
        id: DocumentId,
        draft: LifecycleAttachDraft,
    ): LifecycleAssignment = links.attach(context, id, draft)

    @Transactional
    override fun move(
        context: WriteContext,
        id: DocumentId,
        draft: LifecycleMoveDraft,
    ): LifecycleAssignment = links.move(context, id, draft)

    @Transactional
    override fun attachNew(
        context: WriteContext,
        document: Document,
        selection: LifecycleSelection,
    ): LifecycleAssignment = links.attachNew(context, document, selection)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun removalImpact(
        access: Access,
        space: SpaceSlug,
        definition: LifecycleSelection,
        stateId: UUID,
    ): LifecycleRemovalImpact {
        val spaceId = permissions.space(access, space)
        val id = definition.definitionId
        val current = permissions.inSpace(definitions.find(id), spaceId, id)
        current.requireCustom()
        Permissions.requireLibraryWrite(access, spaceId, current.scope)
        current.checkVersion(definition.version)
        return removal.impact(access, current, stateId)
    }

    @Transactional
    override fun remove(
        context: WriteContext,
        space: SpaceSlug,
        definitionId: UUID,
        draft: LifecycleRemovalDraft,
    ): LifecycleRemovalResult {
        val spaceId = permissions.space(context.access, space)
        val definition = permissions.inSpace(definitions.lock(definitionId), spaceId, definitionId)
        definition.requireCustom()
        Permissions.requireLibraryWrite(context.access, spaceId, definition.scope)
        val operation = LifecycleOperation("lifecycle.remove", removalFingerprint(spaceId, definitionId, draft))
        replayDefinition(context, spaceId, operation)?.let { return it.removalResult() }
        definition.checkVersion(draft.version)
        definition.requireState(draft.stateId)
        val result = removal.remove(context.access, definition, draft)
        return writes.remember(context, operation, definitionId, result).removalResult()
    }

    private fun replayDefinition(
        context: WriteContext,
        spaceId: SpaceId,
        operation: LifecycleOperation,
    ): LifecycleWriteResult.Definition? {
        val record = writes.replay(context, operation.kind, operation.fingerprint) ?: return null
        val result = record as LifecycleWriteResult.Definition
        Permissions.requireLibraryWrite(context.access, spaceId, result.value.scope)
        removal.requireReplayAccess(context.access, result.affectedDocuments)
        return result
    }

    private fun LifecycleWriteResult.Definition.removalResult(): LifecycleRemovalResult =
        LifecycleRemovalResult(value, affectedDocuments.size)

    private fun addDefinition(
        space: SpaceId?,
        draft: LifecycleDefinitionDraft,
    ): LifecycleDefinition {
        if (draft.version != null) throw InvalidLifecycleException("a new lifecycle definition cannot have a base version")
        val created = LifecycleDefinition.create(space, draft.name, draft.startStateId, draft.states)
        definitions.add(created)
        return created
    }

    private fun changeDefinition(
        current: LifecycleDefinition,
        draft: LifecycleDefinitionDraft,
    ): LifecycleDefinition {
        current.checkVersion(draft.version)
        if (definitions.hasForeignStates(current.id, draft.states.map(LifecycleState::id).toSet())) {
            throw InvalidLifecycleException("a lifecycle state identifier is already used")
        }
        val next = current.change(draft.name, draft.startStateId, draft.states)
        if (next != current) definitions.update(next)
        return next
    }

    private fun removalFingerprint(
        space: SpaceId,
        definition: UUID,
        draft: LifecycleRemovalDraft,
    ): String =
        lifecycleFingerprint(
            listOf(
                space,
                definition,
                draft.stateId,
                draft.version,
                draft.destinationStateId,
                draft.expectedAffectedCount,
                draft.impactToken,
            ),
        )
}

internal fun LifecycleDefinition.checkVersion(expected: Int?) {
    if (expected != version) throw LifecycleConflictException("lifecycle definition version has changed")
}
