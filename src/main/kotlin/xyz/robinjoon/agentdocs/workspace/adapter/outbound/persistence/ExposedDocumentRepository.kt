package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.notInList
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentFilter
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentHead
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentListing
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentLocation
import xyz.robinjoon.agentdocs.workspace.application.model.PendingRevision
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentPath
import xyz.robinjoon.agentdocs.workspace.domain.document.PathTakenException
import xyz.robinjoon.agentdocs.workspace.domain.document.history.Revision
import java.time.Instant

class ExposedDocumentRepository : DocumentRepository {
    override fun nameRevision(
        id: DocumentId,
        revision: Int,
        name: String?,
    ) {
        RevisionNamesTable.deleteWhere { (documentId eq id.value) and (RevisionNamesTable.revision eq revision) }
        if (name != null) {
            RevisionNamesTable.insert {
                it[documentId] = id.value
                it[RevisionNamesTable.revision] = revision
                it[RevisionNamesTable.name] = name
            }
        }
    }

    // ID는 무작위 UUID이므로, 고유 제약 위반은 휴지통 밖의 다른 문서가 그 경로를 쓰고 있다는 뜻이다.
    override fun add(
        document: Document,
        revision: Revision,
    ): Document {
        DocumentAssetWriteGuard.document(document)
        try {
            DocumentsTable.insert {
                it[id] = document.id.value
                it[createdAt] = document.lifecycle.createdAt.utc()
                DocumentRows.write(it, document)
            }
        } catch (exception: ExposedSQLException) {
            if (exception.isUniqueViolation()) throw PathTakenException(document.header.path, exception)
            throw exception
        }
        RevisionRows.insert(revision)
        writeMarks(document, revision)
        return selectById(document.id).single().let(DocumentRows::document)
    }

    override fun update(
        document: Document,
        revision: Revision,
        amended: Boolean,
    ): Document {
        DocumentAssetWriteGuard.document(document, revision.change.kind)
        try {
            val updated = DocumentsTable.update({ DocumentsTable.id eq document.id.value }) { DocumentRows.write(it, document) }
            check(updated == 1) { "Document to update does not exist: ${document.id}" }
        } catch (exception: ExposedSQLException) {
            if (exception.isUniqueViolation()) throw PathTakenException(document.header.path, exception)
            throw exception
        }
        if (amended) RevisionRows.replace(revision) else RevisionRows.insert(revision)
        writeMarks(document, revision)
        return selectById(document.id).single().let(DocumentRows::document)
    }

    override fun pending(id: DocumentId): PendingRevision? =
        DocumentRevisionsTable
            .select(RevisionRows.changeColumns + DocumentRevisionsTable.revision + DocumentRevisionsTable.version)
            .where {
                (DocumentRevisionsTable.documentId eq id.value) and (DocumentRevisionsTable.pending eq true)
            }.singleOrNull()
            ?.let {
                PendingRevision(it[DocumentRevisionsTable.revision], it[DocumentRevisionsTable.version], RevisionRows.change(it))
            }

    override fun savePending(
        document: Document,
        revision: Revision,
    ): Document {
        DocumentAssetWriteGuard.document(document, revision.change.kind)
        DocumentsTable.update({ DocumentsTable.id eq document.id.value }) { DocumentRows.write(it, document) }
        if (pending(document.id) == null) RevisionRows.insert(revision, pending = true) else RevisionRows.replace(revision)
        writeMarks(document, revision)
        return document
    }

    // 확정은 리비전 번호 하나만 바꾸므로 그 열만 쓴다. 확정 표시를 실제로 바꾼 행이 있을 때만 문서의 현재 리비전을
    // 올려, 이미 확정된 리비전을 두 번 세지 않는다.
    override fun confirmPending(
        document: Document,
        pending: PendingRevision,
    ): Document {
        check(pending.number == document.revision + 1 && pending.version == document.version)
        val marked =
            DocumentRevisionsTable.update({
                (DocumentRevisionsTable.documentId eq document.id.value) and
                    (DocumentRevisionsTable.revision eq pending.number) and (DocumentRevisionsTable.pending eq true)
            }) { it[this.pending] = false }
        if (marked != 1) return document
        val confirmed = document.confirmRevision()
        DocumentsTable.update({ DocumentsTable.id eq document.id.value }) { it[revision] = confirmed.revision }
        return confirmed
    }

