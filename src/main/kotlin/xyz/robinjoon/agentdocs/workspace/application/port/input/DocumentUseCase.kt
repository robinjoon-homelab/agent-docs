package xyz.robinjoon.agentdocs.workspace.application.port.input

import xyz.robinjoon.agentdocs.workspace.application.model.BlockRestore
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentDraft
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentWrite
import xyz.robinjoon.agentdocs.workspace.application.model.HeaderChange
import xyz.robinjoon.agentdocs.workspace.application.model.RevisionLabel
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.document.edit.EditOperation
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadId

// 쓰기는 문서를 잠그고 편집 권한을 요구한다. 내용 버전과 바뀌지 않는 이력은 따로 올라간다.
interface DocumentUseCase {
    fun upgradeFlow(
        context: WriteContext,
        id: DocumentId,
        baseVersion: Int,
    ): DocumentWrite

    fun create(
        context: WriteContext,
        space: SpaceSlug,
        draft: DocumentDraft,
    ): DocumentWrite

    // baseVersion이 맞을 때만 본문 전체를 바꾼다. 낡은 버전으로 쓰면 현재 내용을 돌려준다.
    fun save(
        context: WriteContext,
        id: DocumentId,
        baseVersion: Int,
        blocks: List<Block>,
    ): DocumentWrite

    // 작업을 모두 적용하거나 하나도 적용하지 않는다. 확인할 블록이 읽은 뒤 바뀌었으면 편집 전체가
    // EditConflictException으로 실패한다. answering을 주면 새 리비전을 같은 문서의 그 스레드에 잇는다.
    fun edit(
        context: WriteContext,
        id: DocumentId,
        operations: List<EditOperation>,
        answering: ThreadId?,
    ): DocumentWrite

    // 현재 내용 버전을 요구한다. 새 경로가 문서 자신의 경로 아래면 실패하고, 문서나 그 아래 문서가 이미 쓰이는
    // 경로로 가게 되면 그 경로를 담은 PathTakenException으로 실패한다.
    fun changeHeader(
        context: WriteContext,
        id: DocumentId,
        change: HeaderChange,
    ): DocumentWrite

    fun trash(
        context: WriteContext,
        id: DocumentId,
    ): DocumentWrite

    fun untrash(
        context: WriteContext,
        id: DocumentId,
    ): DocumentWrite

    // 소유자만, 이미 휴지통에 있는 문서에만 쓸 수 있다.
    fun purge(
        context: WriteContext,
        id: DocumentId,
    )

    // 예전 리비전의 블록과 제목을 새 리비전으로 쓴다. 이력을 되감지 않는다. baseVersion은 꼭 줘야 하고 현재 내용
    // 버전과 같아야 한다.
    fun restore(
        context: WriteContext,
        id: DocumentId,
        revision: Int,
        baseVersion: Int?,
    ): DocumentWrite

    fun nameRevision(
        context: WriteContext,
        id: DocumentId,
        revision: Int,
        name: String,
    ): RevisionLabel

    fun restoreBlock(
        context: WriteContext,
        id: DocumentId,
        request: BlockRestore,
    ): DocumentWrite

    // 휴지통에 30일 동안 있던 문서를 지우고, 지운 개수를 돌려준다.
    fun purgeExpiredTrash(): Int

    fun finalizeEdits(
        context: WriteContext,
        id: DocumentId,
        baseVersion: Int,
    ): DocumentWrite

    // 만료된 확정 전 편집이 있는 문서를 문서 ID 순서로, after 다음부터 한 묶음 고른다. after가 null이면 처음부터
    // 본다. 잠그지 않으므로 확정은 finalizeExpiredEdit이 문서마다 따로 한다.
    fun expiredEdits(after: DocumentId?): List<DocumentId>

    // 문서를 잠그고 확정 전 편집이 아직 만료 상태일 때만 확정한다. 확정했으면 true다. 다른 쓰기가 문서를 잠그고 있으면
    // 기다리지 않고 false를 돌려주며, 다음 차례에 다시 고른다.
    fun finalizeExpiredEdit(id: DocumentId): Boolean

    // 문서가 없는 폴더 경로마다 소유자 로그인을 가진 사람 이름으로 빈 문서를 만들고, 만든 문서를 돌려준다. 이미
    // 문서가 있는 경로는 건드리지 않으므로 다시 돌려도 더 만들지 않는다.
    fun fillMissingParents(owner: Access): List<Document>
}
