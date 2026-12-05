package xyz.robinjoon.agentdocs.workspace.application.port.output

import xyz.robinjoon.agentdocs.workspace.application.model.NavigationDocument
import xyz.robinjoon.agentdocs.workspace.application.model.NavigationPage
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import java.util.UUID

interface NavigationCatalog {
    // 주어진 스페이스의 휴지통 밖 문서 가운데 사용자가 본 문서를 돌려준다. 보관된 스페이스도 포함하고, 최근에 본
    // 순서로, 같으면 문서 ID 순서로 정렬한다. 총수는 페이지와 같은 읽기 시점의 해당 문서를 모두 센다. 돌려주는 문서는
    // 앞에서부터 limit개이며, limit은 1 이상이어야 한다.
    fun recent(
        userId: UUID,
        spaces: Set<SpaceId>,
        limit: Int,
    ): NavigationPage

    // recent와 같되, 즐겨찾기한 문서를 최근에 즐겨찾기한 순서로 돌려준다.
    fun favorites(
        userId: UUID,
        spaces: Set<SpaceId>,
        limit: Int,
    ): NavigationPage

    fun linkingTo(
        target: DocumentId,
        spaces: Set<SpaceId>,
    ): List<NavigationDocument>
}
