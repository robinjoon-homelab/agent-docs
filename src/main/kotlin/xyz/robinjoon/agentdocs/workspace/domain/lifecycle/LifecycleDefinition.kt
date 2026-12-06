package xyz.robinjoon.agentdocs.workspace.domain.lifecycle

import xyz.robinjoon.agentdocs.domain.AggregateRoot
import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import java.util.Collections
import java.util.UUID

@AggregateRoot
@ConsistentCopyVisibility
data class LifecycleDefinition private constructor(
    val id: UUID,
    private val location: LifecycleDefinitionLocation,
    val name: String,
    val version: Int,
    val startStateId: UUID,
    val states: List<LifecycleState>,
) {
    init {
        if (name.isBlank() || version < 1) throw InvalidLifecycleException("invalid lifecycle name or version")
        if (states.map(LifecycleState::id).toSet().size != states.size) {
            throw InvalidLifecycleException("lifecycle state identifiers must be unique")
        }
        requireState(startStateId)
    }

    val spaceId: SpaceId? get() = location.spaceId
    val builtIn: Boolean get() = location.builtIn
    val scope: LibraryScope get() = if (spaceId == null) LibraryScope.GLOBAL else LibraryScope.SPACE

    fun requireState(id: UUID): LifecycleState =
        states.firstOrNull { it.id == id } ?: throw InvalidLifecycleException("state is not in this lifecycle definition")

    fun change(
        name: String,
        startStateId: UUID,
        states: List<LifecycleState>,
    ): LifecycleDefinition {
        requireCustom()
        val next = copy(name = name.trim(), startStateId = startStateId, states = snapshot(states))
        if (!next.states.map(LifecycleState::id).containsAll(this.states.map(LifecycleState::id))) {
            throw InvalidLifecycleException("remove a saved state with the lifecycle state removal operation")
        }
        return if (next == this) this else next.copy(version = version + 1)
    }

    fun remove(
        stateId: UUID,
        destinationStateId: UUID?,
    ): LifecycleDefinition {
        requireCustom()
        requireState(stateId)
        if (destinationStateId == stateId) throw InvalidLifecycleException("choose a different destination state")
        destinationStateId?.let(::requireState)
        if (states.size == 1) throw InvalidLifecycleException("the last lifecycle state cannot be removed")
        val start =
            if (stateId == startStateId) {
                destinationStateId ?: throw InvalidLifecycleException("choose a replacement start state")
            } else {
                startStateId
            }
        return copy(version = version + 1, startStateId = start, states = snapshot(states.filter { it.id != stateId }))
    }

    fun requireCustom() {
        if (builtIn) throw InvalidLifecycleException("built-in lifecycle definitions are read-only")
    }

    companion object {
        fun create(
            spaceId: SpaceId?,
            name: String,
            startStateId: UUID,
            states: List<LifecycleState>,
        ): LifecycleDefinition {
            val draft =
                restore(
                    UUID.randomUUID(),
                    LifecycleDefinitionLocation(spaceId, builtIn = false),
                    1,
                    LifecycleDefinitionContent(name, startStateId, states),
                )
            val freshIds = draft.states.associate { it.id to UUID.randomUUID() }
            return draft.copy(
                startStateId = freshIds.getValue(startStateId),
                states = snapshot(draft.states.map { it.copy(id = freshIds.getValue(it.id)) }),
            )
        }

        internal fun restore(
            id: UUID,
            location: LifecycleDefinitionLocation,
            version: Int,
            content: LifecycleDefinitionContent,
        ): LifecycleDefinition =
            LifecycleDefinition(id, location, content.name.trim(), version, content.startStateId, snapshot(content.states))

        private fun snapshot(states: List<LifecycleState>): List<LifecycleState> = Collections.unmodifiableList(states.toList())
    }
}

internal data class LifecycleDefinitionLocation(
    val spaceId: SpaceId?,
    val builtIn: Boolean,
) {
    init {
        require(!builtIn || spaceId == null) { "built-in definitions are shared" }
    }
}

internal data class LifecycleDefinitionContent(
    val name: String,
    val startStateId: UUID,
    val states: List<LifecycleState>,
)
