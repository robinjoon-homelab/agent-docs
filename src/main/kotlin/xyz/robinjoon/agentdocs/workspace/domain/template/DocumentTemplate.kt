package xyz.robinjoon.agentdocs.workspace.domain.template

import xyz.robinjoon.agentdocs.domain.AggregateRoot
import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.AssetReferences
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentHeader
import java.util.UUID

@AggregateRoot
@ConsistentCopyVisibility
data class DocumentTemplate private constructor(
    val id: UUID,
    val spaceId: SpaceId?,
    val version: Int,
    private val content: TemplateContent,
    val builtIn: Boolean = false,
) {
    val name: String get() = content.name
    val blocks: List<Block> get() = content.blocks
    val scope: LibraryScope get() = if (spaceId == null) LibraryScope.GLOBAL else LibraryScope.SPACE

    init {
        if (version < 1) throw InvalidTemplateException("template version must be positive")
    }

    fun revise(
        baseVersion: Int,
        name: String,
        blocks: List<Block>,
    ): DocumentTemplate {
        if (builtIn) throw InvalidTemplateException("built-in templates are read-only; save a copy to edit")
        requireVersion(baseVersion)
        val revised = TemplateContent.of(name, blocks)
        return if (revised == content) this else copy(version = version + 1, content = revised)
    }

    fun requireVersion(baseVersion: Int) {
        if (baseVersion != version) throw StaleTemplateVersionException(baseVersion, version)
    }

    fun instantiate(): List<Block> = TemplateBlockCopy.freshIds(blocks)

    companion object {
        // A document created from a template adds the two-character "새 " prefix to its name.
        const val MAX_NAME_LENGTH = DocumentHeader.MAX_TITLE_LENGTH - 2

        fun builtIn(
            id: UUID,
            version: Int,
            name: String,
            blocks: List<Block>,
        ): DocumentTemplate {
            val content = TemplateContent.of(name, blocks)
            if (AssetReferences
                    .of(
                        content.blocks,
                    ).isNotEmpty()
            ) {
                throw InvalidTemplateException("built-in templates cannot reference space assets")
            }
            return DocumentTemplate(id, null, version, content, builtIn = true)
        }

        fun create(
            spaceId: SpaceId?,
            name: String,
            blocks: List<Block>,
        ): DocumentTemplate = DocumentTemplate(UUID.randomUUID(), spaceId, 1, TemplateContent.of(name, blocks))

        internal fun restore(
            id: UUID,
            spaceId: SpaceId?,
            version: Int,
            content: TemplateContent,
        ): DocumentTemplate = DocumentTemplate(id, spaceId, version, content)
    }
}