    override fun expiredPending(
        now: Instant,
        after: DocumentId?,
        limit: Int,
    ): List<DocumentId> =
        DocumentRevisionsTable
            .select(DocumentRevisionsTable.documentId)
            .where {
                (DocumentRevisionsTable.pending eq true) and
                    (
                        (DocumentRevisionsTable.updatedAt lessEq now.minusSeconds(30).utc()) or
                            (DocumentRevisionsTable.createdAt lessEq now.minusSeconds(600).utc())
                    )
            }.apply { if (after != null) andWhere { DocumentRevisionsTable.documentId greater after.value } }
            .orderBy(DocumentRevisionsTable.documentId to SortOrder.ASC)
            .limit(limit)
            .map { DocumentId(it[DocumentRevisionsTable.documentId]) }

    override fun lockTrashedUnder(
        space: SpaceId,
        path: DocumentPath,
    ): List<Document> = under(space, path).andWhere { DocumentsTable.trashedAt.isNotNull() }.forUpdate().map(DocumentRows::document)

    override fun findById(id: DocumentId): Document? = selectById(id).singleOrNull()?.let(DocumentRows::document)

    override fun findByIds(ids: List<DocumentId>): List<Document> {
        if (ids.isEmpty()) return emptyList()
        val found = DocumentsTable.selectAll().where { DocumentsTable.id inList ids.map { it.value } }.map(DocumentRows::document)
        val byId = found.associateBy { it.id }
        return ids.mapNotNull(byId::get)
    }

    override fun findHead(id: DocumentId): DocumentHead? =
        DocumentsTable
            .select(headColumns)
            .where { DocumentsTable.id eq id.value }
            .singleOrNull()
            ?.let(DocumentRows::head)

    override fun findHeads(ids: List<DocumentId>): List<DocumentHead> {
        if (ids.isEmpty()) return emptyList()
        val byId =
            DocumentsTable
                .select(headColumns)
                .where { DocumentsTable.id inList ids.map { it.value } }
                .map(DocumentRows::head)
                .associateBy { it.id }
        return ids.mapNotNull(byId::get)
    }

    override fun findByIdForUpdate(id: DocumentId): Document? = selectById(id).forUpdate().singleOrNull()?.let(DocumentRows::document)

    // 운영 PostgreSQL과 테스트 H2(PostgreSQL 모드) 모두 FOR UPDATE SKIP LOCKED를 받는다.
    override fun lockIfFree(id: DocumentId): Document? = selectById(id).forUpdate(skipLocked).singleOrNull()?.let(DocumentRows::document)

    override fun findByPath(
        space: SpaceId,
        path: DocumentPath,
    ): Document? =
        DocumentsTable
            .selectAll()
            .where { (DocumentsTable.spaceId eq space.value) and (DocumentsTable.activePath eq path.value) }
            .singleOrNull()
            ?.let(DocumentRows::document)

    // active_path는 휴지통 밖 문서만 채우므로 이 열로 찾으면 휴지통 문서는 저절로 빠진다. 경로가 바인드 한도를 넘을
    // 만큼 많으면 나눠 읽어 합친다. 경로마다 살아 있는 문서는 하나라 합쳐도 겹치지 않는다.
    override fun liveIdsAt(
        space: SpaceId,
        paths: Collection<DocumentPath>,
    ): Map<DocumentPath, DocumentId> =
        paths
            .map { it.value }
            .distinct()
            .chunked(BindLimits.MAX_IN_LIST)
            .flatMap { chunk ->
                DocumentsTable
                    .select(DocumentsTable.id, DocumentsTable.path)
                    .where { (DocumentsTable.spaceId eq space.value) and (DocumentsTable.activePath inList chunk) }
                    .map { DocumentPath(it[DocumentsTable.path]) to DocumentId(it[DocumentsTable.id]) }
            }.toMap()

