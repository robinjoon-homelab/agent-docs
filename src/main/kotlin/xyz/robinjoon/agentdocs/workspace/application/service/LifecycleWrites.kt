package xyz.robinjoon.agentdocs.workspace.application.service

import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleDefinitionDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleReplayRecord
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleWriteResult
import xyz.robinjoon.agentdocs.workspace.application.model.OperationKey
import xyz.robinjoon.agentdocs.workspace.application.model.OperationRecord
import xyz.robinjoon.agentdocs.workspace.application.model.OperationResultState
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleReplayStore
import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

internal class LifecycleWrites(
    private val journal: WriteJournal,
    private val results: LifecycleReplayStore,
) {
    fun replay(
        context: WriteContext,
        kind: String,
        fingerprint: String,
    ): LifecycleWriteResult? {
        journal.replayed(context, kind) ?: return null
        val stored = checkNotNull(results.find(key(context))) { "missing lifecycle write result" }
        if (stored.fingerprint != fingerprint) {
            throw InvalidRequestException("opId was already used with different lifecycle input", "use a new opId for each write")
        }
        return stored.result
    }

    fun <T : LifecycleWriteResult> remember(
        context: WriteContext,
        operation: LifecycleOperation,
        target: UUID,
        result: T,
    ): T {
        if (context.operationId != null) {
            journal.remember(context, OperationRecord(operation.kind, target, null, state = OperationResultState.COMPLETED))
            results.save(key(context), LifecycleReplayRecord(operation.fingerprint, result))
        }
        return result
    }

    private fun key(context: WriteContext): OperationKey {
        val actor = context.access.actor
        return OperationKey((actor.agent?.connectionId ?: actor.userId).toString(), requireNotNull(context.operationId))
    }
}

internal data class LifecycleOperation(
    val kind: String,
    val fingerprint: String,
)

internal fun lifecycleSaveFingerprint(
    space: SpaceId,
    draft: LifecycleDefinitionDraft,
    scope: LibraryScope,
): String =
    lifecycleFingerprint(
        listOf(space, draft.id, draft.version, draft.name, draft.startStateId) +
            draft.states.flatMap { listOf(it.id, it.name, it.meaning) } + listOfNotNull(scope.takeIf { it == LibraryScope.GLOBAL }),
    )

internal fun lifecycleFingerprint(fields: List<Any?>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fields.forEach { field ->
        val bytes = field?.toString()?.toByteArray()
        digest.update("${bytes?.size ?: -1}:".toByteArray())
        if (bytes != null) digest.update(bytes)
    }
    return HexFormat.of().formatHex(digest.digest())
}
