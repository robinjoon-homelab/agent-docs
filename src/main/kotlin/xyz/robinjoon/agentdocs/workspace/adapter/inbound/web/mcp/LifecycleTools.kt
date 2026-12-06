package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.mcp

import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.LifecycleJson
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.McpToolResult
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.Wire
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleSelection
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.LifecycleUseCase
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug

class LifecyclesReadTool(
    private val lifecycles: LifecycleUseCase,
) : McpTool {
    override val definition =
        ToolDefinition(
            name = "lifecycles_read",
            title = "Read lifecycle definitions, boards, or a document's current state",
            description =
                "Actions: list and definition read ordered states and start states. Set attachable=true on list for the definitions " +
                    "you can pass to docs_create or attach. The full list includes read-only built-in sources to copy. " +
                    "For board, cards contain " +
                    "document IDs, titles, current state IDs and assignment versions in a readable definition. Use docs_read " +
                    "to open a card's document. assignment reports a document's current point or null. removalImpact is a " +
                    "read-only check for a saved state; it provides destinations, count and impactToken only when allowed. " +
                    "Pass the start definition and version to docs_create. These reads never save choices or change recent activity.",
            properties =
                mapOf(
                    "action" to Schemas.choice("Read operation", listOf("list", "definition", "board", "assignment", "removalImpact")),
                    "space" to Schemas.string("Space slug, required except for assignment"),
                    "attachable" to Schemas.boolean("For list: return only saved definitions that can be connected to documents"),
                    "definitionId" to Schemas.string("Definition UUID, required for definition, board and removalImpact"),
                    "document" to Schemas.string("Document UUID, required for assignment"),
                    "stateId" to Schemas.string("State UUID, required for removalImpact"),
                    "version" to Schemas.integer("Definition version for removalImpact"),
                ),
            required = listOf("action"),
            readOnly = true,
        )

    override fun call(
        arguments: Arguments,
        context: WriteContext,
    ): McpToolResult =
        McpToolResult.data(
            when (arguments.string("action")) {
                "list" -> {
                    definitions(arguments, context)
                }

                "definition" -> {
                    LifecycleJson.definition(lifecycles.read(context.access, space(arguments), arguments.uuid("definitionId")))
                }

                "board" -> {
                    LifecycleJson.board(lifecycles.board(context.access, space(arguments), arguments.uuid("definitionId")))
                }

                "assignment" -> {
                    mapOf(
                        "assignment" to lifecycles.getAssignment(context.access, document(arguments))?.let(LifecycleJson::assignment),
                    )
                }

                "removalImpact" -> {
                    removalImpact(arguments, context)
                }

                else -> {
                    throw InvalidRequestException("action must be list, definition, board, assignment or removalImpact")
                }
            },
        )

    private fun definitions(
        arguments: Arguments,
        context: WriteContext,
    ): Map<String, Any> {
        val space = space(arguments)
        val definitions =
            if (arguments.boolean(
                    "attachable",
                )
            ) {
                lifecycles.listAttachable(context.access, space)
            } else {
                lifecycles.list(context.access, space)
            }
        return mapOf("definitions" to definitions.map(LifecycleJson::definition))
    }

    private fun removalImpact(
        arguments: Arguments,
        context: WriteContext,
    ): Map<String, Any> =
        LifecycleJson.impact(
            lifecycles.removalImpact(
                context.access,
                space(arguments),
                LifecycleSelection(arguments.uuid("definitionId"), Wire.requiredVersion(arguments.node, "version")),
                arguments.uuid("stateId"),
            ),
        )
}

class LifecyclesWriteTool(
    private val lifecycles: LifecycleUseCase,
) : McpTool {
    override val definition =
        ToolDefinition(
            name = "lifecycles_write",
            title = "Save a definition, connect a document, move a card, or remove a state",
            description =
                "Read with lifecycles_read before writing. saveDefinition writes the ordered state list and startStateId, with " +
                    "id and baseVersion for updates. For a new definition or a copy, omit id and baseVersion. attach picks an " +
                    "explicit state in a saved definition for an existing document. move changes one document inside its definition. " +
                    "For removeState, call lifecycles_read with action removalImpact first. " +
                    "Pass its impactToken even for an empty state. " +
                    "The token validates the exact set of affected documents and versions. " +
                    "Specify one remaining destination when required. " +
                    "If the set changes, read removalImpact again. Retry an already completed request with the same opId and input.",
            properties = targetProperties() + lifecycleFields() + transitionFields(),
            required = listOf("action"),
            readOnly = false,
        )

    override fun call(
        arguments: Arguments,
        context: WriteContext,
    ): McpToolResult {
        val body = arguments.node
        return McpToolResult.data(
            when (arguments.string("action")) {
                "saveDefinition" -> LifecycleJson.definition(lifecycles.save(context, space(arguments), LifecycleJson.draft(body)))
                "attach" -> LifecycleJson.assignment(lifecycles.attach(context, document(arguments), LifecycleJson.attach(body)))
                "move" -> LifecycleJson.assignment(lifecycles.move(context, document(arguments), LifecycleJson.move(body)))
                "removeState" -> remove(arguments, context)
                else -> throw InvalidRequestException("action must be saveDefinition, attach, move or removeState")
            },
        )
    }

    private fun remove(
        arguments: Arguments,
        context: WriteContext,
    ): Map<String, Any> {
        val draft = LifecycleJson.removal(arguments.uuid("stateId"), arguments.node)
        return LifecycleJson.removed(lifecycles.remove(context, space(arguments), arguments.uuid("definitionId"), draft))
    }

    private fun targetProperties(): Map<String, Map<String, Any>> =
        mapOf(
            "action" to Schemas.choice("Write operation", listOf("saveDefinition", "attach", "move", "removeState")),
            "space" to Schemas.string("Space slug for saveDefinition and removeState"),
            "document" to Schemas.string("Document UUID for attach and move"),
            "opId" to Schemas.operationId,
        )

    private fun lifecycleFields(): Map<String, Map<String, Any>> =
        mapOf(
            "id" to Schemas.string("Existing custom definition UUID for saveDefinition"),
            "baseVersion" to Schemas.integer("Current version for editing a saved definition"),
            "scope" to
                Schemas.string("New original or copy: space (default) or global; global requires explicit library management delegation"),
            "name" to Schemas.string("Definition name"),
            "startStateId" to Schemas.string("UUID of the starting state in states"),
            "states" to Schemas.objects("In board order, each with id (UUID), name and meaning. IDs for a new definition are remapped."),
            "definitionId" to Schemas.string("Saved definition UUID for attach, move or removeState"),
            "stateId" to Schemas.string("State UUID to attach or remove"),
        )

    private fun transitionFields(): Map<String, Map<String, Any>> =
        mapOf(
            "definitionVersion" to Schemas.integer("Current definition version for attach and move"),
            "documentVersion" to Schemas.integer("Content version from docs_read, for attach"),
            "version" to Schemas.integer("Assignment version for move, definition version for removeState"),
            "expectedVersion" to Schemas.integer("Current assignment version for attach; omit when unassigned"),
            "expectedStateId" to Schemas.string("Current state UUID for move"),
            "destinationId" to Schemas.string("Target state UUID for move or removeState, within the same definition"),
            "impactToken" to Schemas.string("Required for removeState: token from lifecycles_read action removalImpact"),
            "expectedAffectedCount" to Schemas.integer("Optional count from removalImpact, alongside the required impactToken"),
        )
}

private fun space(arguments: Arguments): SpaceSlug = SpaceSlug(arguments.string("space"))

private fun document(arguments: Arguments): DocumentId = DocumentId(arguments.uuid("document"))
