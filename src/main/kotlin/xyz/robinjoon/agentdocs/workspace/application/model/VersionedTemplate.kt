package xyz.robinjoon.agentdocs.workspace.application.model

import java.util.UUID

data class VersionedTemplate(
    val id: UUID,
    val version: Int,
)
