package xyz.robinjoon.agentdocs.workspace.domain.thread

import xyz.robinjoon.agentdocs.workspace.domain.document.Block

// 흐름 댓글 비교용으로 준비한 리비전 하나의 블록이다. 디자인 모델과 그 색인, 거기서 그린 장면은 한 요청에서 같은
// 블록과 비교하는 댓글이 몇 개든 필요할 때 한 번만 만든다.
class FlowAnchorBlocks(
    val blocks: List<Block>,
) {
    internal val designs: DesignRevision by lazy { DesignRevision(blocks) }
}
