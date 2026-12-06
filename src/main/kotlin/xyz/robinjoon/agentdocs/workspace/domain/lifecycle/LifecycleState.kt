package xyz.robinjoon.agentdocs.workspace.domain.lifecycle

import java.util.UUID

data class LifecycleState(
    val id: UUID,
    val name: String,
    val meaning: String,
) {
    init {
        if (name.isBlank() || meaning.isBlank()) throw InvalidLifecycleException("state name and meaning are required")
    }
}

class InvalidLifecycleException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
