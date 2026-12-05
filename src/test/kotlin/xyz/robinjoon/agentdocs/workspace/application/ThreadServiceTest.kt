package xyz.robinjoon.agentdocs.workspace.application

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import xyz.robinjoon.agentdocs.application.port.output.ActivityReporter
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.agentAccess
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.context
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.document
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.documentId
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.member
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.memberAccess
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.now
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.otherSpaceId
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.owner
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.ownerAccess
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.paragraph
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.space
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures.spaceId
import xyz.robinjoon.agentdocs.workspace.application.model.AnchorRequest
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.OperationKey
import xyz.robinjoon.agentdocs.workspace.application.model.OperationRecord
import xyz.robinjoon.agentdocs.workspace.application.model.OperationResultState
import xyz.robinjoon.agentdocs.workspace.application.model.PendingRevision
import xyz.robinjoon.agentdocs.workspace.application.model.ThreadChange
import xyz.robinjoon.agentdocs.workspace.application.model.ThreadCriteria
import xyz.robinjoon.agentdocs.workspace.application.model.ThreadQuery
import xyz.robinjoon.agentdocs.workspace.application.model.ThreadView
import xyz.robinjoon.agentdocs.workspace.application.port.input.LegacyOperationException
import xyz.robinjoon.agentdocs.workspace.application.port.input.PermissionDeniedException
import xyz.robinjoon.agentdocs.workspace.application.port.input.ResultRemovedException
import xyz.robinjoon.agentdocs.workspace.application.port.input.ThreadNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.InboxRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.OperationStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.RevisionCatalog
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.ThreadRepository
import xyz.robinjoon.agentdocs.workspace.application.service.ThreadService
import xyz.robinjoon.agentdocs.workspace.application.service.WriteJournal
import xyz.robinjoon.agentdocs.workspace.domain.Actor
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.BlockId
import xyz.robinjoon.agentdocs.workspace.domain.document.ChangeSource
import xyz.robinjoon.agentdocs.workspace.domain.document.CodeBlock
import xyz.robinjoon.agentdocs.workspace.domain.document.markdown.BlockMarkdown
import xyz.robinjoon.agentdocs.workspace.domain.thread.Anchor
import xyz.robinjoon.agentdocs.workspace.domain.thread.AnchorResolution
import xyz.robinjoon.agentdocs.workspace.domain.thread.Comment
import xyz.robinjoon.agentdocs.workspace.domain.thread.CommentId
import xyz.robinjoon.agentdocs.workspace.domain.thread.CommentThread
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadActionException
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadId
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadLocation
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadStatus
import java.util.UUID

class ThreadServiceTest {
    private val threads = mockk<ThreadRepository>()
    private val documents = mockk<DocumentRepository>()
    private val spaces = mockk<SpaceRepository>()
    private val inbox = mockk<InboxRepository>()
    private val activity = mockk<ActivityReporter>()
    private val operations = mockk<OperationStore>()
    private val revisions = mockk<RevisionCatalog>()
    private val service =
        ThreadService(threads, documents, spaces, inbox, revisions, WriteJournal(activity, operations, WorkspaceFixtures.clock))
    private val intro = paragraph("intro1", "retry after a delay, then retry again")
    private val current = document(listOf(paragraph("title1", "Overview"), intro, paragraph("outro1", "Done")), revision = 5)
    private val threadId = ThreadId(UUID.fromString("66666666-6666-4666-8666-666666666666"))
    private val agentAccess = agentAccess(Permission.EDIT, setOf(spaceId))

    init {
        every { documents.pending(any()) } returns null
        every { activity.record(any()) } just runs
        every { inbox.addAll(any()) } just runs
        every { documents.confirmPending(any(), any()) } answers { firstArg() }
    }

    @Test
    fun `a quote that occurs once is anchored at its offsets`() {
        every { documents.findById(documentId) } returns current
        every { documents.findByIdForUpdate(documentId) } returns current
        every { threads.add(any()) } answers { firstArg() }

        val view = service.open(context(ownerAccess), documentId, AnchorRequest.Text(intro.id, "a delay", null), "How long?")

        assertThat(view.thread.location.anchor).isEqualTo(Anchor.Text(intro.id, 12, 19, "a delay"))
        assertThat(view.resolution).isEqualTo(AnchorResolution.Attached(12, 19))
        assertThat(view.thread.location.anchoredRevision).isEqualTo(5)
    }

