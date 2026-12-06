package xyz.robinjoon.agentdocs.workspace.application

import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.context
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.head
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleAttachDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleConflictException
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleDefinitionDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleMoveDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleReplayRecord
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleSelection
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleWriteResult
import xyz.robinjoon.agentdocs.workspace.application.model.OperationKey
import xyz.robinjoon.agentdocs.workspace.application.model.OperationRecord
import xyz.robinjoon.agentdocs.workspace.application.model.OperationResultState
import xyz.robinjoon.agentdocs.workspace.application.port.input.LifecycleNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.PermissionDeniedException
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleAssignmentStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleReplayStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.OperationStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.application.service.LifecycleService
import xyz.robinjoon.agentdocs.workspace.application.service.WriteJournal
import xyz.robinjoon.agentdocs.workspace.application.service.lifecycleFingerprint
import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinitionContent
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinitionLocation
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleState
import java.util.UUID

class LifecycleServiceTest {
    private val definitions = mockk<LifecycleRepository>(relaxUnitFun = true)
    private val assignments = mockk<LifecycleAssignmentStore>(relaxUnitFun = true)
    private val documents = mockk<DocumentRepository>()
    private val spaces = mockk<SpaceRepository>()
    private val operations = mockk<OperationStore>()
    private val journal = WriteJournal(mockk(), operations, WorkspaceFixtures.clock)
    private val replays = mockk<LifecycleReplayStore>()
    private val lifecycle = LifecycleService(definitions, assignments, documents, spaces, journal, replays)
    private val space = WorkspaceFixtures.space
    private val owner = WorkspaceFixtures.ownerAccess
    private val editor = WorkspaceFixtures.agentAccess(Permission.EDIT, setOf(space.id))
    private val document = WorkspaceFixtures.document(listOf(WorkspaceFixtures.paragraph("note", "본문")), 3)
    private val other =
        Document.restore(
            DocumentId(UUID.randomUUID()),
            document.header.copy(spaceId = WorkspaceFixtures.otherSpaceId, title = "비공개 문서"),
            emptyList(),
            document.lifecycle,
        )
    private val definition = definition()
    private val selection = LifecycleSelection(definition.id, definition.version)
    private val first = definition.states.first().id
    private val second = definition.states.last().id

    init {
        every { spaces.findBySlug(space.slug) } returns space
        every { definitions.find(definition.id) } returns definition
        every { definitions.lock(definition.id) } returns definition
        every { documents.findHead(document.id) } returns head(document)
        every { documents.findByIdForUpdate(document.id) } returns document
    }

    @Test
    fun `board omits inaccessible documents and keeps the definition order`() {
        val members =
            linkedMapOf(
                document.id to LifecycleAssignment(definition.id, first, 2),
                other.id to LifecycleAssignment(definition.id, second, 1),
            )
        every { assignments.listInSpace(definition.id, space.id) } returns members
        every { documents.findHeads(members.keys.toList()) } returns listOf(head(document), head(other))
        every { documents.findByIds(listOf(document.id)) } returns listOf(document)
        every { documents.findByIds(listOf(document.id, other.id)) } returns listOf(document, other)
        val board = lifecycle.board(editor, space.slug, definition.id)

        assertThat(board.cards.map { it.id }).containsExactly(document.id)
        assertThat(board.cards.single().version).isEqualTo(2)
        assertThat(board.definition.states.map(LifecycleState::id)).containsExactly(first, second)
        assertThat(lifecycle.board(owner, space.slug, definition.id).cards.map { it.id }).containsExactly(document.id)
    }

    @Test
    fun `a definition outside the requested space appears missing`() {
        val foreign = definition(WorkspaceFixtures.otherSpaceId)
        every { definitions.find(foreign.id) } returns foreign

        assertThatThrownBy { lifecycle.read(owner, space.slug, foreign.id) }.isInstanceOf(LifecycleNotFoundException::class.java)
    }

    @Test
    fun `attachable definitions exclude built in sources while the library keeps them`() {
        val content = LifecycleDefinitionContent("기본 양식", first, definition.states)
        val builtIn = LifecycleDefinition.restore(UUID.randomUUID(), LifecycleDefinitionLocation(null, builtIn = true), 1, content)
        every { definitions.list(space.id) } returns listOf(builtIn)
        assertThat(lifecycle.list(editor, space.slug)).containsExactly(builtIn)
        assertThat(lifecycle.listAttachable(editor, space.slug)).isEmpty()

        every { definitions.list(space.id) } returns listOf(builtIn, definition)
        assertThat(lifecycle.listAttachable(editor, space.slug)).containsExactly(definition)
    }

