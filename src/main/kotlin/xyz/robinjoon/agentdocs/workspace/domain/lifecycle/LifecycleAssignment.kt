package xyz.robinjoon.agentdocs.workspace.domain.lifecycle

import java.util.UUID

data class LifecycleAssignment(
    val definitionId: UUID,
    val stateId: UUID,
    val version: Int,
) {
    fun change(
        definitionId: UUID,
        stateId: UUID,
    ): LifecycleAssignment =
        if (this.definitionId == definitionId && this.stateId == stateId) {
            this
        } else {
            LifecycleAssignment(definitionId, stateId, version + 1)
        }
}