    @Test
    fun `a thread on a whole block keeps the start of the block's text as its quote`() {
        val diagram = CodeBlock(BlockId("diag01"), "mermaid", "flowchart LR\n" + "  A --> B\n".repeat(40))
        every { documents.findByIdForUpdate(documentId) } returns document(listOf(intro, diagram), revision = 5)
        every { threads.add(any()) } answers { firstArg() }

        val view = service.open(context(ownerAccess), documentId, AnchorRequest.Whole(diagram.id), "Is the order right?")

        assertThat(view.thread.location.anchor).isEqualTo(Anchor.Whole(diagram.id, diagram.code.take(200)))
    }

    @Test
    fun `a quote that occurs more than once needs its start`() {
        every { documents.findById(documentId) } returns current
        every { documents.findByIdForUpdate(documentId) } returns current

        assertThatThrownBy { service.open(context(ownerAccess), documentId, AnchorRequest.Text(intro.id, "retry", null), "Which one?") }
            .isInstanceOf(InvalidRequestException::class.java)
            .hasMessage("the quote occurs 2 times in block intro1")
    }

    @Test
    fun `an agent cannot resolve a thread a person opened`() {
        every { threads.findByIdForUpdate(threadId) } returns thread(owner)
        every { documents.findById(documentId) } returns current
        every { documents.findByIdForUpdate(documentId) } returns current

        assertThatThrownBy {
            service.change(
                context(agentAccess, ChangeSource.MCP),
                threadId,
                ThreadChange(status = ThreadStatus.RESOLVED),
            )
        }.isInstanceOfSatisfying(ThreadActionException::class.java) {
            assertThat(it.fix).isEqualTo("mark the thread answered; the person who opened it resolves it")
        }
    }

    @Test
    fun `an editor resolves any thread, a commenter only one they opened, and another space stays unseen`() {
        every { documents.findById(documentId) } returns current
        every { documents.findByIdForUpdate(documentId) } returns current
        every { threads.update(any()) } answers { firstArg() }
        val resolve = ThreadChange(status = ThreadStatus.RESOLVED)
        val editor = memberAccess(mapOf(spaceId to Permission.EDIT))
        val commenter = memberAccess(mapOf(spaceId to Permission.COMMENT, otherSpaceId to Permission.EDIT))

        every { threads.findByIdForUpdate(threadId) } returns thread(owner)
        assertThat(service.change(context(editor), threadId, resolve).thread.status).isEqualTo(ThreadStatus.RESOLVED)
        assertThatThrownBy { service.change(context(commenter), threadId, resolve) }
            .isInstanceOf(ThreadActionException::class.java)
            .hasMessage("a commenter can resolve only a thread they opened")
        assertThatThrownBy { service.change(context(memberAccess(mapOf(otherSpaceId to Permission.EDIT))), threadId, resolve) }
            .isInstanceOf(ThreadNotFoundException::class.java)

        every { threads.findByIdForUpdate(threadId) } returns thread(member)
        assertThat(service.change(context(commenter), threadId, resolve).thread.status).isEqualTo(ThreadStatus.RESOLVED)
    }

    @Test
    fun `an agent reply can mark the thread answered and a person's reply opens it again`() {
        every { threads.findByIdForUpdate(threadId) } returns thread(owner)
        every { documents.findById(documentId) } returns current
        every { documents.findByIdForUpdate(documentId) } returns current
        every { threads.update(any()) } answers { firstArg() }

        val answered = service.reply(context(agentAccess, ChangeSource.MCP), threadId, "Changed to 30 seconds.", markAnswered = true)
        every { threads.findByIdForUpdate(threadId) } returns answered.thread
        val reopened = service.reply(context(ownerAccess), threadId, "Make it 60.", markAnswered = false)

        assertThat(answered.thread.status).isEqualTo(ThreadStatus.ANSWERED)
        assertThat(reopened.thread.status).isEqualTo(ThreadStatus.OPEN)
        assertThat(reopened.thread.comments.map { it.body }).containsExactly("How long?", "Changed to 30 seconds.", "Make it 60.")
    }

    @Test
    fun `a query result carries the anchored block and its neighbors`() {
        val found = thread(owner)
        every { threads.find(ThreadCriteria(query(), ThreadQuery.MAX_RESULTS)) } returns listOf(found)
        every { documents.findByIds(listOf(documentId)) } returns listOf(current)
        every { spaces.findByIds(setOf(spaceId)) } returns listOf(space)

        val view = service.query(agentAccess, query(spaces = null)).single()

        assertThat(view.context?.anchorBlock).isEqualTo("<!-- b:intro1 h:${hashOf(intro)} -->\nretry after a delay, then retry again")
        assertThat(view.context?.previousBlock).startsWith("<!-- b:title1 ")
        assertThat(view.context?.nextBlock).endsWith("\nDone")
    }

