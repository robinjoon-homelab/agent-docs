package xyz.robinjoon.agentdocs.workspace.application.model

import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentPath
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentProperties

data class DocumentPlacement(
    val path: DocumentPath?,
    val parent: DocumentPath?,
    val title: String?,
)

data class DocumentStartingChoices(
    val template: VersionedTemplate?,
    val lifecycle: LifecycleSelection?,
)

data class DocumentCreationDraft(
    val placement: DocumentPlacement,
    val properties: DocumentProperties,
    val blocks: List<Block>,
    val type: String,
    val choices: DocumentStartingChoices,
)
