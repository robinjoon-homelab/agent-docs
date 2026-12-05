package xyz.robinjoon.agentdocs.workspace.application.port.input

import xyz.robinjoon.agentdocs.workspace.application.model.AssetFile
import xyz.robinjoon.agentdocs.workspace.application.model.DownloadedImage
import xyz.robinjoon.agentdocs.workspace.application.model.UploadedAsset
import xyz.robinjoon.agentdocs.workspace.application.model.UploadedFile
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetId
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug

// 공개 이미지 가져오기는 세 호출로 나뉜다. 입력 어댑터가 같은 context로 replayedImport, download, keepImport를
// 차례로 부른다. 받는 동안에는 DB 연결을 잡지 않는다.
interface AssetUseCase {
    // 20MB까지의 바뀌지 않는 첨부다. 이미지 서명과 선언한 텍스트·PDF 형식을 확인한다.
    fun upload(
        context: WriteContext,
        space: SpaceSlug,
        file: UploadedFile,
        alt: String = "",
    ): UploadedAsset

    // 같은 opId로 이미 끝난 가져오기면 처음 결과를 돌려준다. 아니면 그 스페이스에 쓸 수 있는지 확인하고 null을 돌려준다.
    fun replayedImport(
        context: WriteContext,
        space: SpaceSlug,
    ): UploadedAsset?

    // 공개 이미지를 받아 검증하고 바이트를 저장소에 넣는다. 첨부 행은 아직 만들지 않는다.
    fun download(
        context: WriteContext,
        url: String,
    ): DownloadedImage

    // 받은 이미지를 첨부로 기록하고, 그 주소를 출처로 남긴다.
    fun keepImport(
        context: WriteContext,
        space: SpaceSlug,
        image: DownloadedImage,
        alt: String = "",
    ): UploadedAsset

    fun content(
        access: Access,
        id: AssetId,
    ): AssetFile
}
