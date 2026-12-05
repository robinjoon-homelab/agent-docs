package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.BlockId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.thread.Anchor
import xyz.robinjoon.agentdocs.workspace.domain.thread.Comment
import xyz.robinjoon.agentdocs.workspace.domain.thread.CommentEdit
import xyz.robinjoon.agentdocs.workspace.domain.thread.CommentHistory
import xyz.robinjoon.agentdocs.workspace.domain.thread.CommentId
import xyz.robinjoon.agentdocs.workspace.domain.thread.CommentThread
import xyz.robinjoon.agentdocs.workspace.domain.thread.Mentions
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadId
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadLocation
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadProgress
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadTimeline
import java.util.UUID

// 스레드와 그 행, 자식 행 사이의 변환이다. 자식 행은 쓸 때마다 통째로 지우고 다시 넣는다. 스레드 하나의 댓글은
// 몇 개뿐이라 이렇게 해도 싸고, 변환을 한곳에 둘 수 있다. 다시 넣을 때는 종류마다 JDBC 배치 한 번으로 넣는다.
internal object ThreadRows {
    fun write(
        statement: UpdateBuilder<*>,
        thread: CommentThread,
    ) {
        statement[ThreadsTable.collaboration] = ThreadCollaborationCodec.serialize(thread.collaboration)
        val location = thread.location
        statement[ThreadsTable.spaceId] = location.spaceId.value
        statement[ThreadsTable.documentId] = location.documentId.value
        writeAnchor(statement, location.anchor)
        statement[ThreadsTable.anchoredRevision] = location.anchoredRevision
        statement[ThreadsTable.status] = thread.status
        statement[ThreadsTable.authorKind] = thread.author.kind
        statement[ThreadsTable.updatedAt] =
            thread.progress.timeline.updatedAt
                .utc()
        statement[ThreadsTable.resolvedAt] =
            thread.progress.timeline.resolvedAt
                ?.utc()
        ThreadsTable.resolver.write(statement, thread.progress.timeline.resolvedBy)
    }

    fun writeChildren(thread: CommentThread) {
        deleteChildren(listOf(thread.id.value))
        insertComments(thread.id, thread.comments)
        ThreadRevisionsTable.batchInsert(thread.progress.linkedRevisions, shouldReturnGeneratedValues = false) { revision ->
            this[ThreadRevisionsTable.threadId] = thread.id.value
            this[ThreadRevisionsTable.revision] = revision
        }
    }

    fun deleteThreads(ids: List<UUID>) {
        if (ids.isEmpty()) return
        deleteChildren(ids)
        ThreadsTable.deleteWhere { id inList ids }
    }

    fun thread(row: ResultRow): CommentThread = threads(listOf(row)).single()

    // 여러 스레드를 행 순서대로 복원한다. 연결 리비전·댓글·댓글 수정 이력을 스레드 ID 목록으로 한 번씩만 읽어, 스레드나
    // 댓글이 늘어도 쿼리 수가 늘지 않는다.
    fun threads(rows: List<ResultRow>): List<CommentThread> {
        if (rows.isEmpty()) return emptyList()
        val ids = rows.map { it[ThreadsTable.id] }
        val revisions = linkedRevisions(ids)
        val comments = comments(ids)
        return rows.map { row ->
            val id = row[ThreadsTable.id]
            restore(row, revisions[id].orEmpty(), comments[id].orEmpty())
        }
    }

    private fun restore(
        row: ResultRow,
        revisions: List<Int>,
        comments: List<Comment>,
    ): CommentThread {
        val id = ThreadId(row[ThreadsTable.id])
        val location =
            ThreadLocation(
                SpaceId(row[ThreadsTable.spaceId]),
                DocumentId(row[ThreadsTable.documentId]),
                anchor(row),
                row[ThreadsTable.anchoredRevision],
            )
        val timeline =
            ThreadTimeline(
                row[ThreadsTable.createdAt].toInstant(),
                row[ThreadsTable.updatedAt].toInstant(),
                row[ThreadsTable.resolvedAt]?.toInstant(),
                ThreadsTable.resolver.read(row),
            )
        return CommentThread
            .restore(id, location, ThreadProgress.restore(row[ThreadsTable.status], revisions, timeline), comments)
            .restoreCollaboration(ThreadCollaborationCodec.deserialize(row[ThreadsTable.collaboration]))
    }

