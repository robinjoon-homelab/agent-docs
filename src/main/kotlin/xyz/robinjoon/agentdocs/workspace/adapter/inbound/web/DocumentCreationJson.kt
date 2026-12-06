package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web

import tools.jackson.databind.JsonNode
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentCreationDraft
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentPlacement
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentStartingChoices
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleSelection
import xyz.robinjoon.agentdocs.workspace.application.model.VersionedTemplate
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentPath
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentProperties
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentStatus
import xyz.robinjoon.agentdocs.workspace.domain.document.markdown.MarkdownReader

internal object DocumentCreationJson {
    fun usesChoices(body: JsonNode): Boolean =
        body.hasNonNull("template") || body.hasNonNull("lifecycle") || body.hasNonNull("parentPath") ||
            (type(body) == "doc" && (!body.hasNonNull("path") || !body.hasNonNull("title")))

    fun draft(
        body: JsonNode,
        content: List<Block>,
    ): DocumentCreationDraft =
        DocumentCreationDraft(
            DocumentPlacement(
                Wire.optional(body, "path")?.let(::DocumentPath),
                Wire.optional(body, "parentPath")?.let(::DocumentPath),
                Wire.optional(body, "title"),
            ),
            properties(body),
            content,
            type(body),
            DocumentStartingChoices(
                body.get("template")?.takeUnless(JsonNode::isNull)?.let(::template),
                body.get("lifecycle")?.takeUnless(JsonNode::isNull)?.let(::lifecycle),
            ),
        )

    fun properties(body: JsonNode): DocumentProperties =
        DocumentProperties.of(
            Wire.strings(body.get("tags")),
            Wire.optional(body, "status")?.let(Wire::status) ?: DocumentStatus.DRAFT,
            Wire.optional(body, "assignee"),
        )

    fun type(body: JsonNode): String = Wire.optional(body, "type") ?: "doc"

    fun ordinaryBlocks(body: JsonNode): List<Block> {
        val markdown = Wire.optional(body, "markdown")
        val rawBlocks = body.get("blocks")?.takeUnless(JsonNode::isNull)
        if (rawBlocks != null && markdown != null) throw InvalidRequestException("provide either blocks or markdown")
        if (markdown != null) return MarkdownReader.readBlocks(markdown).map { it.block }
        return rawBlocks?.let(::blocks).orEmpty()
    }

    fun blocks(node: JsonNode): List<Block> {
        if (!node.isArray) throw InvalidRequestException("blocks must be an array")
        return node.values().map(BlockJson::read)
    }

    private fun template(node: JsonNode): VersionedTemplate {
        Wire.requireObject(node)
        if (node.propertyNames().any { it !in templateFields }) throw InvalidRequestException("template accepts id and version")
        return VersionedTemplate(Wire.requiredId(node, "id"), Wire.requiredVersion(node, "version"))
    }

    private fun lifecycle(node: JsonNode): LifecycleSelection {
        Wire.requireObject(node)
        if (node.propertyNames().any { it !in lifecycleFields }) throw InvalidRequestException("lifecycle accepts definitionId and version")
        return LifecycleSelection(Wire.requiredId(node, "definitionId"), Wire.requiredVersion(node, "version"))
    }

    private val templateFields = setOf("id", "version")
    private val lifecycleFields = setOf("definitionId", "version")
}