    @Test
    fun `attaching a document checks both content and assignment versions`() {
        val current = LifecycleAssignment(definition.id, first, 2)
        every { assignments.find(document.id) } returns current
        val draft = LifecycleAttachDraft(definition.id, definition.version, second, document.version, current.version)

        assertThatThrownBy { lifecycle.attach(context(editor), document.id, draft.copy(documentVersion = document.version - 1)) }
            .isInstanceOf(LifecycleConflictException::class.java)
        assertThatThrownBy { lifecycle.attach(context(editor), document.id, draft.copy(assignmentVersion = 1)) }
            .isInstanceOf(LifecycleConflictException::class.java)
        val saved = lifecycle.attach(context(editor), document.id, draft)
        assertThat(saved).isEqualTo(LifecycleAssignment(definition.id, second, 3))
    }

    @Test
    fun `moving requires the expected current state and a same state move keeps its version`() {
        val current = LifecycleAssignment(definition.id, first, 2)
        every { assignments.find(document.id) } returns current
        val draft = LifecycleMoveDraft(definition.id, definition.version, first, first, current.version)

        assertThat(lifecycle.move(context(editor), document.id, draft)).isEqualTo(current)
        assertThatThrownBy { lifecycle.move(context(editor), document.id, draft.copy(expectedStateId = second)) }
            .isInstanceOf(LifecycleConflictException::class.java)
        assertThat(lifecycle.move(context(editor), document.id, draft.copy(stateId = second)))
            .isEqualTo(LifecycleAssignment(definition.id, second, 3))
    }

    @Test
    fun `new documents use the selected definition start and reject an obsolete selection`() {
        every { assignments.find(document.id) } returns null

        assertThat(lifecycle.attachNew(context(editor), document, selection)).isEqualTo(LifecycleAssignment(definition.id, first, 1))
        assertThatThrownBy { lifecycle.attachNew(context(editor), document, selection.copy(version = 2)) }
            .isInstanceOf(LifecycleConflictException::class.java)
    }

    @Test
    fun `protected documents prevent both removal preview and execution with the same generic error`() {
        val current = LifecycleAssignment(definition.id, first, 1)
        every { assignments.list(definition.id, first) } returns mapOf(other.id to current)
        every { documents.findHeads(listOf(other.id)) } returns listOf(head(other))
        val draft = LifecycleRemovalDraft(first, definition.version, second, impactToken = "prior-impact")

        assertThatThrownBy { lifecycle.removalImpact(editor, space.slug, selection, first) }
            .isInstanceOf(PermissionDeniedException::class.java)
            .hasMessage("removing a lifecycle state needs edit permission")
        assertThatThrownBy { lifecycle.remove(context(editor), space.slug, definition.id, draft) }
            .isInstanceOf(PermissionDeniedException::class.java)
            .hasMessage("removing a lifecycle state needs edit permission")
    }

    @Test
    fun `the same count with different documents requires a fresh removal impact`() {
        val current = LifecycleAssignment(definition.id, first, 1)
        every { assignments.list(definition.id, first) } returnsMany
            listOf(
                mapOf(document.id to current),
                mapOf(other.id to current),
            )
        every { documents.findHeads(listOf(document.id)) } returns listOf(head(document))
        every { documents.findHeads(listOf(other.id)) } returns listOf(head(other))
        every { documents.lockIfFree(other.id) } returns other
        val impact = lifecycle.removalImpact(owner, space.slug, selection, first)
        val confirmed = LifecycleRemovalDraft(first, definition.version, second, impact.affectedCount, impact.impactToken)

        assertThat(impact.affectedCount).isEqualTo(1)
        assertThatThrownBy { lifecycle.remove(context(owner), space.slug, definition.id, confirmed) }
            .isInstanceOf(LifecycleConflictException::class.java)
        assertThatThrownBy { lifecycle.remove(context(owner), space.slug, definition.id, confirmed.copy(expectedAffectedCount = null)) }
            .isInstanceOf(LifecycleConflictException::class.java)
    }

    @Test
    fun `confirmed removal selects a new start and its retry returns the first definition`() {
        val current = LifecycleAssignment(definition.id, first, 1)
        every { assignments.list(definition.id, first) } returns mapOf(document.id to current)
        every { documents.findHeads(listOf(document.id)) } returns listOf(head(document))
        every { documents.lockIfFree(document.id) } returns document
        val ownerContext = context(owner, operationId = "remove")
        val operation = OperationKey(owner.actor.userId.toString(), "remove")
        val completed = OperationRecord("lifecycle.remove", definition.id, null, state = OperationResultState.COMPLETED)
        every { operations.findForWrite(operation) } returnsMany listOf(null, completed)
        every { operations.save(operation, completed, WorkspaceFixtures.now) } returns Unit
        every { replays.save(operation, any()) } returns Unit
        val impact = lifecycle.removalImpact(owner, space.slug, selection, first)
        val draft = LifecycleRemovalDraft(first, definition.version, second, impact.affectedCount, impact.impactToken)

        val saved = lifecycle.remove(ownerContext, space.slug, definition.id, draft)

        assertThat(saved.movedCount).isEqualTo(1)
        assertThat(saved.definition.version).isEqualTo(definition.version + 1)
        assertThat(saved.definition.startStateId).isEqualTo(second)
        assertThat(saved.definition.states.map(LifecycleState::id)).containsExactly(second)
        every { definitions.lock(definition.id) } returns saved.definition
        val result = LifecycleWriteResult.Definition(saved.definition, listOf(document.id))
        val signature = lifecycleFingerprint(listOf(space.id, definition.id, first, draft.version, second, 1, impact.impactToken))
        every { replays.find(operation) } returns LifecycleReplayRecord(signature, result)
        assertThat(lifecycle.remove(ownerContext, space.slug, definition.id, draft)).isEqualTo(saved)
    }

