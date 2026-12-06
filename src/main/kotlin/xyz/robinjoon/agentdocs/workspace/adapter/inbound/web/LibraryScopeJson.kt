package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web

import tools.jackson.databind.JsonNode
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope

internal object LibraryScopeJson {
    fun read(body: JsonNode): LibraryScope? {
        val wire = Wire.optional(body, "scope") ?: return null
        return LibraryScope.entries.firstOrNull { it.wire == wire }
            ?: throw InvalidRequestException("scope must be space or global")
    }
}
