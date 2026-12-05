package xyz.robinjoon.agentdocs.workspace.application.service

import xyz.robinjoon.agentdocs.workspace.application.model.PendingRevision
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.domain.Actor
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import java.time.Instant

// 문서를 잠근 채 호출자의 쓰기 트랜잭션 안에서 부른다.
class PendingEdits(
    private val documents: DocumentRepository,
    private val journal: WriteJournal,
) {
    fun confirm(document: Document): Document = confirm(document, documents.pending(document.id))

    // 확정 전 리비전을 이미 읽은 호출자가 다시 읽지 않게 받는다. 확정 활동은 저장소가 실제로 확정했을 때만 남긴다.
    fun confirm(
        document: Document,
        edit: PendingRevision?,
    ): Document {
        if (edit == null) return document
        val confirmed = documents.confirmPending(document, edit)
        if (confirmed.revision > document.revision) journal.confirmed(confirmed, edit.change)
        return confirmed
    }

    fun continues(
        edit: PendingRevision,
        actor: Actor,
        now: Instant,
    ): Boolean =
        edit.change.origin.actor
            .isSameAuthorAs(actor) && !expired(edit, now)

    fun expired(
        edit: PendingRevision,
        now: Instant,
    ): Boolean =
        !now.isBefore(
            edit.change.period.updatedAt
                .plusSeconds(30),
        ) ||
            !now.isBefore(
                edit.change.period.createdAt
                    .plusSeconds(600),
            )
}
