package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Join
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.update
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.BlockId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentHeader
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentPath
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentProperties
import xyz.robinjoon.agentdocs.workspace.domain.document.history.ChangeOrigin
import xyz.robinjoon.agentdocs.workspace.domain.document.history.ChangePeriod
import xyz.robinjoon.agentdocs.workspace.domain.document.history.Revision
import xyz.robinjoon.agentdocs.workspace.domain.document.history.RevisionChange
import xyz.robinjoon.agentdocs.workspace.domain.document.history.RevisionContent

// 리비전과 행 사이의 변환이다. 바뀐 블록 ID는 공백으로 구분해 저장한다.
internal object RevisionRows {
    fun insert(
        revision: Revision,
        pending: Boolean = false,
    ) {
        DocumentRevisionsTable.insert {
            it[documentId] = revision.documentId.value
            it[this.revision] = revision.number
            it[this.pending] = pending
            it[createdAt] =
                revision.change.period.createdAt
                    .utc()
            write(it, revision)
        }
    }

    // 교체하는 리비전은 항상 최신 리비전이며, 작성자가 계속 입력하는 동안에만 교체한다.
    fun replace(revision: Revision) {
        val updated =
            DocumentRevisionsTable.update({
                (DocumentRevisionsTable.documentId eq revision.documentId.value) and
                    (DocumentRevisionsTable.revision eq revision.number) and (DocumentRevisionsTable.pending eq true)
            }) { write(it, revision) }
        check(updated == 1) { "Revision to replace does not exist: ${revision.documentId} rev ${revision.number}" }
    }

    fun revision(row: ResultRow): Revision {
        val header =
            DocumentHeader(
                SpaceId(row[DocumentRevisionsTable.spaceId]),
                DocumentPath(row[DocumentRevisionsTable.path]),
                row[DocumentRevisionsTable.title],
                DocumentProperties.of(
                    DocumentRows.tagsFrom(row[DocumentRevisionsTable.tags]),
                    row[DocumentRevisionsTable.status],
                    row[DocumentRevisionsTable.assignee],
                ),
                row[DocumentRevisionsTable.type],
            )
        val content =
            RevisionContent.of(
                header,
                DocumentRows.blocksOf(row[DocumentRevisionsTable.body], row[DocumentRevisionsTable.type]),
                row[DocumentRevisionsTable.trashed],
            )
        return Revision(
            DocumentId(row[DocumentRevisionsTable.documentId]),
            row[DocumentRevisionsTable.revision],
            content,
            change(row),
            row[DocumentRevisionsTable.version],
            name(row),
        )
    }

    // change(row)가 읽는 열이다. 본문 없이 변경 정보만 읽을 때 이 열만 고른다.
    val changeColumns: List<Column<*>> =
        DocumentRevisionsTable.actor.columns +
            listOf(
                DocumentRevisionsTable.changeSource,
                DocumentRevisionsTable.codeReferences,
                DocumentRevisionsTable.importProvenance,
                DocumentRevisionsTable.summary,
                DocumentRevisionsTable.changedBlocks,
                DocumentRevisionsTable.createdAt,
                DocumentRevisionsTable.updatedAt,
                DocumentRevisionsTable.kind,
            )

    fun change(row: ResultRow): RevisionChange =
        RevisionChange
            .restore(
                ChangeOrigin(
                    DocumentRevisionsTable.actor.read(row),
                    row[DocumentRevisionsTable.changeSource],
                    RevisionMetadataCodec.readReferences(row[DocumentRevisionsTable.codeReferences]),
                    RevisionMetadataCodec.readProvenance(row[DocumentRevisionsTable.importProvenance]),
                ),
                row[DocumentRevisionsTable.summary],
                row[DocumentRevisionsTable.changedBlocks].split(' ').filter(String::isNotEmpty).map(::BlockId),
                ChangePeriod(row[DocumentRevisionsTable.createdAt].toInstant(), row[DocumentRevisionsTable.updatedAt].toInstant()),
            ).withKind(row[DocumentRevisionsTable.kind])

    // 리비전과 그 이름을 쿼리 한 번으로 읽는다. LEFT JOIN이라 이름이 없는 리비전도 빠지지 않는다.
    fun named(): Join =
        DocumentRevisionsTable.join(RevisionNamesTable, JoinType.LEFT, additionalConstraint = {
            (DocumentRevisionsTable.documentId eq RevisionNamesTable.documentId) and
                (DocumentRevisionsTable.revision eq RevisionNamesTable.revision)
        })

    // 행은 named()에서 가져와야 한다. 이름이 없는 리비전은 null로 읽힌다.
    fun name(row: ResultRow): String? = row.getOrNull(RevisionNamesTable.name)

    private fun write(
        statement: UpdateBuilder<*>,
        revision: Revision,
    ) {
        statement[DocumentRevisionsTable.version] = revision.version
        statement[DocumentRevisionsTable.codeReferences] = RevisionMetadataCodec.references(revision.change.origin.codeReferences)
        statement[DocumentRevisionsTable.importProvenance] = RevisionMetadataCodec.provenance(revision.change.origin.importProvenance)
        val header = revision.content.header
        statement[DocumentRevisionsTable.spaceId] = header.spaceId.value
        statement[DocumentRevisionsTable.path] = header.path.value
        statement[DocumentRevisionsTable.title] = header.title
        statement[DocumentRevisionsTable.type] = header.type
        statement[DocumentRevisionsTable.status] = header.properties.status
        statement[DocumentRevisionsTable.tags] = DocumentRows.tagsOf(header.properties.tags)
        statement[DocumentRevisionsTable.assignee] = header.properties.assignee
        statement[DocumentRevisionsTable.body] = DocumentRows.bodyOf(revision.content.blocks)
        statement[DocumentRevisionsTable.trashed] = revision.content.trashed
        DocumentRevisionsTable.actor.write(statement, revision.change.origin.actor)
        statement[DocumentRevisionsTable.changeSource] = revision.change.origin.source
        statement[DocumentRevisionsTable.summary] = revision.change.summary
        statement[DocumentRevisionsTable.kind] = revision.change.kind
        statement[DocumentRevisionsTable.changedBlocks] = revision.change.changedBlocks.joinToString(" ") { it.value }
        statement[DocumentRevisionsTable.updatedAt] =
            revision.change.period.updatedAt
                .utc()
    }
}
