package xyz.robinjoon.agentdocs.workspace.application.port.input

import java.util.UUID

class TemplateNotFoundException(
    id: UUID,
) : RuntimeException("template not found: $id")
