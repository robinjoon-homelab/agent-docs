package xyz.robinjoon.agentdocs.workspace.application.port.output

import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import java.util.UUID

interface LifecycleRepository {
    fun list(spaceId: SpaceId): List<LifecycleDefinition>

    fun find(id: UUID): LifecycleDefinition?

    fun lock(id: UUID): LifecycleDefinition?

    fun hasForeignStates(
        definitionId: UUID,
        stateIds: Set<UUID>,
    ): Boolean

    fun add(definition: LifecycleDefinition)

    fun update(definition: LifecycleDefinition)
}
