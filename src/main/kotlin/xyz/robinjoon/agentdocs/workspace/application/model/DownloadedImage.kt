package xyz.robinjoon.agentdocs.workspace.application.model

import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetContent
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetOrigin

// 받아서 검증하고 저장소에 넣은 원격 이미지다. 아직 첨부 행은 없다. 바이트는 저장소에 있어 들고 다니지 않는다.
// 출처는 바이트를 넣기 전에 만들어, 이름이 잘못된 주소는 저장소에 아무것도 남기지 않고 거절한다.
data class DownloadedImage(
    val content: AssetContent,
    val origin: AssetOrigin,
)
