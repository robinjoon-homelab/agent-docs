package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleReplayRecord
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleWriteResult
import xyz.robinjoon.agentdocs.workspace.application.model.OperationKey
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleReplayStore
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinitionContent
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinitionLocation
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleState
import java.util.UUID

class ExposedLifecycleReplayStore : LifecycleReplayStore {
    private val json = JsonMapper.builder().build()

    override fun find(key: OperationKey): LifecycleReplayRecord? {
        val row =
            LifecycleWriteResultsTable
                .selectAll()
                .where { (LifecycleWriteResultsTable.writer eq key.writer) and (LifecycleWriteResultsTable.operationId eq key.operationId) }
                .singleOrNull() ?: return null
        return LifecycleReplayRecord(
            row[LifecycleWriteResultsTable.fingerprint],
            decode(json.readTree(row[LifecycleWriteResultsTable.payload])),
        )
    }

    override fun save(
        key: OperationKey,
        record: LifecycleReplayRecord,
    ) {
        LifecycleWriteResultsTable.insert {
            it[writer] = key.writer
            it[operationId] = key.operationId
            it[fingerprint] = record.fingerprint
            it[payload] = json.writeValueAsString(encode(record.result))
        }
    }

    private fun encode(result: LifecycleWriteResult): Map<String, Any?> =
        when (result) {
            is LifecycleWriteResult.Assignment -> {
                mapOf(
                    "kind" to "assignment",
                    "definitionId" to result.value.definitionId,
                    "stateId" to result.value.stateId,
                    "version" to result.value.version,
                )
            }

            is LifecycleWriteResult.Definition -> {
                encodeDefinition(result)
            }
        }

    private fun encodeDefinition(result: LifecycleWriteResult.Definition): Map<String, Any?> {
        val value = result.value
        return mapOf(
            "kind" to "definition",
            "id" to value.id,
            "spaceId" to value.spaceId?.value,
            "builtIn" to value.builtIn,
            "name" to value.name,
            "version" to value.version,
            "startStateId" to value.startStateId,
            "states" to value.states,
            "affectedDocuments" to result.affectedDocuments.map(DocumentId::value),
        )
    }

    private fun decode(node: JsonNode): LifecycleWriteResult =
        when (node.text("kind")) {
            "assignment" -> {
                LifecycleWriteResult.Assignment(
                    LifecycleAssignment(node.uuid("definitionId"), node.uuid("stateId"), node.path("version").intValue()),
                )
            }

            "definition" -> {
                decodeDefinition(node)
            }

            else -> {
                error("Unknown lifecycle replay result")
            }
        }

    private fun decodeDefinition(node: JsonNode): LifecycleWriteResult.Definition {
        val definition =
            LifecycleDefinition.restore(
                node.uuid("id"),
                LifecycleDefinitionLocation(
                    node.optionalText("spaceId")?.let { SpaceId(UUID.fromString(it)) },
                    node.path("builtIn").asBoolean(false),
                ),
                node.path("version").intValue(),
                LifecycleDefinitionContent(
                    node.text("name"),
                    node.uuid("startStateId"),
                    node.path("states").values().map { LifecycleState(it.uuid("id"), it.text("name"), it.text("meaning")) },
                ),
            )
        return LifecycleWriteResult.Definition(
            definition,
            node.path("affectedDocuments").values().map { DocumentId(UUID.fromString(it.stringValue())) },
        )
    }

    private fun JsonNode.uuid(field: String): UUID = UUID.fromString(text(field))
}
