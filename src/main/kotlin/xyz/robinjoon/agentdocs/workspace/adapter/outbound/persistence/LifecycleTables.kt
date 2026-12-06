package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID

internal object LifecycleDefinitionsTable : Table("lifecycle_definitions") {
    val id = javaUUID("id")
    val spaceId = javaUUID("space_id").nullable()
    val builtIn = bool("built_in")
    val name = text("definition_name")
    val version = integer("version")
    val startStateId = javaUUID("start_state_id")

    override val primaryKey = PrimaryKey(id)
}

internal object LifecycleStatesTable : Table("lifecycle_states") {
    val id = javaUUID("id")
    val definitionId = javaUUID("definition_id")
    val position = integer("state_position")
    val name = text("state_name")
    val meaning = text("state_meaning")

    override val primaryKey = PrimaryKey(id)
}

internal object LifecycleAssignmentsTable : Table("lifecycle_assignments") {
    val documentId = javaUUID("document_id")
    val definitionId = javaUUID("definition_id")
    val stateId = javaUUID("state_id")
    val version = integer("version")

    override val primaryKey = PrimaryKey(documentId)
}

internal object LifecycleWriteResultsTable : Table("lifecycle_write_results") {
    val writer = varchar("writer", 60)
    val operationId = varchar("operation_id", 100)
    val fingerprint = varchar("fingerprint", 64)
    val payload = text("payload")

    override val primaryKey = PrimaryKey(writer, operationId)
}
