package xyz.robinjoon.agentdocs.workspace.application.service

import org.springframework.transaction.annotation.Transactional
import xyz.robinjoon.agentdocs.workspace.application.model.InboxView
import xyz.robinjoon.agentdocs.workspace.application.port.input.InboxItemNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.InboxUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.InboxRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.inbox.InboxItemId
import java.time.Clock
import java.util.UUID

// 삭제된 문서나 호출자가 더는 볼 수 없는 스페이스에 관한 항목은 실패로 처리하지 않고 뺀다. 모든 읽기는 먼저 읽는
// 사람의 로그인 이름 앞으로 온 항목을 그 사람 앞으로 옮긴다. 그래서 로그인 이름이 바뀌어도 항목은 그 사람에게 남는다.
@Transactional
class InboxService(
    private val inbox: InboxRepository,
    private val documents: DocumentRepository,
    private val spaces: SpaceRepository,
    private val clock: Clock,
) : InboxUseCase {
    override fun list(
        access: Access,
        unreadOnly: Boolean,
    ): List<InboxView> {
        if (access.actor.isAgent) return emptyList()
        val items = inbox.list(readerOf(access), unreadOnly, LIMIT, access.spaces)
        val titles =
            documents
                .findHeads(items.map { it.notice.target.documentId }.distinct())
                .filter { access.sees(it.spaceId) }
                .associate { it.id to it.header.title }
        val spacesById = spaces.findByIds(items.map { it.notice.target.spaceId }.toSet()).associateBy { it.id }
        return items.mapNotNull { item ->
            val target = item.notice.target
            val title = titles[target.documentId] ?: return@mapNotNull null
            spacesById[target.spaceId]?.let { InboxView(item, it, title) }
        }
    }

    override fun unreadCount(access: Access): Int = if (access.actor.isAgent) 0 else inbox.countUnread(readerOf(access), access.spaces)

    override fun markRead(
        access: Access,
        id: InboxItemId,
    ) {
        if (access.actor.isAgent) throw InboxItemNotFoundException(id)
        val item = inbox.findForRead(id, readerOf(access), access.spaces) ?: throw InboxItemNotFoundException(id)
        item.markRead(clock.instant())?.let(inbox::update)
    }

    override fun markAllRead(access: Access): Int =
        if (access.actor.isAgent) 0 else inbox.markAllRead(readerOf(access), clock.instant(), access.spaces)

    private fun readerOf(access: Access): UUID {
        val actor = access.actor
        inbox.claim(actor.login.lowercase(), actor.userId)
        return actor.userId
    }

    private companion object {
        const val LIMIT = 200
    }
}
