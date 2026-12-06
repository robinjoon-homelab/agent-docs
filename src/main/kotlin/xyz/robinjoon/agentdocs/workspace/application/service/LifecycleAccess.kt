package xyz.robinjoon.agentdocs.workspace.application.service

import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.LifecycleNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.SpaceNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.LifecycleRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import java.util.UUID

internal class LifecycleAccess(
    private val definitions: LifecycleRepository,
    private val documents: DocumentRepository,
    private val spaces: SpaceRepository,
) {
    fun space(
        access: Access,
        slug: SpaceSlug,
    ): SpaceId = spaces.findBySlug(slug)?.id?.takeIf(access::sees) ?: throw SpaceNotFoundException(slug)

    fun editable(
        access: Access,
        id: DocumentId,
    ): Document {
        val document =
            documents.findByIdForUpdate(id)?.takeIf { access.sees(it.spaceId) && !it.isTrashed }
                ?: throw DocumentNotFoundException(id)
        Permissions.require(access, document.spaceId, Permission.EDIT, "changing a document's lifecycle")
        return document
    }

    fun inSpace(
        definition: LifecycleDefinition?,
        space: SpaceId,
        id: UUID,
    ): LifecycleDefinition = definition?.takeIf { it.spaceId == null || it.spaceId == space } ?: throw LifecycleNotFoundException(id)

    fun visible(
        definition: LifecycleDefinition?,
        access: Access,
        id: UUID,
    ): LifecycleDefinition =
        definition?.takeIf { value -> value.spaceId?.let(access::sees) ?: true } ?: throw LifecycleNotFoundException(id)

    // A replacement can lock two definitions, so take them in the same order in either direction.
    fun lockDefinitions(ids: Set<UUID>): Map<UUID, LifecycleDefinition> =
        ids.sorted().associateWith { definitions.lock(it) ?: throw LifecycleNotFoundException(it) }
}
