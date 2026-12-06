package xyz.robinjoon.agentdocs.workspace.application.port.input

import xyz.robinjoon.agentdocs.workspace.application.model.DocumentCreationDraft
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentWrite
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug

interface DocumentCreationUseCase {
    fun create(
        context: WriteContext,
        space: SpaceSlug,
        draft: DocumentCreationDraft,
    ): DocumentWrite
}
