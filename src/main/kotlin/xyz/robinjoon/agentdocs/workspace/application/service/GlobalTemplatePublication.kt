package xyz.robinjoon.agentdocs.workspace.application.service

import xyz.robinjoon.agentdocs.workspace.domain.document.AssetReferences
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.Callout
import xyz.robinjoon.agentdocs.workspace.domain.document.Heading
import xyz.robinjoon.agentdocs.workspace.domain.document.InlineMarkdown
import xyz.robinjoon.agentdocs.workspace.domain.document.ListItem
import xyz.robinjoon.agentdocs.workspace.domain.document.Paragraph
import xyz.robinjoon.agentdocs.workspace.domain.document.Quote
import xyz.robinjoon.agentdocs.workspace.domain.document.TableBlock
import xyz.robinjoon.agentdocs.workspace.domain.template.InvalidTemplateException
import java.net.URI

internal object GlobalTemplatePublication {
    fun requireShareable(
        blocks: List<Block>,
        publicUrl: String,
    ) {
        val instance = URI.create(publicUrl)
        if (AssetReferences.of(blocks).isNotEmpty() || blocks.asSequence().flatMap(::inlineText).any { restricted(it, instance) }) {
            throw InvalidTemplateException("replace space attachments and private links before saving this global template")
        }
    }

    private fun restricted(
        markdown: String,
        instance: URI,
    ): Boolean = InlineMarkdown.linkDestinations(markdown).any { !publicLink(it, instance) }

    private fun publicLink(
        target: String,
        instance: URI,
    ): Boolean {
        val link = runCatching { URI(target) }.getOrNull() ?: return false
        if (target.startsWith("#")) return true
        if (link.host == null || link.scheme?.lowercase() !in webSchemes) return false
        return !instanceLink(link, instance) || publicResource(link.rawPath.orEmpty())
    }

    private fun instanceLink(
        link: URI,
        instance: URI,
    ): Boolean =
        link.host.trimEnd('.').equals(instance.host?.trimEnd('.'), ignoreCase = true) &&
            (effectivePort(link) == effectivePort(instance) || (defaultPort(link) && defaultPort(instance)))

    private fun effectivePort(url: URI): Int = if (url.port >= 0) url.port else schemePort(url)

    private fun defaultPort(url: URI): Boolean = effectivePort(url) == schemePort(url)

    private fun schemePort(url: URI): Int = if (url.scheme.equals("https", ignoreCase = true)) 443 else 80

    private fun publicResource(path: String): Boolean =
        path in publicDocs || (publicAsset.matches(path) && path.split('/').none { it == "." || it == ".." })

    private fun inlineText(block: Block): List<String> =
        when (block) {
            is Paragraph -> listOf(block.text.markdown)
            is Heading -> listOf(block.text.markdown)
            is ListItem -> listOf(block.text.markdown)
            is Quote -> listOf(block.text.markdown)
            is Callout -> listOf(block.text.markdown)
            is TableBlock -> block.rows.flatMap { row -> row.cells.map { it.markdown } }
            else -> emptyList()
        }

    private val webSchemes = setOf("http", "https")
    private val publicDocs = setOf("/docs", "/docs/index.html")
    private val publicAsset = Regex("/assets/(?:[A-Za-z0-9._-]+/)*[A-Za-z0-9._-]+")
}