    override fun lockLiveAt(
        space: SpaceId,
        paths: List<DocumentPath>,
    ): List<Document> {
        if (paths.isEmpty()) return emptyList()
        return DocumentsTable
            .selectAll()
            .where { (DocumentsTable.spaceId eq space.value) and (DocumentsTable.activePath inList paths.map { it.value }) }
            .forUpdate()
            .map(DocumentRows::document)
    }

    override fun lockLiveUnder(
        space: SpaceId,
        path: DocumentPath,
    ): List<Document> =
        under(space, path)
            .andWhere { DocumentsTable.trashedAt.isNull() }
            .forUpdate()
            .map(DocumentRows::document)
            .sortedBy { it.header.path.value }

    override fun lockTrashedTogether(
        space: SpaceId,
        path: DocumentPath,
        trashedAt: Instant,
    ): List<Document> =
        under(space, path)
            .andWhere { DocumentsTable.trashedAt eq trashedAt.utc() }
            .forUpdate()
            .map(DocumentRows::document)
            .sortedBy { it.header.path.value }

    override fun lockLastTrashedAt(
        space: SpaceId,
        path: DocumentPath,
    ): Document? =
        DocumentsTable
            .selectAll()
            .where {
                (DocumentsTable.spaceId eq space.value) and (DocumentsTable.path eq path.value) and
                    DocumentsTable.trashedAt.isNotNull()
            }.orderBy(DocumentsTable.trashedAt to SortOrder.DESC)
            .limit(1)
            .forUpdate()
            .singleOrNull()
            ?.let(DocumentRows::document)

    override fun livePaths(): List<DocumentLocation> =
        DocumentsTable
            .select(DocumentsTable.spaceId, DocumentsTable.path)
            .where { DocumentsTable.trashedAt.isNull() }
            .map { DocumentLocation(SpaceId(it[DocumentsTable.spaceId]), DocumentPath(it[DocumentsTable.path])) }

    // 누가 만들었는지 알려고 최신 리비전과 조인한다. 본문은 읽지 않는다.
    override fun list(
        spaces: Set<SpaceId>,
        filter: DocumentFilter,
        limit: Int,
    ): List<DocumentListing> {
        if (spaces.isEmpty()) return emptyList()
        val latest =
            DocumentsTable.join(DocumentRevisionsTable, JoinType.INNER, additionalConstraint = {
                (DocumentsTable.id eq DocumentRevisionsTable.documentId) and (DocumentsTable.version eq DocumentRevisionsTable.version)
            })
        val columns = DocumentsTable.columns - DocumentsTable.body - DocumentsTable.searchText + DocumentRevisionsTable.actor.columns
        val query = latest.select(columns).where { DocumentsTable.spaceId inList spaces.map { it.value } }
        return filtered(query, filter)
            .orderBy(DocumentsTable.updatedAt to SortOrder.DESC, DocumentsTable.id to SortOrder.DESC)
            .limit(limit)
            .map {
                DocumentListing(
                    DocumentId(it[DocumentsTable.id]),
                    DocumentRows.header(it),
                    DocumentRows.lifecycle(it),
                    DocumentRevisionsTable.actor.read(it),
                )
            }
    }

    override fun trashedBefore(cutoff: Instant): List<DocumentId> =
        DocumentsTable
            .select(DocumentsTable.id)
            .where { DocumentsTable.trashedAt less cutoff.utc() }
            .map { DocumentId(it[DocumentsTable.id]) }

