package xyz.robinjoon.agentdocs.workspace.application.service

import xyz.robinjoon.agentdocs.application.model.ActivitySubject
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentLocation
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.RelatedChange
import xyz.robinjoon.agentdocs.workspace.application.model.RelatedWrite
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentHeader
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentPath
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentProperties
import xyz.robinjoon.agentdocs.workspace.domain.document.PathTakenException
import xyz.robinjoon.agentdocs.workspace.domain.document.history.ChangeOrigin
import xyz.robinjoon.agentdocs.workspace.domain.document.history.Revision
import xyz.robinjoon.agentdocs.workspace.domain.document.history.RevisionChange
import xyz.robinjoon.agentdocs.workspace.domain.document.history.RevisionKind
import java.time.Instant
import java.util.UUID

// 휴지통 밖 문서의 상위 문서도 휴지통 밖에 있게 지킨다. 상위 문서는 경로의 앞부분을 쓰는 문서다. 문서를 추가·이동·
// 복원하는 쓰기는 없는 상위 문서를 채우고, 이동·휴지통 이동·복원·삭제하는 쓰기는 그 아래 문서를 함께 옮긴다. 문서는
// 저마다 루트지만 여기서 쓰는 문서는 요청이 가리킨 문서와 함께 커밋되거나 롤백되므로, 요청 하나가 상위 문서 없는
// 하위 문서를 남기지 않는다.
internal class DocumentTree(
    private val documents: DocumentRepository,
    private val journal: WriteJournal,
) {
    // 경로의 상위 경로 중 문서가 없는 곳마다 위에서부터 빈 문서를 만들고, 이미 있는 문서는 잠근다.
    fun fillParents(
        context: WriteContext,
        space: SpaceId,
        path: DocumentPath,
    ): List<RelatedWrite> =
        missingAncestors(space, path).map { RelatedWrite(createParent(context, space, it, PARENT_CREATED), RelatedChange.CREATED) }

    // 휴지통에서 돌아오는 문서에 쓴다. 없는 상위 문서가 휴지통에 있으면 함께 돌아오고, 영구 삭제된 상위 문서만 새로
    // 만든다.
    fun reviveParents(
        context: WriteContext,
        space: SpaceId,
        path: DocumentPath,
        at: Instant,
    ): List<RelatedWrite> =
        missingAncestors(space, path).map { ancestor ->
            val trashed = documents.lockLastTrashedAt(space, ancestor)
            if (trashed == null) {
                RelatedWrite(createParent(context, space, ancestor, PARENT_CREATED), RelatedChange.CREATED)
            } else {
                RelatedWrite(transition(context, trashed, Along.PARENT_RESTORED, at), RelatedChange.RESTORED)
            }
        }

    // 잠그기 전에 읽은 폴더 경로는, 다른 트리 쓰기처럼 상위 경로부터 잠근 뒤에도 문서가 없고 그 아래에 휴지통 밖
    // 문서가 남아 있을 때만 문서를 받는다. 그러지 않으면 그사이 진행된 휴지통 이동 때문에 새 문서가 상위 문서 없이
    // 남을 수 있다.
    fun fillFolder(
        context: WriteContext,
        folder: DocumentLocation,
    ): List<Document> {
        val chain = folder.path.ancestors + folder.path
        val live = documents.lockLiveAt(folder.spaceId, chain).map { it.header.path }.toSet()
        if (folder.path in live || documents.lockLiveUnder(folder.spaceId, folder.path).isEmpty()) return emptyList()
        return chain.filter { it !in live }.map { createParent(context, folder.spaceId, it, FOLDER_TURNED_DOCUMENT) }
    }

    fun createParent(
        context: WriteContext,
        space: SpaceId,
        path: DocumentPath,
        summary: String,
    ): Document {
        val now = journal.now()
        val header = DocumentHeader(space, path, path.name, DocumentProperties.initial)
        val document = Document.create(DocumentId(UUID.randomUUID()), header, emptyList(), now)
        val change = RevisionChange.of(originOf(context), summary, emptyList(), now)
        val saved = documents.add(document, Revision.of(document, change))
        journal.confirmed(saved, change)
        journal.record(context, "document.created", subjectOf(saved), "${saved.header.title}: $summary")
        return saved
    }

    // 옮기는 문서 아래의 각 문서가 갈 경로를 쓰기 전에 정한다. 도착 경로 하나라도 경로 한도를 넘거나 다른 문서가
    // 쓰고 있으면 이동 전체를 거절한다.
    fun planMove(
        document: Document,
        to: DocumentPath,
    ): List<Pair<Document, DocumentPath>> {
        // 휴지통에 든 문서의 예전 경로 아래 있는 휴지통 밖 문서는 그 뒤 그 경로를 차지한 문서에 딸린다.
        if (document.isTrashed) throw InvalidRequestException("a document in the trash cannot move", "restore it first")
        val from = document.header.path
        if (to.isWithin(from)) throw InvalidRequestException("$from cannot move under itself", "pick a path outside it")
        val moves = documents.lockLiveUnder(document.spaceId, from).map { it to it.header.path.movedFrom(from, to) }
        requireFree(document.spaceId, listOf(to) + moves.map { it.second }, moves.map { it.first.id }.toSet() + document.id)
        return moves
    }

    fun planTransfer(
        document: Document,
        space: SpaceId,
        to: DocumentPath,
    ): List<Pair<Document, DocumentPath>> {
        if (document.isTrashed) throw InvalidRequestException("a document in the trash cannot move", "restore it first")
        if (space == document.spaceId && to.isWithin(document.header.path) && to != document.header.path) {
            throw InvalidRequestException("a document cannot move under itself", "pick a path outside it")
        }
        val moves =
            documents
                .lockLiveUnder(
                    document.spaceId,
                    document.header.path,
                ).map {
                    it to
                        it.header.path.movedFrom(
                            document.header.path,
                            to,
                        )
                }
        val all = listOf(document to to) + moves
        requireFree(space, all.map { it.second }, all.map { it.first.id }.toSet())
        return all
    }

    fun moveAlong(
        context: WriteContext,
        moves: List<Pair<Document, DocumentPath>>,
    ): List<RelatedWrite> =
        moves.map { (document, target) ->
            val now = journal.now()
            val revised =
                PendingEdits(
                    documents,
                    journal,
                ).confirm(document).revise(
                    document.header.copy(path = target),
                    document.blocks,
                    now,
                )
            val change = RevisionChange.of(originOf(context), MOVED_ALONG, emptyList(), now)
            val saved = documents.update(revised, Revision.of(revised, change), amended = false)
            journal.confirmed(saved, change)
            journal.record(context, "document.revised", subjectOf(saved), "${saved.header.title}: $MOVED_ALONG")
            RelatedWrite(saved, RelatedChange.MOVED)
        }

    // 휴지통에 넣는 문서 아래의 휴지통 밖 문서는 모두 같은 시각으로 휴지통에 들어간다. 나중에 복원할 때 이 시각으로
    // 함께 들어간 문서와 따로 들어간 문서를 가른다.
    fun trashAlong(
        context: WriteContext,
        document: Document,
        at: Instant,
    ): List<RelatedWrite> =
        documents.lockLiveUnder(document.spaceId, document.header.path).map {
            RelatedWrite(transition(context, it, Along.TRASHED, at), RelatedChange.TRASHED)
        }

    // 이 문서와 함께 휴지통에 들어간 문서를 돌려준다. 돌려주기 전에 이 문서와 그 문서들이 모두 원래 경로로 돌아갈 수
    // 있는지 확인한다.
    fun planRestore(document: Document): List<Document> {
        val together = trashedTogether(document)
        val restoring = listOf(document) + together
        requireFree(document.spaceId, restoring.map { it.header.path }, restoring.map { it.id }.toSet())
        return together
    }

    fun restoreAlong(
        context: WriteContext,
        together: List<Document>,
        at: Instant,
    ): List<RelatedWrite> =
        together.map {
            RelatedWrite(transition(context, it, Along.RESTORED, at), RelatedChange.RESTORED)
        }

    fun trashedTogether(document: Document): List<Document> =
        document.lifecycle.trashedAt
            ?.let { documents.lockTrashedTogether(document.spaceId, document.header.path, it) }
            .orEmpty()

    fun purgeAlong(
        context: WriteContext,
        together: List<Document>,
    ) {
        together.forEach {
            documents.delete(it.id)
            journal.record(context, "document.purged", subjectOf(it), "${it.header.title}: $PURGED_ALONG")
        }
    }

    private fun missingAncestors(
        space: SpaceId,
        path: DocumentPath,
    ): List<DocumentPath> {
        val ancestors = path.ancestors
        if (ancestors.isEmpty()) return emptyList()
        val existing = documents.lockLiveAt(space, ancestors).map { it.header.path }.toSet()
        return ancestors.filter { it !in existing }
    }

    // 옮겨 갈 경로 전체를 조회 한 번으로 확인하고, 경로 목록 순서에서 처음 막힌 경로를 알린다. 잠그지 않는 확인이라
    // 그사이 다른 쓰기가 경로를 차지하면 저장할 때 활성 경로 유일 제약이 막는다.
    private fun requireFree(
        space: SpaceId,
        paths: List<DocumentPath>,
        moving: Set<DocumentId>,
    ) {
        val holders = documents.liveIdsAt(space, paths)
        val taken = paths.firstOrNull { path -> holders[path]?.let { it !in moving } == true }
        if (taken != null) throw PathTakenException(taken)
    }

    private fun transition(
        context: WriteContext,
        document: Document,
        along: Along,
        at: Instant,
    ): Document {
        val moved = along.transition.apply(PendingEdits(documents, journal).confirm(document), at) ?: return document
        val change = RevisionChange.of(originOf(context), along.summary, emptyList(), at).withKind(RevisionKind.TRANSITION)
        val saved = documents.update(moved, Revision.of(moved, change), amended = false)
        journal.confirmed(saved, change)
        journal.record(context, along.transition.kind, subjectOf(saved), "${saved.header.title}: ${along.summary}")
        return saved
    }

    private fun originOf(context: WriteContext): ChangeOrigin = ChangeOrigin(context.access.actor, context.source)

    private fun subjectOf(document: Document): ActivitySubject =
        ActivitySubject(document.spaceId.value, document.id.value, null, document.revision)

    companion object {
        private const val FOLDER_TURNED_DOCUMENT = "폴더를 문서로 바꿈"
        private const val PARENT_CREATED = "하위 문서를 두려고 만듦"
        private const val MOVED_ALONG = "상위 문서와 함께 경로 변경"
        private const val PURGED_ALONG = "상위 문서와 함께 영구 삭제"

        // 아직 문서가 없는 폴더 경로다. 휴지통 밖 문서 경로의 앞부분 중 휴지통 밖 문서가 쓰지 않는 경로를 모은다.
        // 상위 경로가 하위 경로보다 먼저 오게 정렬한다.
        fun missingParents(live: List<DocumentLocation>): List<DocumentLocation> {
            val held = live.toSet()
            return live
                .flatMap { location -> location.path.ancestors.map { DocumentLocation(location.spaceId, it) } }
                .filter { it !in held }
                .distinct()
                .sortedBy { it.path.value }
        }
    }
}

// 다른 문서 때문에 일어나는 휴지통 이동과, 그 리비전에 붙는 요약이다.
private enum class Along(
    val transition: Transition,
    val summary: String,
) {
    TRASHED(Transition.TRASH, "상위 문서와 함께 휴지통으로 이동"),
    RESTORED(Transition.UNTRASH, "상위 문서와 함께 휴지통에서 복원"),
    PARENT_RESTORED(Transition.UNTRASH, "하위 문서와 함께 휴지통에서 복원"),
}
