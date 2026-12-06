package xyz.robinjoon.agentdocs.access.application.service

import org.springframework.transaction.annotation.Transactional
import xyz.robinjoon.agentdocs.access.application.model.Caller
import xyz.robinjoon.agentdocs.access.application.model.UploadToken
import xyz.robinjoon.agentdocs.access.application.port.input.CallerUseCase
import xyz.robinjoon.agentdocs.access.application.port.output.ConnectionRepository
import xyz.robinjoon.agentdocs.access.application.port.output.UserRepository
import xyz.robinjoon.agentdocs.access.domain.TokenHash
import xyz.robinjoon.agentdocs.access.domain.connection.ConnectionId
import xyz.robinjoon.agentdocs.access.domain.user.Allowlist
import xyz.robinjoon.agentdocs.access.domain.user.UserRole
import java.time.Clock

// Runs on every agent request, so the stored connection, not a cached copy, decides: a revoked or narrowed connection
// takes effect immediately.
@Transactional(readOnly = true)
class CallerService(
    private val connections: ConnectionRepository,
    private val users: UserRepository,
    private val clock: Clock,
    private val allowlist: Allowlist,
    private val cliClientId: String? = null,
) : CallerUseCase {
    @Transactional
    override fun callerFor(token: String): Caller? {
        if (!token.startsWith(Tokens.ACCESS) && !token.startsWith(Tokens.SCRIPT)) return null
        val now = clock.instant()
        val connection = connections.findByAccessHash(TokenHash.of(token))?.takeIf { it.acceptsAccessAt(now) } ?: return null
        val user = users.findById(connection.owner.userId) ?: return null
        if (allowlist.roleOf(user.account.login) != UserRole.OWNER) return null
        if (connection.used(now) != null) connections.recordUse(connection.id, now)
        return Callers.agent(connection, user.account.login, cliClientId)
    }

    override fun callerForUpload(token: String): Caller? {
        val id = UploadToken.connectionOf(token) ?: return null
        val connection = connections.findById(ConnectionId(id))?.takeIf { it.isActiveAt(clock.instant()) } ?: return null
        val user = users.findById(connection.owner.userId) ?: return null
        if (allowlist.roleOf(user.account.login) != UserRole.OWNER) return null
        return Callers.agent(connection, user.account.login, cliClientId)
    }
}
