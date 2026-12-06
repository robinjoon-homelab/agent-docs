package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web

import tools.jackson.databind.JsonNode
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.TemplateDraft
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate

internal object TemplateJson {
    fun read(
        template: DocumentTemplate,
        version: Int?,
    ): Map<String, Any> {
        if (version != null && version <= 0) throw InvalidRequestException("version must be a positive integer")
        version?.let(template::requireVersion)
        return write(template)
    }

    fun write(template: DocumentTemplate): Map<String, Any> = summary(template) + mapOf("blocks" to template.blocks.map(BlockJson::write))

    fun summary(template: DocumentTemplate): Map<String, Any> =
        mapOf(
            "id" to template.id,
            "name" to template.name,
            "version" to template.version,
            "builtIn" to template.builtIn,
            "scope" to template.scope.wire,
        )

    fun draft(body: JsonNode): TemplateDraft {
        Wire.requireObject(body)
        if (!body.hasNonNull("blocks") && !body.hasNonNull("markdown")) {
            throw InvalidRequestException("provide the template body as blocks or markdown")
        }
        return TemplateDraft(
            Wire.optionalId(body, "id"),
            Wire.optionalVersion(body, "baseVersion"),
            Wire.required(body, "name"),
            DocumentCreationJson.ordinaryBlocks(body),
            LibraryScopeJson.read(body),
        )
    }
}