    @Test
    fun `an empty non starting state uses the impact token and needs no destination`() {
        every { assignments.list(definition.id, second) } returns emptyMap()
        val impact = lifecycle.removalImpact(owner, space.slug, selection, second)
        val draft = LifecycleRemovalDraft(second, definition.version, null, impactToken = impact.impactToken)

        assertThatThrownBy { lifecycle.remove(context(owner), space.slug, definition.id, draft.copy(impactToken = "stale")) }
            .isInstanceOf(LifecycleConflictException::class.java)
        val saved = lifecycle.remove(context(owner), space.slug, definition.id, draft)
        assertThat(saved.movedCount).isZero()
        assertThat(saved.definition.states.map(LifecycleState::id)).containsExactly(first)
    }

    @Test
    fun `a read scoped delegated connection can save a global definition but cannot change a local definition`() {
        val globalDraft = LifecycleDefinitionDraft(null, null, definition.name, first, definition.states, LibraryScope.GLOBAL)
        val reader = WorkspaceFixtures.agentAccess(Permission.READ, setOf(space.id))
        val delegated = reader.copy(globalLibraryDelegated = true)

        assertThatThrownBy { lifecycle.save(context(editor), space.slug, globalDraft) }
            .isInstanceOf(PermissionDeniedException::class.java)
        assertThat(lifecycle.save(context(delegated), space.slug, globalDraft).scope).isEqualTo(LibraryScope.GLOBAL)
        val localDraft = globalDraft.copy(id = definition.id, version = definition.version, scope = null)
        assertThatThrownBy { lifecycle.save(context(delegated), space.slug, localDraft) }
            .isInstanceOf(PermissionDeniedException::class.java)
    }

    @Test
    fun `a global definition connects in another space and removal requires edit access to both actual documents`() {
        val global = definition(null)
        val start = global.startStateId
        val next = global.states.last().id
        val selection = LifecycleSelection(global.id, global.version)
        val forOther = WorkspaceFixtures.agentAccess(Permission.EDIT, setOf(other.spaceId))
        val limited = editor.copy(globalLibraryDelegated = true)
        val assignment = LifecycleAssignment(global.id, start, 1)
        val members = mapOf(document.id to assignment, other.id to assignment)
        val ids = members.keys.sortedBy(DocumentId::value)
        every { definitions.find(global.id) } returns global
        every { definitions.lock(global.id) } returns global
        every { assignments.find(other.id) } returns null
        every { assignments.list(global.id, start) } returns members
        every { documents.findHeads(ids) } returns listOf(head(document), head(other))
        every { documents.lockIfFree(document.id) } returns document
        every { documents.lockIfFree(other.id) } returns other

        assertThat(lifecycle.attachNew(context(forOther), other, selection)).isEqualTo(assignment)
        assertThatThrownBy { lifecycle.removalImpact(limited, space.slug, selection, start) }
            .isInstanceOf(PermissionDeniedException::class.java)
            .hasMessage("removing a lifecycle state needs edit permission")
        val impact = lifecycle.removalImpact(owner, space.slug, selection, start)
        val draft = LifecycleRemovalDraft(start, global.version, next, 2, impact.impactToken)
        assertThat(impact.affectedCount).isEqualTo(2)
        assertThatThrownBy { lifecycle.remove(context(limited), space.slug, global.id, draft) }
            .isInstanceOf(PermissionDeniedException::class.java)
        val removed = lifecycle.remove(context(owner), space.slug, global.id, draft)
        assertThat(removed.movedCount).isEqualTo(2)
        assertThat(removed.definition.states.map(LifecycleState::id)).containsExactly(next)
    }

    private fun definition(scope: SpaceId? = space.id): LifecycleDefinition {
        val start = LifecycleState(UUID.randomUUID(), "질문", "확인할 질문")
        val next = LifecycleState(UUID.randomUUID(), "검토", "검토할 자료")
        return LifecycleDefinition.create(scope, "자료 관리", start.id, listOf(start, next))
    }
}
