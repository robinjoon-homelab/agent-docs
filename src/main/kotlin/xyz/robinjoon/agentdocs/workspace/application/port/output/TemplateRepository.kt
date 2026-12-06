package xyz.robinjoon.agentdocs.workspace.application.port.output

import xyz.robinjoon.agentdocs.workspace.application.model.VersionedTemplate
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate
import java.util.UUID

interface TemplateRepository {
    fun list(spaceId: SpaceId): List<DocumentTemplate>

    fun find(
        spaceId: SpaceId,
        id: UUID,
    ): DocumentTemplate?

    fun findForWrite(
        spaceId: SpaceId,
        id: UUID,
    ): DocumentTemplate?

    fun add(template: DocumentTemplate)

    fun update(template: DocumentTemplate)

    fun findSaved(
        spaceId: SpaceId,
        selection: VersionedTemplate,
    ): DocumentTemplate?

    // Call in the same transaction as add or findForWrite. The template row serializes snapshots for different opIds.
    fun remember(template: DocumentTemplate)
}