    // 리비전 순으로 읽으므로 스레드별로 묶어도 각 목록은 리비전 오름차순이다. ID 목록이 바인드 한도를 넘으면 나눠
    // 읽는데, 한 스레드의 행은 늘 같은 조각에서 나오므로 순서가 그대로다.
    private fun linkedRevisions(threads: List<UUID>): Map<UUID, List<Int>> =
        threads
            .chunked(BindLimits.MAX_IN_LIST)
            .flatMap { chunk ->
                ThreadRevisionsTable
                    .selectAll()
                    .where { ThreadRevisionsTable.threadId inList chunk }
                    .orderBy(ThreadRevisionsTable.revision to SortOrder.ASC)
                    .toList()
            }.groupBy({ it[ThreadRevisionsTable.threadId] }, { it[ThreadRevisionsTable.revision] })

    // 위치 순으로 읽으므로 스레드별로 묶어도 각 목록은 스레드 안의 댓글 순서를 지킨다. 나눠 읽어도 한 스레드의 댓글은
    // 같은 조각에서 나온다.
    private fun comments(threads: List<UUID>): Map<UUID, List<Comment>> {
        val rows =
            threads.chunked(BindLimits.MAX_IN_LIST).flatMap { chunk ->
                ThreadCommentsTable
                    .selectAll()
                    .where { ThreadCommentsTable.threadId inList chunk }
                    .orderBy(ThreadCommentsTable.position to SortOrder.ASC)
                    .toList()
            }
        val edits = edits(rows.map { it[ThreadCommentsTable.id] })
        return rows.groupBy({ it[ThreadCommentsTable.threadId] }) { row ->
            val commentId = row[ThreadCommentsTable.id]
            val history =
                CommentHistory.of(
                    row[ThreadCommentsTable.createdAt].toInstant(),
                    edits[commentId].orEmpty(),
                    row[ThreadCommentsTable.deletedAt]?.toInstant(),
                )
            Comment(CommentId(commentId), ThreadCommentsTable.author.read(row), row[ThreadCommentsTable.body], history)
        }
    }

    // 한 댓글의 수정 이력은 늘 같은 조각에서 나오므로 나눠 읽어도 순서가 그대로다.
    private fun edits(comments: List<UUID>): Map<UUID, List<CommentEdit>> =
        comments
            .chunked(BindLimits.MAX_IN_LIST)
            .flatMap { chunk ->
                CommentEditsTable
                    .selectAll()
                    .where { CommentEditsTable.commentId inList chunk }
                    .orderBy(CommentEditsTable.position to SortOrder.ASC)
                    .toList()
            }.groupBy(
                { it[CommentEditsTable.commentId] },
                { CommentEdit(it[CommentEditsTable.previousBody], it[CommentEditsTable.editedAt].toInstant()) },
            )

