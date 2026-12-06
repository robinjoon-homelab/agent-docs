package xyz.robinjoon.agentdocs.workspace.application.port.input

import xyz.robinjoon.agentdocs.workspace.application.model.TemplateDraft
import xyz.robinjoon.agentdocs.workspace.application.model.VersionedTemplate
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate
import java.util.UUID

interface TemplateUseCase {
    fun list(
        access: Access,
        space: SpaceSlug,
    ): List<DocumentTemplate>

    fun read(
        access: Access,
        space: SpaceSlug,
        id: UUID,
    ): DocumentTemplate

    fun save(
        context: WriteContext,
        space: SpaceSlug,
        draft: TemplateDraft,
    ): DocumentTemplate

    // A document creation transaction holds the selected original until the copied document is committed.
    fun instantiate(
        access: Access,
        space: SpaceSlug,
        selection: VersionedTemplate,
    ): List<Block>
}