    @Test
    fun `a commenter who may only read is refused`() {
        every { documents.findById(documentId) } returns current
        every { documents.findByIdForUpdate(documentId) } returns current

        assertThatThrownBy {
            service.open(context(agentAccess(Permission.READ, setOf(spaceId)), ChangeSource.MCP), documentId, AnchorRequest.Document, "Hi")
        }.hasMessage("commenting needs comment permission")
    }

    @Test
    fun `a legacy comment key reports the successful operation without reapplying it`() {
        val opened = thread(owner)
        val comment = opened.comments.first().id
        every { operations.findForWrite(OperationKey(WorkspaceFixtures.ownerId.toString(), "op-edit")) } returns
            OperationRecord("comment.edit", comment.value, null)
        every { threads.findByCommentForUpdate(comment) } returns opened
        every { documents.findById(documentId) } returns current
        every { documents.findByIdForUpdate(documentId) } returns current

        repeat(2) {
            assertThatThrownBy { service.editComment(context(ownerAccess, operationId = "op-edit"), comment, "Edited again?") }
                .isInstanceOf(LegacyOperationException::class.java)
                .hasMessageContaining("already succeeded")
        }
        assertThat(opened.comments.first().body).isEqualTo("How long?")
        assertThat(current.version).isEqualTo(5)
    }

    @Test
    fun `a legacy thread key cannot reapply the old operation`() {
        every { operations.findForWrite(OperationKey(WorkspaceFixtures.connectionId.toString(), "op-answer")) } returns
            OperationRecord("thread.change", threadId.value, null)
        every { threads.findById(threadId) } returns thread(owner)
        every { documents.findById(documentId) } returns current
        every { documents.findByIdForUpdate(documentId) } returns current

        repeat(2) {
            assertThatThrownBy {
                service.change(context(agentAccess, ChangeSource.MCP, "op-answer"), threadId, ThreadChange(status = ThreadStatus.ANSWERED))
            }.isInstanceOf(LegacyOperationException::class.java)
        }
    }

    @Test
    fun `a replay returns the original thread and anchor resolution after later replies and edits`() {
        val original = thread(owner)
        val first = ThreadView(original, AnchorResolution.Attached(12, 19), null, original.comments.first().id)
        every { operations.findForWrite(any()) } returns OperationRecord("thread.open", threadId.value, null, threadView = first)
        every { threads.findById(threadId) } returns
            original.reply(Comment.write(CommentId(UUID.randomUUID()), owner, "Later reply", now), now)
        every { documents.findById(documentId) } returns document(emptyList(), revision = 6)

        val replayed = service.open(context(ownerAccess, operationId = "same"), documentId, AnchorRequest.Document, "Ignored")

        assertThat(replayed).isEqualTo(first)
        assertThat(replayed.thread.comments).hasSize(1)
        assertThat(replayed.resolution).isEqualTo(AnchorResolution.Attached(12, 19))
    }

    @Test
    fun `a replayed edit still requires the current comment author`() {
        val original = thread(owner)
        val comment = original.comments.first().id
        val snapshot = ThreadView(original, AnchorResolution.Attached(12, 19), null)
        every { operations.findForWrite(any()) } returns OperationRecord("comment.edit", comment.value, null, threadView = snapshot)
        every { threads.findByCommentForUpdate(comment) } returns
            thread(agentAccess.actor).let {
                CommentThread.restore(
                    it.id,
                    it.location,
                    it.progress,
                    listOf(Comment.write(comment, agentAccess.actor, "Different author", now)),
                )
            }
        every { documents.findById(documentId) } returns current

        assertThatThrownBy { service.editComment(context(ownerAccess, operationId = "same"), comment, "Ignored") }
            .isInstanceOf(ThreadActionException::class.java)
            .hasMessage("only the author can change a comment")
    }

