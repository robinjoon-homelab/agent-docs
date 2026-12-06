package xyz.robinjoon.agentdocs.workspace.application.model

import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import java.util.UUID

data class TemplateDraft(
    val id: UUID?,
    val baseVersion: Int?,
    val name: String,
    val blocks: List<Block>,
    val scope: LibraryScope? = null,
)
