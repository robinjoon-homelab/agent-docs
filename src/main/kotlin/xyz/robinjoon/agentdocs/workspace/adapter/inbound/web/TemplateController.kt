package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import xyz.robinjoon.agentdocs.workspace.application.port.input.TemplateUseCase
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import java.security.Principal
import java.util.UUID

@RestController
@RequestMapping("/api/spaces/{slug}/templates")
class TemplateController(
    private val templates: TemplateUseCase,
) {
    @GetMapping
    fun list(
        @PathVariable slug: String,
        principal: Principal?,
    ): List<Map<String, Any>> = templates.list(CallerAccess.of(principal), SpaceSlug(slug)).map(TemplateJson::summary)

    @GetMapping("/{id}")
    fun read(
        @PathVariable slug: String,
        @PathVariable id: UUID,
        @RequestParam(required = false) version: Int?,
        principal: Principal?,
    ): Map<String, Any> = TemplateJson.read(templates.read(CallerAccess.of(principal), SpaceSlug(slug), id), version)

    @PutMapping
    fun save(
        @PathVariable slug: String,
        @RequestBody body: JsonNode,
        principal: Principal?,
    ): Map<String, Any> {
        val context = CallerAccess.write(principal, Wire.optional(body, "opId"), null)
        return TemplateJson.write(templates.save(context, SpaceSlug(slug), TemplateJson.draft(body)))
    }
}