    @Test
    fun `a deleted comment replay returns its successful result with no history`() {
        val original = thread(owner)
        val comment = original.comments.first().id
        val deleted = original.editComment(comment, owner, "Secret edit", now).deleteComment(comment, owner, now)
        val snapshot = ThreadView(deleted, AnchorResolution.Attached(12, 19), null)
        every { operations.findForWrite(any()) } returns OperationRecord("comment.delete", comment.value, null, threadView = snapshot)
        every { threads.findByCommentForUpdate(comment) } returns deleted
        every { documents.findById(documentId) } returns current

        val replayed = service.deleteComment(context(ownerAccess, operationId = "same"), comment)

        assertThat(replayed).isEqualTo(snapshot)
        assertThat(replayed.thread.comment(comment)?.body).isEmpty()
        assertThat(
            replayed.thread
                .comment(comment)
                ?.history
                ?.edits,
        ).isEmpty()
    }

    @Test
    fun `opening a thread anchors to the confirmed pending revision`() {
        val confirmed = current.revise(current.header, current.blocks, now)
        every { documents.findByIdForUpdate(documentId) } returns current
        every { documents.pending(documentId) } returns pendingTyped()
        every { documents.confirmPending(current, any()) } returns confirmed
        every { threads.add(any()) } answers { firstArg() }

        val view = service.open(context(ownerAccess), documentId, AnchorRequest.Document, "Question")

        assertThat(view.thread.location.anchoredRevision).isEqualTo(confirmed.revision)
    }

    @Test
    fun `a replayed thread write is refused after comment permission is revoked`() {
        val original = thread(owner)
        val snapshot = ThreadView(original, AnchorResolution.Attached(12, 19), null)
        every { operations.findForWrite(any()) } returns OperationRecord("thread.open", threadId.value, null, threadView = snapshot)
        every { threads.findById(threadId) } returns original
        val readOnly = agentAccess(Permission.READ, setOf(spaceId))

        assertThatThrownBy {
            service.open(context(readOnly, operationId = "same"), documentId, AnchorRequest.Document, "Ignored")
        }.hasMessage("commenting needs comment permission")
    }

    @Test
    fun `an anchor change uses the confirmed pending revision`() {
        val original = thread(owner)
        val confirmed = current.revise(current.header, current.blocks, now)
        every { threads.findById(threadId) } returns original
        every { documents.findByIdForUpdate(documentId) } returns current
        every { threads.findByIdForUpdate(threadId) } returns original
        every { documents.pending(documentId) } returns pendingTyped()
        every { documents.confirmPending(current, any()) } returns confirmed
        every { threads.update(any()) } answers { firstArg() }

        val moved = service.change(context(ownerAccess), threadId, ThreadChange(anchor = AnchorRequest.Document))

        assertThat(moved.thread.location.anchor).isEqualTo(Anchor.Document)
        assertThat(moved.thread.location.anchoredRevision).isEqualTo(confirmed.revision)
    }

    @Test
    fun `a removed comment result reports prior success after checking current author`() {
        val original = thread(owner)
        val comment = original.comments.first().id
        val deleted = original.deleteComment(comment, owner, now)
        val record = OperationRecord("comment.delete", comment.value, null, state = OperationResultState.REMOVED)
        every { operations.findForWrite(any()) } returns record
        every { threads.findByCommentForUpdate(comment) } returns deleted
        every { documents.findById(documentId) } returns current

        assertThatThrownBy { service.deleteComment(context(ownerAccess, operationId = "removed"), comment) }
            .isInstanceOfSatisfying(ResultRemovedException::class.java) { assertThat(it.record).isEqualTo(record) }
        assertThat(deleted.comment(comment)?.history?.edits).isEmpty()
    }

    @Test
    fun `a purged reply operation checks the final space and current comment permission`() {
        val comment = CommentId(UUID.randomUUID())
        val record = OperationRecord("thread.reply", comment.value, null, state = OperationResultState.REMOVED, purgedFrom = otherSpaceId)
        every { operations.findForWrite(any()) } returns record
        every { threads.findByCommentForUpdate(comment) } returns null
        val moved = context(agentAccess(Permission.COMMENT, setOf(otherSpaceId)), operationId = "reply")
        val hidden = context(agentAccess(Permission.COMMENT, setOf(spaceId)), operationId = "reply")
        val readOnly = context(agentAccess(Permission.READ, setOf(otherSpaceId)), operationId = "reply")

        assertThatThrownBy { service.reply(moved, threadId, "again", false) }.isInstanceOf(ResultRemovedException::class.java)
        assertThatThrownBy { service.reply(hidden, threadId, "again", false) }.isInstanceOf(ThreadNotFoundException::class.java)
        assertThatThrownBy { service.reply(readOnly, threadId, "again", false) }.isInstanceOf(PermissionDeniedException::class.java)
    }

