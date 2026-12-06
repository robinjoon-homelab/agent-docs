package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web

import tools.jackson.databind.JsonNode
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleAssignmentView
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleAttachDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleBoard
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleDefinitionDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleMoveDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalImpact
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalResult
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleState
import java.util.UUID

internal object LifecycleJson {
    fun definition(value: LifecycleDefinition): Map<String, Any> =
        mapOf(
            "id" to value.id,
            "name" to value.name,
            "version" to value.version,
            "builtIn" to value.builtIn,
            "scope" to value.scope.wire,
            "startStateId" to value.startStateId,
            "states" to value.states.map(::state),
        )

    fun state(value: LifecycleState): Map<String, Any> = mapOf("id" to value.id, "name" to value.name, "meaning" to value.meaning)

    fun board(value: LifecycleBoard): Map<String, Any> =
        mapOf(
            "definition" to definition(value.definition),
            "cards" to
                value.cards.map {
                    mapOf(
                        "id" to it.id.value,
                        "title" to it.title,
                        "stateId" to it.stateId,
                        "version" to it.version,
                        "editable" to it.editable,
                        "excerpt" to it.excerpt.orEmpty(),
                    )
                },
        )

    fun assignment(value: LifecycleAssignment): Map<String, Any> =
        mapOf("definitionId" to value.definitionId, "stateId" to value.stateId, "version" to value.version)

    fun assignment(value: LifecycleAssignmentView): Map<String, Any> =
        assignment(value.assignment) + mapOf("definition" to definition(value.definition))

    fun impact(value: LifecycleRemovalImpact): Map<String, Any> =
        mapOf(
            "affectedCount" to value.affectedCount,
            "destinations" to value.destinations.map(::state),
            "impactToken" to value.impactToken,
        )

    fun removed(value: LifecycleRemovalResult): Map<String, Any> = definition(value.definition) + mapOf("movedCount" to value.movedCount)

    fun draft(body: JsonNode): LifecycleDefinitionDraft {
        Wire.requireObject(body)
        val states = body.get("states")?.takeIf(JsonNode::isArray) ?: throw InvalidRequestException("states must be an array")
        return LifecycleDefinitionDraft(
            Wire.optionalId(body, "id"),
            Wire.optionalVersion(body, "baseVersion"),
            Wire.required(body, "name"),
            Wire.requiredId(body, "startStateId"),
            states.values().map(::readState),
            LibraryScopeJson.read(body),
        )
    }

    fun attach(body: JsonNode): LifecycleAttachDraft {
        Wire.requireObject(body)
        return LifecycleAttachDraft(
            Wire.requiredId(body, "definitionId"),
            Wire.requiredVersion(body, "definitionVersion"),
            Wire.requiredId(body, "stateId"),
            Wire.requiredVersion(body, "documentVersion"),
            Wire.optionalVersion(body, "expectedVersion"),
        )
    }

    fun move(body: JsonNode): LifecycleMoveDraft {
        Wire.requireObject(body)
        return LifecycleMoveDraft(
            Wire.requiredId(body, "definitionId"),
            Wire.requiredVersion(body, "definitionVersion"),
            Wire.requiredId(body, "expectedStateId"),
            Wire.requiredId(body, "destinationId"),
            Wire.requiredVersion(body, "version"),
        )
    }

    fun removal(
        stateId: UUID,
        body: JsonNode,
    ): LifecycleRemovalDraft {
        Wire.requireObject(body)
        val count = body.get("expectedAffectedCount")?.takeUnless(JsonNode::isNull)
        if (count != null && (!count.isInt || count.intValue() < 0)) {
            throw InvalidRequestException("expectedAffectedCount must be a nonnegative integer")
        }
        return LifecycleRemovalDraft(
            stateId,
            Wire.requiredVersion(body, "version"),
            Wire.optionalId(body, "destinationId"),
            count?.intValue(),
            impactToken(body),
        )
    }

    private fun impactToken(body: JsonNode): String =
        Wire.optional(body, "impactToken")?.takeIf(String::isNotBlank)
            ?: throw InvalidRequestException("impactToken is required", "read removalImpact and send its impactToken")

    private fun readState(node: JsonNode): LifecycleState {
        Wire.requireObject(node)
        return LifecycleState(
            Wire.requiredId(node, "id"),
            Wire.required(node, "name"),
            Wire.required(node, "meaning"),
        )
    }
}
