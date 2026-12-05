package xyz.robinjoon.agentdocs.workspace.application.service

import org.springframework.transaction.annotation.Transactional
import xyz.robinjoon.agentdocs.workspace.application.model.MobileMemoTarget
import xyz.robinjoon.agentdocs.workspace.application.model.NavigationDocument
import xyz.robinjoon.agentdocs.workspace.application.model.NavigationPage
import xyz.robinjoon.agentdocs.workspace.application.model.OperationRecord
import xyz.robinjoon.agentdocs.workspace.application.model.OperationResultState
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.LegacyOperationException
import xyz.robinjoon.agentdocs.workspace.application.port.input.NavigationUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.SpaceNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.NavigationCatalog
import xyz.robinjoon.agentdocs.workspace.application.port.output.PersonalDocumentStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentPath
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug

@Transactional(readOnly = true)
class NavigationService(
    private val personal: PersonalDocumentStore,
    private val catalog: NavigationCatalog,
    private val documents: DocumentRepository,
    private val spaces: SpaceRepository,
    private val journal: WriteJournal,
) : NavigationUseCase {
    override fun mobileTarget(
        access: Access,
        space: String,
        path: String,
    ): MobileMemoTarget? {
        val slug = SpaceSlug(space)
        val target = spaces.findBySlug(slug)?.takeIf { access.sees(it.id) } ?: throw SpaceNotFoundException(slug)
        val document = documents.findByPath(target.id, DocumentPath(path))?.takeUnless { it.isTrashed } ?: return null
        return MobileMemoTarget(document.id, document.version, document.blocks)
    }

    override fun isFavorite(
        access: Access,
        id: DocumentId,
    ): Boolean {
        readable(access, id)
        return personal.list(access.actor.userId).any { it.documentId == id && it.favoriteAt != null }
    }

    override fun recent(
        access: Access,
        limit: Int,
    ): NavigationPage = catalog.recent(access.actor.userId, visibleSpaces(access), pageSize(limit))

    override fun favorites(
        access: Access,
        limit: Int,
    ): NavigationPage = catalog.favorites(access.actor.userId, visibleSpaces(access), pageSize(limit))

    @Transactional
    override fun recordView(
        context: WriteContext,
        id: DocumentId,
    ) {
        write(context, id, "navigation.view") {
            personal.recordView(context.access.actor.userId, id, journal.now())
        }
    }

    @Transactional
    override fun favorite(
        context: WriteContext,
        id: DocumentId,
        enabled: Boolean,
    ) {
        write(context, id, if (enabled) "navigation.favorite" else "navigation.unfavorite") {
            personal.favorite(context.access.actor.userId, id, journal.now().takeIf { enabled })
        }
    }

    private fun write(
        context: WriteContext,
        id: DocumentId,
        kind: String,
        change: () -> Unit,
    ) {
        val previous = journal.replayed(context, kind)
        if (previous != null) {
            return replay(context.access, id, previous)
        }
        // 동시에 실행되는 영구 삭제가 operationId가 있는 쓰기의 완료 기록을 봐야 그 기록의 마지막 스페이스를 남길 수
        // 있다.
        readable(context.access, id, forUpdate = context.operationId != null)
        change()
        journal.remember(context, OperationRecord(kind, id.value, null, state = OperationResultState.COMPLETED))
    }

    private fun replay(
        access: Access,
        requested: DocumentId,
        record: OperationRecord,
    ) {
        // 완료된 탐색 쓰기에는 버릴 본문이 없다. 그래도 확인 응답을 돌려줄지는 현재 스페이스나 마지막 스페이스로
        // 정한다.
        if (!access.isOwner) {
            val space = documents.findHead(DocumentId(record.target))?.spaceId ?: record.purgedFrom
            if (space == null || !access.sees(space)) throw DocumentNotFoundException(requested)
        }
        if (record.state != OperationResultState.COMPLETED) throw LegacyOperationException(record)
    }

    override fun backlinks(
        access: Access,
        id: DocumentId,
        limit: Int,
    ): NavigationPage {
        readable(access, id)
        return page(catalog.linkingTo(id, visibleSpaces(access)), limit)
    }

    private fun visibleSpaces(access: Access): Set<SpaceId> =
        spaces
            .findAll()
            .filter { access.sees(it.id) }
            .map { it.id }
            .toSet()

    // operationId가 있는 쓰기는 잠그는 읽기를 그대로 쓴다. 일반 읽기만 본문을 건너뛴다.
    private fun readable(
        access: Access,
        id: DocumentId,
        forUpdate: Boolean = false,
    ) {
        val space =
            if (forUpdate) {
                documents.findByIdForUpdate(id)?.takeUnless { it.isTrashed }?.spaceId
            } else {
                documents.findHead(id)?.takeUnless { it.isTrashed }?.spaceId
            }
        if (space == null || !access.sees(space)) throw DocumentNotFoundException(id)
    }

    private fun page(
        entries: List<NavigationDocument>,
        limit: Int,
    ): NavigationPage = NavigationPage(entries.take(pageSize(limit)), entries.size)

    private fun pageSize(limit: Int): Int = limit.coerceIn(1, MAX_PAGE)

    private companion object {
        const val MAX_PAGE = 1000
    }
}
