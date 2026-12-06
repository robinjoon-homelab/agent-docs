package xyz.robinjoon.agentdocs.workspace.application.service

import org.springframework.transaction.annotation.Transactional
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentCreationDraft
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentDraft
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentWrite
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.OperationRecord
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentCreationUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.LifecycleUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.SpaceNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.TemplateUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentPath
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug

@Transactional(readOnly = true)
class DocumentCreationService(
    private val documents: DocumentUseCase,
    private val templates: TemplateUseCase,
    private val lifecycles: LifecycleUseCase,
    private val spaces: SpaceRepository,
    private val repository: DocumentRepository,
    private val journal: WriteJournal,
) : DocumentCreationUseCase {
    private val replay = DocumentReplay(repository)

    @Transactional
    override fun create(
        context: WriteContext,
        space: SpaceSlug,
        draft: DocumentCreationDraft,
    ): DocumentWrite {
        journal.replayed(context, CREATE)?.let { return replay.result(context.access, it) }
        val target = spaces.findBySlugForUpdate(space)?.takeIf { context.access.sees(it.id) } ?: throw SpaceNotFoundException(space)
        Permissions.require(context.access, target.id, Permission.EDIT, "writing documents")
        val content = prepare(context, space, target.id, draft)
        val inner = context.copy(operationId = null)
        val written = documents.create(inner, space, content)
        draft.choices.lifecycle?.let { lifecycles.attachNew(inner, written.document, it) }
        journal.remember(context, OperationRecord(CREATE, written.document.id.value, written.revision, documentWrite = written))
        return written
    }

    private fun prepare(
        context: WriteContext,
        space: SpaceSlug,
        spaceId: SpaceId,
        draft: DocumentCreationDraft,
    ): DocumentDraft {
        val selection = draft.choices.template
        if (selection != null && (draft.blocks.isNotEmpty() || draft.type != "doc")) {
            throw InvalidRequestException("a template supplies the body of a regular document")
        }
        val title =
            draft.placement.title
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: selection?.let { "새 ${templates.read(context.access, space, it.id).name}" }
                ?: "제목 없는 문서"
        val blocks = selection?.let { templates.instantiate(context.access, space, it) } ?: draft.blocks
        val path = draft.placement.path ?: nextPath(spaceId, draft.placement.parent, title)
        return DocumentDraft(path, title, draft.properties, blocks, draft.type)
    }

    private fun nextPath(
        space: SpaceId,
        parent: DocumentPath?,
        title: String,
    ): DocumentPath {
        val prefix = parent?.let { "${it.value}/" }.orEmpty()
        val length = minOf(80, DocumentPath.MAX_LENGTH - prefix.length)
        if (length <= 0) throw InvalidRequestException("the parent path leaves no room for a child")
        val name = slugSeparator.replace(title, "-").trim('-', '.').ifEmpty { "document" }
        return generateSequence(1, Int::inc).firstNotNullOf { index ->
            val suffix = if (index == 1) "" else "-$index"
            if (suffix.length >= length) throw InvalidRequestException("the parent path leaves no room for a unique child path")
            val path = DocumentPath(prefix + name.take(length - suffix.length) + suffix)
            path.takeIf { repository.liveIdsAt(space, listOf(it)).isEmpty() }
        }
    }

    private companion object {
        const val CREATE = "document.createConfigured"
        val slugSeparator = Regex("[^\\p{L}\\p{N}._-]+")
    }
}
