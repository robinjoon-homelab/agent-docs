package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleSelection
import xyz.robinjoon.agentdocs.workspace.application.port.input.LifecycleUseCase
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import java.security.Principal
import java.util.UUID

@RestController
class LifecycleController(
    private val lifecycles: LifecycleUseCase,
) {
    @GetMapping(DEFINITIONS)
    fun list(
        @PathVariable slug: String,
        @RequestParam(defaultValue = "false") attachable: Boolean,
        principal: Principal?,
    ): List<Map<String, Any>> {
        val access = CallerAccess.of(principal)
        val space = SpaceSlug(slug)
        val definitions = if (attachable) lifecycles.listAttachable(access, space) else lifecycles.list(access, space)
        return definitions.map(LifecycleJson::definition)
    }

    @GetMapping(DEFINITION)
    fun read(
        @PathVariable slug: String,
        @PathVariable definitionId: UUID,
        principal: Principal?,
    ): Map<String, Any> = LifecycleJson.definition(lifecycles.read(CallerAccess.of(principal), SpaceSlug(slug), definitionId))

    @PutMapping(DEFINITIONS)
    fun save(
        @PathVariable slug: String,
        @RequestBody body: JsonNode,
        principal: Principal?,
    ): Map<String, Any> = LifecycleJson.definition(lifecycles.save(write(principal, body), SpaceSlug(slug), LifecycleJson.draft(body)))

    @GetMapping("$DEFINITION/board")
    fun board(
        @PathVariable slug: String,
        @PathVariable definitionId: UUID,
        principal: Principal?,
    ): Map<String, Any> = LifecycleJson.board(lifecycles.board(CallerAccess.of(principal), SpaceSlug(slug), definitionId))

    @GetMapping(REMOVAL)
    fun removalImpact(
        @PathVariable variables: Map<String, String>,
        @RequestParam version: Int,
        principal: Principal?,
    ): Map<String, Any> {
        if (version <= 0) throw InvalidRequestException("version must be a positive integer")
        val target = RemovalRoute(variables)
        return LifecycleJson.impact(
            lifecycles.removalImpact(
                CallerAccess.of(principal),
                target.space,
                LifecycleSelection(target.definitionId, version),
                target.stateId,
            ),
        )
    }

    @PostMapping(REMOVAL)
    fun remove(
        @PathVariable variables: Map<String, String>,
        @RequestBody body: JsonNode,
        principal: Principal?,
    ): Map<String, Any> {
        val target = RemovalRoute(variables)
        return LifecycleJson.removed(
            lifecycles.remove(write(principal, body), target.space, target.definitionId, LifecycleJson.removal(target.stateId, body)),
        )
    }

    @GetMapping(ASSIGNMENT)
    fun assignment(
        @PathVariable id: UUID,
        principal: Principal?,
    ): ResponseEntity<Map<String, Any>> {
        val current =
            lifecycles.getAssignment(CallerAccess.of(principal), DocumentId(id))
                ?: return ResponseEntity.noContent().build()
        return ResponseEntity.ok(LifecycleJson.assignment(current))
    }

    @PutMapping(ASSIGNMENT)
    fun attach(
        @PathVariable id: UUID,
        @RequestBody body: JsonNode,
        principal: Principal?,
    ): Map<String, Any> = LifecycleJson.assignment(lifecycles.attach(write(principal, body), DocumentId(id), LifecycleJson.attach(body)))

    @PostMapping("$ASSIGNMENT/move")
    fun move(
        @PathVariable id: UUID,
        @RequestBody body: JsonNode,
        principal: Principal?,
    ): Map<String, Any> = LifecycleJson.assignment(lifecycles.move(write(principal, body), DocumentId(id), LifecycleJson.move(body)))

    private fun write(
        principal: Principal?,
        body: JsonNode,
    ) = CallerAccess.write(principal, Wire.optional(body, "opId"), null)

    private class RemovalRoute(
        variables: Map<String, String>,
    ) {
        val space = SpaceSlug(variables.getValue("slug"))
        val definitionId = Wire.identifier(variables.getValue("definitionId"), "definitionId")
        val stateId = Wire.identifier(variables.getValue("stateId"), "stateId")
    }

    private companion object {
        const val DEFINITIONS = "/api/spaces/{slug}/lifecycles"
        const val DEFINITION = "$DEFINITIONS/{definitionId}"
        const val REMOVAL = "$DEFINITION/states/{stateId}/removal"
        const val ASSIGNMENT = "/api/documents/{id}/lifecycle"
    }
}
