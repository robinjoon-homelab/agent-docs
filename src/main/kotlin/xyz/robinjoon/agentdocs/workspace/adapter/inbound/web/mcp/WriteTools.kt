package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.mcp

import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.DocumentCreationJson
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.EditJson
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.EditStatisticsRecorder
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.McpToolResult
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.RevisionMetadataJson
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WorkspaceJson
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.countConflict
import xyz.robinjoon.agentdocs.workspace.application.model.AssigneeChange
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentDraft
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentWrite
import xyz.robinjoon.agentdocs.workspace.application.model.HeaderChange
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentCreationUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentUseCase
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentPath
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentProperties
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentStatus
import xyz.robinjoon.agentdocs.workspace.domain.document.markdown.MarkdownReader
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadId

class DocsCreateTool(
    private val documents: DocumentUseCase,
    private val recorder: EditStatisticsRecorder,
    private val creation: DocumentCreationUseCase,
) : McpTool {
    override val definition =
        ToolDefinition(
            name = "docs_create",
            title = "Create a document",
            description =
                "Use type flow with frame (default phone), idPrefix (default M), and optional markdown for a screen flow. " +
                    FlowToolHelp.SYNTAX +
                    "Use templates_read to preview a saved template. For a lifecycle, use lifecycles_read list with attachable=true. " +
                    "Pass template and/or lifecycle with the versions you read. With no path, a regular document takes a " +
                    "free path below parentPath or at the top level. With no title it uses the template's name or an untitled label. " +
                    "A template supplies the entire body. An empty regular document has no blocks. Images must already be uploaded with " +
                    "docs_upload and referenced as ![alt](asset:ID). " +
                    "The leading segments of the path are parent documents; missing ones are " +
                    "created empty and listed in alsoChanged. " +
                    "A retry with the same opId replays the original result including alsoChanged.",
            properties =
                mapOf(
                    "space" to Schemas.string("Space slug"),
                    "path" to Schemas.string("Path inside the space such as payments/retry-design"),
                    "parentPath" to Schemas.string("Parent document path for a generated path"),
                    "title" to Schemas.string("Title, optional when creating a regular document"),
                    "type" to Schemas.choice("Document type", listOf("doc", "flow")),
                    "frame" to Schemas.string("Default flow frame (phone by default)"),
                    "idPrefix" to Schemas.string("Flow screen prefix (M by default)"),
                    "markdown" to Schemas.string("Body without front matter. Omit when using a template."),
                    "blocks" to Schemas.objects("Native document blocks, an alternative to markdown when using configured creation"),
                    "template" to
                        Schemas.obj(
                            "Template selected by id and version from templates_read",
                            mapOf("id" to Schemas.string("Template UUID"), "version" to Schemas.integer("Read version")),
                        ),
                    "lifecycle" to
                        Schemas.obj(
                            "Definition selected by definitionId and version from lifecycles_read",
                            mapOf("definitionId" to Schemas.string("Definition UUID"), "version" to Schemas.integer("Read version")),
                        ),
                    "status" to Schemas.choice("Initial status", listOf("draft", "in_review", "confirmed", "archived")),
                    "tags" to Schemas.strings("Tags"),
                    "assignee" to Schemas.string("GitHub login of the assignee"),
                    "summary" to Schemas.string("One-line change summary for history"),
                    "codeReferences" to
                        Schemas.objects(
                            "Related code: repository (required when ambiguous), commit (full SHA), pullRequest (positive number)",
                        ),
                    "opId" to Schemas.operationId,
                ),
            required = listOf("space"),
            readOnly = false,
        )

    override fun call(
        arguments: Arguments,
        context: WriteContext,
    ): McpToolResult {
        val writeContext = RevisionMetadataJson.context(context, arguments.node)
        val space = SpaceSlug(arguments.string("space"))
        val written =
            if (DocumentCreationJson.usesChoices(arguments.node) || arguments.node.hasNonNull("blocks")) {
                val blocks =
                    if (DocumentCreationJson.type(arguments.node) == "flow") {
                        flowBlocks(arguments)
                    } else {
                        DocumentCreationJson.ordinaryBlocks(arguments.node)
                    }
                creation.create(writeContext, space, DocumentCreationJson.draft(arguments.node, blocks))
            } else {
                documents.create(writeContext, space, draft(arguments))
            }
        recorder.agent(context.access, written.document.id)
        return WriteResults.of(written, all = true)
    }

    private fun draft(arguments: Arguments): DocumentDraft {
        val properties =
            DocumentProperties.of(
                arguments.strings("tags").orEmpty(),
                statusOf(arguments.optionalString("status")) ?: DocumentStatus.DRAFT,
                arguments.optionalString("assignee")?.removePrefix("@")?.ifBlank { null },
            )
        val type = arguments.optionalString("type") ?: "doc"
        val blocks =
            if (type == "flow") flowBlocks(arguments) else MarkdownReader.readBlocks(arguments.string("markdown")).map { it.block }
        return DocumentDraft(DocumentPath(arguments.string("path")), arguments.string("title"), properties, blocks, type)
    }

    private fun flowBlocks(arguments: Arguments): List<xyz.robinjoon.agentdocs.workspace.domain.document.Block> {
        val markdown = arguments.optionalString("markdown") ?: ""
        return xyz.robinjoon.agentdocs.workspace.application.model.FlowDraftContent.markdown(
            MarkdownReader.readBlocks(markdown, "flow"),
            arguments.optionalString("frame") ?: "phone",
            xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.Wire
                .optional(arguments.node, "idPrefix") ?: "M",
        )
    }
}