    // 스레드, 인박스 항목, 블록 표시는 이 문서에만 딸려 있다. 올린 첨부는 다른 리비전이나 문서가 보여 줄 수 있으므로
    // 남긴다.
    override fun delete(id: DocumentId) {
        val threads = ThreadsTable.select(ThreadsTable.id).where { ThreadsTable.documentId eq id.value }.map { it[ThreadsTable.id] }
        ThreadRows.deleteThreads(threads)
        InboxItemsTable.deleteWhere { InboxItemsTable.documentId eq id.value }
        DocumentBlockMarksTable.deleteWhere { DocumentBlockMarksTable.documentId eq id.value }
        RevisionNamesTable.deleteWhere { documentId eq id.value }
        DocumentRevisionsTable.deleteWhere { DocumentRevisionsTable.documentId eq id.value }
        DocumentsTable.deleteWhere { DocumentsTable.id eq id.value }
    }

    private fun filtered(
        query: Query,
        filter: DocumentFilter,
    ): Query {
        query.andWhere { if (filter.trashed) DocumentsTable.trashedAt.isNotNull() else DocumentsTable.trashedAt.isNull() }
        filter.status?.let { status -> query.andWhere { DocumentsTable.status eq status } }
        filter.tag?.let { tag -> query.andWhere { DocumentsTable.tags like LikePatterns.containing(" $tag ") } }
        filter.folder?.let { folder -> query.andWhere { DocumentsTable.path like LikePatterns.startingWith("${folder.trimEnd('/')}/") } }
        filter.after?.let { cursor ->
            val time = cursor.updatedAt.utc()
            query.andWhere {
                (DocumentsTable.updatedAt less time) or ((DocumentsTable.updatedAt eq time) and (DocumentsTable.id less cursor.id))
            }
        }
        return query
    }

    // 블록 표시는 블록의 마지막 변경을 기록한다. 문서에 더는 없는 블록의 표시는 지운다.
    // 포함 검사는 집합으로 해서 블록 수와 바뀐 블록 수의 곱만큼 비교하지 않고, 새 표시는 JDBC 배치 한 번으로 넣는다.
    // 배치는 행마다 따로 매개변수를 보내므로 블록 5,000개여도 문장 하나의 매개변수 한도에 걸리지 않는다.
    private fun writeMarks(
        document: Document,
        revision: Revision,
    ) {
        val current = document.blocks.mapTo(LinkedHashSet()) { it.id.value }
        val changed =
            revision.change.changedBlocks
                .map { it.value }
                .filter { it in current }
        DocumentBlockMarksTable.deleteWhere {
            (documentId eq document.id.value) and ((blockId inList changed) or (blockId notInList current))
        }
        val changedAt =
            revision.change.period.updatedAt
                .utc()
        DocumentBlockMarksTable.batchInsert(changed, shouldReturnGeneratedValues = false) { block ->
            this[DocumentBlockMarksTable.documentId] = document.id.value
            this[DocumentBlockMarksTable.blockId] = block
            this[DocumentBlockMarksTable.revision] = revision.number
            DocumentBlockMarksTable.actor.write(this, revision.change.origin.actor)
            this[DocumentBlockMarksTable.changedAt] = changedAt
        }
    }

    // 그 경로에 슬래시를 붙인 문자열로 시작하는 경로다. 그래서 payments/retry는 payments 아래에 있지만 payments-old는
    // 아니다.
    private fun under(
        space: SpaceId,
        path: DocumentPath,
    ): Query =
        DocumentsTable
            .selectAll()
            .where { (DocumentsTable.spaceId eq space.value) and (DocumentsTable.path like LikePatterns.startingWith("$path/")) }

    private fun selectById(id: DocumentId): Query = DocumentsTable.selectAll().where { DocumentsTable.id eq id.value }

    private companion object {
        val skipLocked = ForUpdateOption.PostgreSQL.ForUpdate(ForUpdateOption.PostgreSQL.MODE.SKIP_LOCKED)

        // 저장된 본문과 거기서 만든 검색용 텍스트를 뺀 모든 열이다.
        val headColumns = DocumentsTable.columns - DocumentsTable.body - DocumentsTable.searchText
    }
}
