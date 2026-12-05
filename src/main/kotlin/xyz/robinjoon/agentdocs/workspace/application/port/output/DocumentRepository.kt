package xyz.robinjoon.agentdocs.workspace.application.port.output

import xyz.robinjoon.agentdocs.workspace.application.model.DocumentFilter
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentHead
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentListing
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentLocation
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentPath
import xyz.robinjoon.agentdocs.workspace.domain.document.history.Revision
import java.time.Instant

// 문서는 리비전 이력과 함께 저장한다. 모든 쓰기는 그 쓰기가 만든 리비전을 함께 넘기므로 현재 상태와 이력이 어긋날 수
// 없다.
interface DocumentRepository {
    fun nameRevision(
        id: DocumentId,
        revision: Int,
        name: String?,
    )

    // 같은 스페이스에서 휴지통 밖의 다른 문서가 같은 경로를 쓰고 있으면 PathTakenException으로 실패한다.
    fun add(
        document: Document,
        revision: Revision,
    ): Document

    // 잠근 문서를 쓰고, 바뀌지 않는 이력을 덧붙인다. 확정 전 스냅숏만 교체할 수 있다.
    fun update(
        document: Document,
        revision: Revision,
        amended: Boolean,
    ): Document

    fun pending(id: DocumentId): Revision?

    fun savePending(
        document: Document,
        revision: Revision,
    ): Document

    fun confirmPending(document: Document): Document

    fun expiredPending(now: Instant): List<DocumentId>

    fun lockTrashedUnder(
        space: SpaceId,
        path: DocumentPath,
    ): List<Document>

    fun findById(id: DocumentId): Document?

    // ID 순서를 지키고, 없는 ID는 건너뛴다.
    fun findByIds(ids: List<DocumentId>): List<Document>

    // 블록을 뺀 문서다. 접근 권한만 확인하거나 문서의 위치와 이름만 보여 주는 호출자가 쓴다.
    fun findHead(id: DocumentId): DocumentHead?

    // ID 순서를 지키고, 없는 ID는 건너뛴다.
    fun findHeads(ids: List<DocumentId>): List<DocumentHead>

    // 트랜잭션이 끝날 때까지 문서를 잠가, 한 문서의 쓰기가 하나씩 차례로 적용되게 한다.
    fun findByIdForUpdate(id: DocumentId): Document?

    fun findByPath(
        space: SpaceId,
        path: DocumentPath,
    ): Document?

    // 주어진 경로에 있는 휴지통 밖 문서를 잠가서 돌려준다. 어떤 문서 아래에 쓰려면 먼저 그 문서를 잠그므로, 다른
    // 쓰기가 옮기거나 휴지통에 넣고 있는 상위 문서 아래에는 아무것도 추가되지 않는다.
    fun lockLiveAt(
        space: SpaceId,
        paths: List<DocumentPath>,
    ): List<Document>

    // 그 경로 아래에 있는 휴지통 밖 문서를 잠가서 돌려준다. 그 경로의 문서 자체는 빼고, 얕은 경로부터 돌려준다.
    fun lockLiveUnder(
        space: SpaceId,
        path: DocumentPath,
    ): List<Document>

    // 그 경로 아래에서 같은 시각에 휴지통에 들어간 문서, 즉 그 경로의 문서와 함께 휴지통에 들어간 문서를 잠가서
    // 돌려준다. 얕은 경로부터 돌려준다.
    fun lockTrashedTogether(
        space: SpaceId,
        path: DocumentPath,
        trashedAt: Instant,
    ): List<Document>

    // 그 경로에서 가장 마지막에 휴지통에 들어간 문서를 잠가서 돌려준다.
    fun lockLastTrashedAt(
        space: SpaceId,
        path: DocumentPath,
    ): Document?

    // 모든 스페이스에서 휴지통 밖 문서가 각각 어디에 있는지 돌려준다.
    fun livePaths(): List<DocumentLocation>

    // 최근 변경부터 돌려준다.
    fun list(
        spaces: Set<SpaceId>,
        filter: DocumentFilter,
        limit: Int,
    ): List<DocumentListing>

    fun trashedBefore(cutoff: Instant): List<DocumentId>

    // 문서와 그 리비전, 이 문서에만 딸린 나머지를 모두 지운다. 첨부는 남긴다.
    fun delete(id: DocumentId)
}
