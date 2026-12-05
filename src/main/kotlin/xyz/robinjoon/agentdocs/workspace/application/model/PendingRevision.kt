package xyz.robinjoon.agentdocs.workspace.application.model

import xyz.robinjoon.agentdocs.workspace.domain.document.history.RevisionChange

// 본문을 뺀 확정 전 리비전이다. 이어 쓸지, 만료됐는지 가르고 확정 활동을 남기는 데는 번호·버전·변경 정보만 있으면
// 된다. 큰 문서에서 본문을 읽고 파싱하는 비용이 확정 한 번에 여러 번 들던 것을 없앤다.
data class PendingRevision(
    val number: Int,
    val version: Int,
    val change: RevisionChange,
)
