package xyz.robinjoon.agentdocs.workspace.application.model

import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition

sealed interface LifecycleWriteResult {
    data class Definition(
        val value: LifecycleDefinition,
        val affectedDocuments: List<DocumentId> = emptyList(),
    ) : LifecycleWriteResult

    data class Assignment(
        val value: LifecycleAssignment,
    ) : LifecycleWriteResult
}

data class LifecycleReplayRecord(
    val fingerprint: String,
    val result: LifecycleWriteResult,
)
