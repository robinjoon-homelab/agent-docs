package xyz.robinjoon.agentdocs.workspace.application.model

import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentHeader
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentLifecycle

// 블록을 뺀 문서다. 누가 볼 수 있는지 확인하거나 이름을 보여 줄 때 쓴다. 본문을 읽지도 파싱하지도 않는데, 큰 흐름
// 문서를 느리게 불러오는 원인이 바로 본문이다.
data class DocumentHead(
    val id: DocumentId,
    val header: DocumentHeader,
    val lifecycle: DocumentLifecycle,
) {
    val spaceId: SpaceId get() = header.spaceId

    val version: Int get() = lifecycle.version

    val isTrashed: Boolean get() = lifecycle.trashedAt != null
}
