package xyz.robinjoon.agentdocs.workspace.application.service

import xyz.robinjoon.agentdocs.workspace.application.model.ThreadView
import xyz.robinjoon.agentdocs.workspace.application.port.output.RevisionCatalog
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.thread.Anchor
import xyz.robinjoon.agentdocs.workspace.domain.thread.FlowAnchorBlocks
import xyz.robinjoon.agentdocs.workspace.domain.thread.FlowAnchorTarget

// 한 요청에 담긴 댓글의 흐름 대상을 구한다. 앵커를 단 리비전이 필요한 것은 블록 전체 앵커뿐이므로, 그 경우에만 여기서
// 리비전을 읽어 블록으로 도메인에 넘긴다. 문서와 리비전은 각각 한 번만 읽고 준비해, 비교하는 모든 댓글이 함께 쓴다.
internal class FlowCommentTargets(
    private val revisions: RevisionCatalog,
) {
    private val earlier = HashMap<Pair<DocumentId, Int>, FlowAnchorBlocks>()
    private val current = HashMap<DocumentId, FlowAnchorBlocks>()

    fun of(
        view: ThreadView,
        document: Document,
    ): ThreadView {
        val anchor = view.thread.location.anchor
        val target =
            if (anchor is Anchor.Whole) {
                FlowAnchorTarget.of(anchor, earlier(document.id, view.thread.location.anchoredRevision), current(document))
            } else {
                FlowAnchorTarget.UNCHANGED
            }
        return view.copy(target = target, targetVersion = document.version)
    }

    private fun earlier(
        document: DocumentId,
        revision: Int,
    ): FlowAnchorBlocks =
        earlier.getOrPut(document to revision) {
            FlowAnchorBlocks(
                revisions
                    .find(document, revision)
                    ?.content
                    ?.blocks
                    .orEmpty(),
            )
        }

    private fun current(document: Document): FlowAnchorBlocks = current.getOrPut(document.id) { FlowAnchorBlocks(document.blocks) }
}
