package xyz.robinjoon.agentdocs.workspace.application.port.output

import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.editsession.EditSession
import java.time.Instant
import java.util.UUID

interface EditSessionRepository {
    fun lock(scope: String)

    fun open(scope: String): EditSession?

    fun inScope(scope: String): List<EditSession>

    fun find(id: UUID): EditSession?

    fun save(session: EditSession): EditSession

    fun list(document: DocumentId): List<EditSession>

    // 열린 세션 중 마지막 활동이 기준 시각 이하인 세션만, 오래 쉰 세션부터 최대 limit개 돌려준다. 사람과 에이전트는
    // 쉬는 시간 한도가 달라 기준 시각을 따로 받는다. 잠그지 않고 읽으므로 호출자는 잠근 뒤 다시 확인해야 한다.
    fun idleOpened(
        humanIdleSince: Instant,
        agentIdleSince: Instant,
        limit: Int,
    ): List<EditSession>

    fun adopt(
        document: DocumentId,
        version: Int,
        batch: UUID,
    ): Boolean

    fun replay(
        scope: String,
        operation: String,
    ): EditSession?

    fun remember(
        scope: String,
        operation: String,
        session: EditSession,
    ): EditSession
}
