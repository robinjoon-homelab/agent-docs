package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.notInList
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleRepository
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.InvalidLifecycleException
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinitionContent
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinitionLocation
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleState
import java.util.UUID

class ExposedLifecycleRepository : LifecycleRepository {
    override fun list(spaceId: SpaceId): List<LifecycleDefinition> =
        definitions()
            .where { (LifecycleDefinitionsTable.spaceId eq spaceId.value) or LifecycleDefinitionsTable.spaceId.isNull() }
            .orderBy(
                LifecycleDefinitionsTable.name to SortOrder.ASC,
                LifecycleDefinitionsTable.id to SortOrder.ASC,
                LifecycleStatesTable.position to SortOrder.ASC,
            ).groupBy { it[LifecycleDefinitionsTable.id] }
            .values
            .map(::definitionOf)

    override fun find(id: UUID): LifecycleDefinition? =
        definitions()
            .where { LifecycleDefinitionsTable.id eq id }
            .orderBy(LifecycleStatesTable.position)
            .toList()
            .takeIf { it.isNotEmpty() }
            ?.let(::definitionOf)

    override fun lock(id: UUID): LifecycleDefinition? {
        LifecycleDefinitionsTable
            .selectAll()
            .where { LifecycleDefinitionsTable.id eq id }
            .forUpdate()
            .singleOrNull() ?: return null
        return find(id)
    }

    override fun hasForeignStates(
        definitionId: UUID,
        stateIds: Set<UUID>,
    ): Boolean =
        LifecycleStatesTable
            .selectAll()
            .where { (LifecycleStatesTable.id inList stateIds) and (LifecycleStatesTable.definitionId neq definitionId) }
            .limit(1)
            .any()

    override fun add(definition: LifecycleDefinition) {
        LifecycleDefinitionsTable.insert {
            it[id] = definition.id
            it[spaceId] = definition.spaceId?.value
            it[builtIn] = definition.builtIn
            it[name] = definition.name
            it[version] = definition.version
            it[startStateId] = definition.startStateId
        }
        saveStates(definition)
    }

    override fun update(definition: LifecycleDefinition) {
        LifecycleDefinitionsTable.update({ LifecycleDefinitionsTable.id eq definition.id }) {
            it[name] = definition.name
            it[version] = definition.version
            it[startStateId] = definition.startStateId
        }
        saveStates(definition)
        val retainedIds = definition.states.map(LifecycleState::id)
        LifecycleStatesTable.deleteWhere {
            (definitionId eq definition.id) and (id notInList retainedIds)
        }
    }

    private fun saveStates(definition: LifecycleDefinition) {
        val existing =
            LifecycleStatesTable
                .selectAll()
                .where { LifecycleStatesTable.definitionId eq definition.id }
                .map { it[LifecycleStatesTable.id] }
                .toSet()
        definition.states.forEachIndexed { index, state ->
            if (state.id in existing) {
                updateState(state, index)
            } else {
                addState(definition.id, state, index)
            }
        }
    }

    private fun updateState(
        state: LifecycleState,
        index: Int,
    ) {
        LifecycleStatesTable.update({ LifecycleStatesTable.id eq state.id }) {
            it[position] = index
            it[name] = state.name
            it[meaning] = state.meaning
        }
    }

    private fun addState(
        definition: UUID,
        state: LifecycleState,
        index: Int,
    ) {
        try {
            LifecycleStatesTable.insert {
                it[id] = state.id
                it[definitionId] = definition
                it[position] = index
                it[name] = state.name
                it[meaning] = state.meaning
            }
        } catch (exception: ExposedSQLException) {
            if (exception.isUniqueViolation()) throw InvalidLifecycleException("a lifecycle state identifier is already used", exception)
            throw exception
        }
    }

    private fun definitions() =
        LifecycleDefinitionsTable
            .join(LifecycleStatesTable, JoinType.INNER, LifecycleDefinitionsTable.id, LifecycleStatesTable.definitionId)
            .selectAll()

    private fun definitionOf(rows: List<ResultRow>): LifecycleDefinition {
        val row = rows.first()
        return LifecycleDefinition.restore(
            row[LifecycleDefinitionsTable.id],
            LifecycleDefinitionLocation(row[LifecycleDefinitionsTable.spaceId]?.let(::SpaceId), row[LifecycleDefinitionsTable.builtIn]),
            row[LifecycleDefinitionsTable.version],
            LifecycleDefinitionContent(
                row[LifecycleDefinitionsTable.name],
                row[LifecycleDefinitionsTable.startStateId],
                rows.map { LifecycleState(it[LifecycleStatesTable.id], it[LifecycleStatesTable.name], it[LifecycleStatesTable.meaning]) },
            ),
        )
    }
}