    @Test
    fun `a purged legacy reply with known scope keeps its legacy result`() {
        val comment = CommentId(UUID.randomUUID())
        val record = OperationRecord("thread.reply", comment.value, null, purgedFrom = spaceId)
        every { operations.findForWrite(any()) } returns record
        every { threads.findByCommentForUpdate(comment) } returns null

        assertThatThrownBy { service.reply(context(agentAccess, operationId = "old"), threadId, "again", false) }
            .isInstanceOf(LegacyOperationException::class.java)
    }

    @Test
    fun `an old removed result with no recoverable space is visible only to the owner`() {
        val record = OperationRecord("thread.open", threadId.value, null, state = OperationResultState.REMOVED)
        every { operations.findForWrite(any()) } returns record
        every { threads.findById(threadId) } returns null

        assertThatThrownBy { service.open(context(ownerAccess, operationId = "old"), documentId, AnchorRequest.Document, "again") }
            .isInstanceOf(ResultRemovedException::class.java)
        assertThatThrownBy { service.open(context(agentAccess, operationId = "old"), documentId, AnchorRequest.Document, "again") }
            .isInstanceOf(ThreadNotFoundException::class.java)
    }

    @Test
    fun `removed results do not reveal prior success after comment permission is revoked`() {
        val record = OperationRecord("thread.change", threadId.value, null, state = OperationResultState.REMOVED)
        every { operations.findForWrite(any()) } returns record
        every { threads.findById(threadId) } returns thread(owner)
        val readOnly = agentAccess(Permission.READ, setOf(spaceId))

        assertThatThrownBy {
            service.change(context(readOnly, operationId = "removed"), threadId, ThreadChange(status = ThreadStatus.ANSWERED))
        }.hasMessage("commenting needs comment permission")
    }

    @Test
    fun `claim opId replay returns its first claim time after release`() {
        var saved = thread(owner)
        var operation: OperationRecord? = null
        every { operations.findForWrite(any()) } answers { operation }
        every { operations.save(any(), any(), any()) } answers {
            operation = secondArg()
            Unit
        }
        every { threads.findByIdForUpdate(threadId) } answers { saved }
        every { threads.findById(threadId) } answers { saved }
        every { documents.findById(documentId) } returns current
        every { threads.update(any()) } answers {
            saved = firstArg()
            saved
        }
        val first = service.claim(context(agentAccess, operationId = "claim-once"), threadId, "acquire")
        service.claim(context(agentAccess), threadId, "release")
        val replay = service.claim(context(agentAccess, operationId = "claim-once"), threadId, "acquire")
        assertThat(saved.collaboration.claim).isNull()
        assertThat(replay).isEqualTo(first)
        assertThat(
            replay.thread.collaboration.claim
                ?.expiresAt,
        ).isEqualTo(now.plusSeconds(900))
    }

    @Test
    fun `another connection cannot reply or mark a claimed thread answered while humans can reply`() {
        val other =
            Actor.agent(
                owner.userId,
                owner.login,
                xyz.robinjoon.agentdocs.workspace.domain
                    .AgentIdentity(UUID.randomUUID(), "other"),
            )
        val original = thread(owner)
        val claimed = original.collaborate(original.collaboration.claim(other, now, "acquire"), now)
        every { threads.findByIdForUpdate(threadId) } returns claimed
        every { documents.findById(documentId) } returns current
        every { threads.update(any()) } answers { firstArg() }
        assertThatThrownBy { service.reply(context(agentAccess), threadId, "mine", false) }.isInstanceOf(ThreadActionException::class.java)
        assertThatThrownBy { service.change(context(agentAccess), threadId, ThreadChange(status = ThreadStatus.ANSWERED)) }
            .isInstanceOf(ThreadActionException::class.java)
        assertThat(
            service
                .reply(context(ownerAccess), threadId, "human", false)
                .thread.comments
                .last()
                .body,
        ).isEqualTo("human")
    }

