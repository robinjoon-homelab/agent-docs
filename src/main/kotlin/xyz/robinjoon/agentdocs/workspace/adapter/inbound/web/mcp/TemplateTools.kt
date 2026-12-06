package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.mcp

import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.McpToolResult
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.TemplateJson
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.Wire
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.TemplateUseCase
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug

class TemplatesReadTool(
    private val templates: TemplateUseCase,
) : McpTool {
    override val definition =
        ToolDefinition(
            name = "templates_read",
            title = "List templates or preview the saved body",
            description =
                "Omit id to list templates in a readable space. Pass id for the original ordered document blocks, including " +
                    "table cells and block formatting. With version, the body is returned only if that version is still current. " +
                    "Previewing does not create anything. Create from the preview with docs_create and template {id,version}.",
            properties =
                mapOf(
                    "space" to Schemas.string("Space slug"),
                    "id" to Schemas.string("Template UUID"),
                    "version" to Schemas.integer("Expected saved version"),
                ),
            required = listOf("space"),
            readOnly = true,
        )

    override fun call(
        arguments: Arguments,
        context: WriteContext,
    ): McpToolResult {
        val space = SpaceSlug(arguments.string("space"))
        val id = arguments.optionalUuid("id")
        val version = Wire.optionalVersion(arguments.node, "version")
        if (id == null) {
            if (version != null) throw InvalidRequestException("id is required to preview a version")
            return McpToolResult.data(mapOf("templates" to templates.list(context.access, space).map(TemplateJson::summary)))
        }
        return McpToolResult.data(TemplateJson.read(templates.read(context.access, space, id), version))
    }
}

class TemplatesSaveTool(
    private val templates: TemplateUseCase,
) : McpTool {
    override val definition =
        ToolDefinition(
            name = "templates_save",
            title = "Save a document template",
            description =
                "Save a template only after the editor is ready. To start with an empty body pass blocks: []. To make a copy, " +
                    "read a template with templates_read, edit its body locally, then omit id and baseVersion when saving. " +
                    "For an existing custom template, pass its id and baseVersion. Send the complete ordered blocks from the " +
                    "original for fidelity, or supply normal document markdown. These changes affect future document creation.",
            properties =
                mapOf(
                    "space" to Schemas.string("Space slug"),
                    "id" to Schemas.string("Custom template UUID, omitted for a new original or copy"),
                    "baseVersion" to Schemas.integer("Expected version of the custom template being edited"),
                    "scope" to
                        Schemas.string(
                            "New original or copy: space (default) or global; global requires explicit library management delegation",
                        ),
                    "name" to Schemas.string("Template name"),
                    "blocks" to Schemas.objects("Complete ordered native document blocks"),
                    "markdown" to Schemas.string("Ordinary document body, an alternative to native blocks"),
                    "opId" to Schemas.operationId,
                ),
            required = listOf("space", "name"),
            readOnly = false,
        )

    override fun call(
        arguments: Arguments,
        context: WriteContext,
    ): McpToolResult =
        McpToolResult.data(
            TemplateJson.write(templates.save(context, SpaceSlug(arguments.string("space")), TemplateJson.draft(arguments.node))),
        )
}