    // 댓글을 먼저 모두 넣어야 수정 이력과 멘션 행이 참조할 댓글이 있다.
    private fun insertComments(
        thread: ThreadId,
        comments: List<Comment>,
    ) {
        ThreadCommentsTable.batchInsert(comments.withIndex(), shouldReturnGeneratedValues = false) { (position, comment) ->
            this[ThreadCommentsTable.id] = comment.id.value
            this[ThreadCommentsTable.threadId] = thread.value
            this[ThreadCommentsTable.position] = position
            ThreadCommentsTable.author.write(this, comment.author)
            this[ThreadCommentsTable.body] = comment.body
            this[ThreadCommentsTable.createdAt] = comment.history.createdAt.utc()
            this[ThreadCommentsTable.deletedAt] = comment.history.deletedAt?.utc()
        }
        val edits =
            comments.flatMap { comment ->
                comment.history.edits
                    .withIndex()
                    .map { comment.id to it }
            }
        CommentEditsTable.batchInsert(edits, shouldReturnGeneratedValues = false) { (comment, edit) ->
            this[CommentEditsTable.commentId] = comment.value
            this[CommentEditsTable.position] = edit.index
            this[CommentEditsTable.previousBody] = edit.value.previousBody
            this[CommentEditsTable.editedAt] = edit.value.editedAt.utc()
        }
        val mentions = comments.filterNot { it.isDeleted }.flatMap { comment -> Mentions.of(comment.body).map { comment.id to it } }
        CommentMentionsTable.batchInsert(mentions, shouldReturnGeneratedValues = false) { (comment, login) ->
            this[CommentMentionsTable.commentId] = comment.value
            this[CommentMentionsTable.login] = login
        }
    }

    private fun deleteChildren(threads: List<UUID>) {
        val comments =
            ThreadCommentsTable
                .select(ThreadCommentsTable.id)
                .where {
                    ThreadCommentsTable.threadId inList threads
                }.map { it[ThreadCommentsTable.id] }
        if (comments.isNotEmpty()) {
            CommentEditsTable.deleteWhere { commentId inList comments }
            CommentMentionsTable.deleteWhere { commentId inList comments }
            ThreadCommentsTable.deleteWhere { id inList comments }
        }
        ThreadRevisionsTable.deleteWhere { threadId inList threads }
    }

    private fun writeAnchor(
        statement: UpdateBuilder<*>,
        anchor: Anchor,
    ) {
        val cell = anchor as? Anchor.Cell
        val text = anchor as? Anchor.Text
        statement[ThreadsTable.anchorKind] =
            when (anchor) {
                is Anchor.Text -> TEXT
                is Anchor.Cell -> CELL
                is Anchor.Whole -> BLOCK
                Anchor.Document -> DOCUMENT
            }
        val whole = anchor as? Anchor.Whole
        statement[ThreadsTable.anchorViewedState] = whole?.viewedStateId?.value
        statement[ThreadsTable.anchorBlock] = (text?.blockId ?: cell?.blockId ?: whole?.blockId)?.value
        statement[ThreadsTable.anchorRow] = cell?.rowId?.value
        statement[ThreadsTable.anchorColumn] = cell?.columnId?.value
        statement[ThreadsTable.anchorStart] = text?.start
        statement[ThreadsTable.anchorEnd] = text?.end
        statement[ThreadsTable.anchorQuote] = text?.quote ?: cell?.quote ?: whole?.quote
    }

    private fun anchor(row: ResultRow): Anchor {
        val block = row[ThreadsTable.anchorBlock]?.let(::BlockId)
        return when (row[ThreadsTable.anchorKind]) {
            TEXT -> {
                Anchor.Text(
                    requireNotNull(block),
                    requireNotNull(row[ThreadsTable.anchorStart]),
                    requireNotNull(row[ThreadsTable.anchorEnd]),
                    quoteOf(row),
                )
            }

            CELL -> {
                Anchor.Cell(
                    requireNotNull(block),
                    BlockId(requireNotNull(row[ThreadsTable.anchorRow])),
                    BlockId(requireNotNull(row[ThreadsTable.anchorColumn])),
                    quoteOf(row),
                )
            }

            BLOCK -> {
                Anchor.Whole(requireNotNull(block), quoteOf(row), row[ThreadsTable.anchorViewedState]?.let(::BlockId))
            }

            else -> {
                Anchor.Document
            }
        }
    }

    private fun quoteOf(row: ResultRow): String = row[ThreadsTable.anchorQuote].orEmpty()

    private const val TEXT = "TEXT"
    private const val CELL = "CELL"
    private const val BLOCK = "BLOCK"
    private const val DOCUMENT = "DOCUMENT"
}