// The way agents change documents: small guarded operations, applied together or not at all.
class DocsEditTool(
    private val documents: DocumentUseCase,
    private val recorder: EditStatisticsRecorder,
    private val queries: xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentQueryUseCase,
) : McpTool {
    override val definition =
        ToolDefinition(
            name = "docs_edit",
            title = "Edit a document",
            description =
                FlowToolHelp.EDIT + "Applies operations atomically. Each op: {op: replace|insert|delete|move|replaceText, ...}. " +
                    "replace/delete/move/replaceText need blockId and ifHash from docs_read. Replace and insert take markdown. " +
                    "Insert and move take after or before a block id, or at start|end. " +
                    "replaceText also takes find (must occur once) and replace. If a block changed since you read it, nothing is " +
                    "applied and the " +
                    "error returns the current block: read it and retry. Pass answering with a " +
                    "thread id to link the new revision to " +
                    "that thread.",
            properties =
                mapOf(
                    "document" to Schemas.string("Document id"),
                    "operations" to Schemas.objects("Operations, applied in order"),
                    "answering" to Schemas.string("Thread id this edit answers"),
                    "summary" to Schemas.string("One-line change summary for history"),
                    "codeReferences" to
                        Schemas.objects(
                            "Related code: repository (required when ambiguous), commit (full SHA), pullRequest (positive number)",
                        ),
                    "opId" to Schemas.operationId,
                ),
            required = listOf("document", "operations"),
            readOnly = false,
        )

    override fun call(
        arguments: Arguments,
        context: WriteContext,
    ): McpToolResult {
        val answering = arguments.optionalUuid("answering")?.let(::ThreadId)
        val id = DocumentId(arguments.uuid("document"))
        val written =
            recorder.countConflict(context.access, id) {
                documents.edit(
                    RevisionMetadataJson
                        .context(context, arguments.node),
                    id,
                    EditJson.operations(
                        arguments.node.get("operations"),
                        queries
                            .open(context.access, id)
                            .document.header.type,
                    ),
                    answering,
                )
            }
        recorder.agent(context.access, written.document.id)
        return WriteResults.of(written, all = false)
    }
}

class DocsMoveTool(
    private val documents: DocumentUseCase,
    private val recorder: EditStatisticsRecorder,
) : McpTool {
    override val definition =
        ToolDefinition(
            name = "docs_move",
            title = "Move, rename, or relabel a document",
            description =
                "Changes a document's path inside its space, its title, status, tags, or " +
                    "assignee. The document id stays the same, so " +
                    "links, history, and comments follow. A new path takes the documents under " +
                    "it along and creates missing parents; " +
                    "alsoChanged lists them, including on a retry with the same opId. " +
                    "If any of them would land on a path in use, nothing moves.",
            properties =
                mapOf(
                    "document" to Schemas.string("Document id"),
                    "path" to Schemas.string("New path in the same space"),
                    "title" to Schemas.string("New title"),
                    "status" to Schemas.choice("New status", listOf("draft", "in_review", "confirmed", "archived")),
                    "tags" to Schemas.strings("Replace the tags"),
                    "assignee" to Schemas.string("GitHub login of the assignee; empty string clears"),
                    "baseVersion" to Schemas.integer("The content version you last read; any later change is a conflict"),
                    "codeReferences" to
                        Schemas.objects(
                            "Related code: repository (required when ambiguous), commit (full SHA), pullRequest (positive number)",
                        ),
                    "opId" to Schemas.operationId,
                ),
            required = listOf("document", "baseVersion"),
            readOnly = false,
        )

    override fun call(
        arguments: Arguments,
        context: WriteContext,
    ): McpToolResult {
        val assignee = if (arguments.node.has("assignee")) AssigneeChange(arguments.optionalString("assignee")) else null
        val change =
            HeaderChange(
                arguments.optionalString("title"),
                arguments.optionalString("path")?.let(::DocumentPath),
                statusOf(arguments.optionalString("status")),
                arguments.strings("tags"),
                assignee,
                arguments.optionalInt("baseVersion") ?: throw InvalidRequestException("docs_move needs baseVersion", READ_FIRST),
            )
        val id = DocumentId(arguments.uuid("document"))
        val written =
            recorder.countConflict(context.access, id) {
                documents.changeHeader(
                    RevisionMetadataJson
                        .context(context, arguments.node),
                    id,
                    change,
                )
            }
        recorder.agent(context.access, written.document.id)
        return WriteResults.of(written, all = false)
    }
}

class DocsTrashTool(
    private val documents: DocumentUseCase,
) : McpTool {
    override val definition =
        ToolDefinition(
            name = "docs_trash",
            title = "Move a document to the trash",
            description =
                "Moves a document and its live descendants to the trash. Requires edit permission in the document's space. " +
                    "The result lists descendants moved to the trash in alsoChanged. Trashed documents can be restored from the space's " +
                    "trash until they are permanently removed, automatically after 30 days unless the owner removes them sooner.",
            properties =
                mapOf(
                    "document" to Schemas.string("Document UUID"),
                    "opId" to Schemas.operationId,
                ),
            required = listOf("document"),
            readOnly = false,
        )

    override fun call(
        arguments: Arguments,
        context: WriteContext,
    ): McpToolResult = WriteResults.of(documents.trash(context, DocumentId(arguments.uuid("document"))), all = false)
}

internal const val READ_FIRST = "read the document with docs_read and pass the version it shows"

internal fun statusOf(value: String?): DocumentStatus? =
    value?.let { name ->
        DocumentStatus.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: throw InvalidRequestException("status must be draft, in_review, confirmed, or archived")
    }

// What a write tool answers: the new revision and the hashes the agent needs for its next edit, and the other documents
// the write created, moved, trashed, or restored to keep parents and children together.
internal object WriteResults {
    fun of(
        written: DocumentWrite,
        all: Boolean,
    ): McpToolResult = McpToolResult.data(WorkspaceJson.writeResult(written, all))
}
