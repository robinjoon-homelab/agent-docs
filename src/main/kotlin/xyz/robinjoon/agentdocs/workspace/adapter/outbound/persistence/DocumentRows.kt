package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentHead
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentHeader
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentLifecycle
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentPath
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentProperties
import xyz.robinjoon.agentdocs.workspace.domain.document.markdown.BlockMarkdown
import xyz.robinjoon.agentdocs.workspace.domain.document.markdown.MarkdownReader

// 문서와 행 사이의 변환이다. 블록은 ID 표시를 붙인 마크다운으로 저장하므로, 다시 읽으면 블록·행·열 ID가 같은 블록으로
// 돌아온다.
internal object DocumentRows {
    fun write(
        statement: UpdateBuilder<*>,
        document: Document,
    ) {
        val header = document.header
        statement[DocumentsTable.spaceId] = header.spaceId.value
        statement[DocumentsTable.path] = header.path.value
        statement[DocumentsTable.activePath] = header.path.value.takeUnless { document.isTrashed }
        statement[DocumentsTable.title] = header.title
        statement[DocumentsTable.type] = header.type
        statement[DocumentsTable.status] = header.properties.status
        statement[DocumentsTable.tags] = tagsOf(header.properties.tags)
        statement[DocumentsTable.assignee] = header.properties.assignee
        statement[DocumentsTable.body] = bodyOf(document.blocks)
        statement[DocumentsTable.searchText] =
            (listOf(header.title) + document.blocks.map { it.plainText() }).joinToString("\n").lowercase()
        statement[DocumentsTable.revision] = document.revision
        statement[DocumentsTable.version] = document.version
        statement[DocumentsTable.updatedAt] = document.lifecycle.updatedAt.utc()
        statement[DocumentsTable.trashedAt] = document.lifecycle.trashedAt?.utc()
    }

    fun document(row: ResultRow): Document =
        Document.restore(
            DocumentId(row[DocumentsTable.id]),
            header(row),
            blocksOf(row[DocumentsTable.body], row[DocumentsTable.type]),
            lifecycle(row),
        )

    // 헤더와 수명 주기 열만 읽으므로 본문 없이 조회한 행도 변환할 수 있다.
    fun head(row: ResultRow): DocumentHead = DocumentHead(DocumentId(row[DocumentsTable.id]), header(row), lifecycle(row))

    fun header(row: ResultRow): DocumentHeader =
        DocumentHeader(
            SpaceId(row[DocumentsTable.spaceId]),
            DocumentPath(row[DocumentsTable.path]),
            row[DocumentsTable.title],
            DocumentProperties.of(tagsFrom(row[DocumentsTable.tags]), row[DocumentsTable.status], row[DocumentsTable.assignee]),
            row[DocumentsTable.type],
        )

    fun lifecycle(row: ResultRow): DocumentLifecycle =
        DocumentLifecycle(
            row[DocumentsTable.revision],
            row[DocumentsTable.createdAt].toInstant(),
            row[DocumentsTable.updatedAt].toInstant(),
            row[DocumentsTable.trashedAt]?.toInstant(),
            row[DocumentsTable.version],
        )

    fun bodyOf(blocks: List<Block>): String = BlockMarkdown.write(blocks, annotated = true)

    fun blocksOf(
        body: String,
        type: String = "doc",
    ): List<Block> = MarkdownReader.readBlocks(body, type).map { it.block }

    // 태그를 " a b "처럼 저장해, 태그 필터가 " a "를 부분 문자열로 찾게 한다.
    fun tagsOf(tags: List<String>): String = tags.joinToString(" ", " ", " ")

    fun tagsFrom(value: String): List<String> = value.split(' ').filter(String::isNotEmpty)
}
