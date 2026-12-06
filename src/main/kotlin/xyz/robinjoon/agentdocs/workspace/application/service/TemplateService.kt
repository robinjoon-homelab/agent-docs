package xyz.robinjoon.agentdocs.workspace.application.service

import org.springframework.transaction.annotation.Transactional
import xyz.robinjoon.agentdocs.workspace.application.model.OperationRecord
import xyz.robinjoon.agentdocs.workspace.application.model.OperationResultState
import xyz.robinjoon.agentdocs.workspace.application.model.TemplateDraft
import xyz.robinjoon.agentdocs.workspace.application.model.VersionedTemplate
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.SpaceNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.TemplateNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.TemplateUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.output.AssetRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.TemplateRepository
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.AssetReferences
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate
import xyz.robinjoon.agentdocs.workspace.domain.template.InvalidTemplateException
import java.util.UUID

@Transactional(readOnly = true)
class TemplateService(
    private val templates: TemplateRepository,
    private val spaces: SpaceRepository,
    private val journal: WriteJournal,
    private val assets: AssetRepository,
    builtIns: List<DocumentTemplate>,
) : TemplateUseCase {
    private val originals = builtIns.associateBy { it.id }

    override fun list(
        access: Access,
        space: SpaceSlug,
    ): List<DocumentTemplate> = originals.values + templates.list(requireSpace(access, space))

    override fun read(
        access: Access,
        space: SpaceSlug,
        id: UUID,
    ): DocumentTemplate {
        val spaceId = requireSpace(access, space)
        return originals[id] ?: templates.find(spaceId, id) ?: throw TemplateNotFoundException(id)
    }

    @Transactional
    override fun save(
        context: WriteContext,
        space: SpaceSlug,
        draft: TemplateDraft,
    ): DocumentTemplate {
        val spaceId = requireSpace(context.access, space, Permission.EDIT)
        journal.replayed(context, SAVE)?.let { return replay(spaceId, it) }
        val saved = if (draft.id == null) create(spaceId, draft) else revise(spaceId, draft.id, draft)
        if (context.operationId != null) remember(context, saved)
        return saved
    }

    @Transactional
    override fun instantiate(
        access: Access,
        space: SpaceSlug,
        selection: VersionedTemplate,
    ): List<Block> {
        val spaceId = requireSpace(access, space, Permission.EDIT)
        val source = lock(spaceId, selection.id)
        source.requireVersion(selection.version)
        return source.instantiate()
    }

    private fun create(
        spaceId: SpaceId,
        draft: TemplateDraft,
    ): DocumentTemplate {
        if (draft.baseVersion != null) throw InvalidTemplateException("a new template cannot have a base version")
        val created = DocumentTemplate.create(spaceId, draft.name, draft.blocks)
        requireAssets(spaceId, created.blocks)
        templates.add(created)
        return created
    }

    private fun revise(
        spaceId: SpaceId,
        id: UUID,
        draft: TemplateDraft,
    ): DocumentTemplate {
        val version = draft.baseVersion ?: throw InvalidTemplateException("editing a template requires its base version")
        val original = lock(spaceId, id)
        val revised = original.revise(version, draft.name, draft.blocks)
        if (revised.version != original.version) {
            requireAssets(spaceId, revised.blocks)
            templates.update(revised)
        }
        return revised
    }

    private fun requireAssets(
        spaceId: SpaceId,
        blocks: List<Block>,
    ) {
        val expected = AssetReferences.expectedTypes(blocks)
        // Document transfers take the same locks in UUID order before deciding whether assets are shared.
        AssetReferences.of(blocks).sortedBy { it.value }.forEach { id ->
            val asset =
                assets.findByIdForUpdate(id)?.takeIf { it.spaceId == spaceId }
                    ?: throw InvalidTemplateException("template attachments must be uploaded in this space")
            val type = expected[id]
            if (type != null && asset.content.mediaType != type) {
                throw InvalidTemplateException("template drawing attachments must match their SVG and scene types")
            }
        }
    }

    private fun lock(
        spaceId: SpaceId,
        id: UUID,
    ): DocumentTemplate = originals[id] ?: templates.findForWrite(spaceId, id) ?: throw TemplateNotFoundException(id)

    private fun requireSpace(
        access: Access,
        slug: SpaceSlug,
        permission: Permission = Permission.READ,
    ): SpaceId {
        val id = spaces.findBySlug(slug)?.id?.takeIf(access::sees) ?: throw SpaceNotFoundException(slug)
        Permissions.require(access, id, permission, "using document templates")
        return id
    }

    private fun replay(
        spaceId: SpaceId,
        record: OperationRecord,
    ): DocumentTemplate {
        val selection = VersionedTemplate(record.target, requireNotNull(record.revision))
        return templates.findSaved(spaceId, selection) ?: throw InvalidTemplateException("the template save result is unavailable")
    }

    private fun remember(
        context: WriteContext,
        saved: DocumentTemplate,
    ) {
        templates.remember(saved)
        journal.remember(context, OperationRecord(SAVE, saved.id, saved.version, state = OperationResultState.COMPLETED))
    }

    private companion object {
        const val SAVE = "template.save"
    }
}