    @Test
    fun `flow target comparison is opt in for document and cross document thread lists`() {
        val blocks =
            xyz.robinjoon.agentdocs.workspace.domain.document.FlowRules
                .initial("phone", "M")
        val first = blocks[1] as xyz.robinjoon.agentdocs.workspace.domain.document.FlowScreen
        val original =
            xyz.robinjoon.agentdocs.workspace.domain.document.Document.create(
                documentId,
                current.header.copy(type = "flow"),
                blocks,
                now,
            )
        val changed = original.revise(original.header, listOf(blocks[0], first.copy(name = "Changed")), now.plusSeconds(1))
        val opened =
            CommentThread.open(
                threadId,
                ThreadLocation(spaceId, documentId, Anchor.Whole(first.id, first.plainText()), 1),
                Comment.write(CommentId(UUID.randomUUID()), owner, "Review screen", now),
                now,
            )
        every { threads.find(any()) } returns listOf(opened)
        every { threads.findByDocument(documentId) } returns listOf(opened)
        every { documents.findByIds(listOf(documentId)) } returns listOf(changed)
        every { documents.findById(documentId) } returns changed
        every { spaces.findByIds(setOf(spaceId)) } returns listOf(space)
        assertThat(service.query(ownerAccess, query()).single().target).isNull()
        assertThat(service.forDocument(ownerAccess, documentId).single().target).isNull()
        val revision =
            WorkspaceFixtures.revision(
                1,
                blocks,
                xyz.robinjoon.agentdocs.workspace.domain.document.history
                    .ChangeOrigin(owner, ChangeSource.WEB),
                now,
            )
        every { revisions.find(documentId, 1) } returns revision
        assertThat(service.query(ownerAccess, query().copy(flowTargets = true)).single().target).isEqualTo("changed")
        val scoped = service.forDocument(ownerAccess, documentId, flowTargets = true).single()
        assertThat(scoped.target).isEqualTo("changed")
        assertThat(scoped.targetVersion).isEqualTo(changed.version)
    }

    @Test
    fun `flow targets keep anchors other than a whole block unchanged without their placed revision`() {
        val blocks =
            xyz.robinjoon.agentdocs.workspace.domain.document.FlowRules
                .initial("phone", "M")
        val first = blocks[1] as xyz.robinjoon.agentdocs.workspace.domain.document.FlowScreen
        val original =
            xyz.robinjoon.agentdocs.workspace.domain.document.Document
                .create(documentId, current.header.copy(type = "flow"), blocks, now)
        val changed = original.revise(original.header, listOf(blocks[0], first.copy(name = "Changed")), now.plusSeconds(1))
        val comment = Comment.write(CommentId(UUID.randomUUID()), owner, "Review", now)
        val whole =
            CommentThread.open(
                threadId,
                ThreadLocation(spaceId, documentId, Anchor.Whole(first.id, first.plainText()), 1),
                comment,
                now,
            )
        val page = CommentThread.open(ThreadId(UUID.randomUUID()), ThreadLocation(spaceId, documentId, Anchor.Document, 2), comment, now)
        every { threads.find(any()) } returns listOf(whole, page)
        every { threads.findByDocument(documentId) } returns listOf(whole, page)
        every { documents.findByIds(listOf(documentId)) } returns listOf(changed)
        every { documents.findById(documentId) } returns changed
        every { spaces.findByIds(setOf(spaceId)) } returns listOf(space)
        val origin =
            xyz.robinjoon.agentdocs.workspace.domain.document.history
                .ChangeOrigin(owner, ChangeSource.WEB)
        every { revisions.find(documentId, 1) } returns WorkspaceFixtures.revision(1, blocks, origin, now)
        every { revisions.find(documentId, 2) } returns null

        val listed = service.query(ownerAccess, query().copy(flowTargets = true))
        val scoped = service.forDocument(ownerAccess, documentId, flowTargets = true)

        listOf(listed, scoped).forEach { views ->
            assertThat(views.map { it.target to it.targetVersion }).containsExactly("changed" to changed.version, "ok" to changed.version)
        }
    }

    private fun query(spaces: Set<SpaceId>? = setOf(spaceId)): ThreadQuery =
        ThreadQuery(spaces, null, setOf(ThreadStatus.OPEN), null, null, null)

    private fun hashOf(block: Block): String = BlockMarkdown.hash(block)

    // 현재 문서 바로 다음 번호로 사람이 입력 중인 확정 전 리비전이다.
    private fun pendingTyped(): PendingRevision {
        val origin =
            xyz.robinjoon.agentdocs.workspace.domain.document.history
                .ChangeOrigin(owner, ChangeSource.WEB)
        return WorkspaceFixtures.pendingOf(
            WorkspaceFixtures.revision(current.revision + 1, current.blocks, origin, now).copy(version = current.version),
        )
    }

    private fun thread(opener: Actor): CommentThread {
        val location = ThreadLocation(spaceId, documentId, Anchor.Text(BlockId("intro1"), 12, 19, "a delay"), 5)
        return CommentThread.open(threadId, location, Comment.write(CommentId(UUID.randomUUID()), opener, "How long?", now), now)
    }
}
