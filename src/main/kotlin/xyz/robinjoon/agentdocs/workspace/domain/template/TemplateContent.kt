package xyz.robinjoon.agentdocs.workspace.domain.template

import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.FlowRules
import java.util.Collections

@ConsistentCopyVisibility
internal data class TemplateContent private constructor(
    val name: String,
    val blocks: List<Block>,
) {
    init {
        val maxName = DocumentTemplate.MAX_NAME_LENGTH
        if (name.isBlank() || name.length > maxName || name.any { it == '\n' || it == '\r' }) {
            throw InvalidTemplateException("template name must be one line of 1 to $maxName characters")
        }
        FlowRules.validate("doc", blocks)
        if (blocks.size > Document.MAX_BLOCKS) throw InvalidTemplateException("a template has at most ${Document.MAX_BLOCKS} blocks")
        if (blocks.map { it.id }.toSet().size != blocks.size) throw InvalidTemplateException("block ids must be unique")
    }

    companion object {
        fun of(
            name: String,
            blocks: List<Block>,
        ): TemplateContent = TemplateContent(name.trim(), Collections.unmodifiableList(blocks.toList()))
    }
}
