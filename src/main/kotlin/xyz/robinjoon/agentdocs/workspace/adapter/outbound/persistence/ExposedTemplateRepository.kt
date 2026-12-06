package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import xyz.robinjoon.agentdocs.workspace.application.model.VersionedTemplate
import xyz.robinjoon.agentdocs.workspace.application.port.output.TemplateRepository
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate
import xyz.robinjoon.agentdocs.workspace.domain.template.TemplateContent
import java.util.UUID

class ExposedTemplateRepository(
    private val encodeBlocks: (List<Block>) -> String,
    private val decodeBlocks: (String) -> List<Block>,
) : TemplateRepository {
    override fun list(spaceId: SpaceId): List<DocumentTemplate> =
        DocumentTemplatesTable
            .selectAll()
            .where { (DocumentTemplatesTable.spaceId eq spaceId.value) or DocumentTemplatesTable.spaceId.isNull() }
            .orderBy(DocumentTemplatesTable.name to SortOrder.ASC, DocumentTemplatesTable.id to SortOrder.ASC)
            .map(::current)

    override fun find(
        spaceId: SpaceId,
        id: UUID,
    ): DocumentTemplate? = inSpace(spaceId, id).singleOrNull()?.let(::current)

    override fun findForWrite(
        spaceId: SpaceId,
        id: UUID,
    ): DocumentTemplate? = inSpace(spaceId, id).forUpdate().singleOrNull()?.let(::current)

    override fun add(template: DocumentTemplate) {
        DocumentTemplatesTable.insert {
            it[id] = template.id
            it[spaceId] = template.spaceId?.value
            it[version] = template.version
            it[name] = template.name
            it[body] = encodeBlocks(template.blocks)
        }
        TemplateAssetReferences.replaceCurrent(template)
    }

    override fun update(template: DocumentTemplate) {
        val count =
            DocumentTemplatesTable.update({
                (DocumentTemplatesTable.id eq template.id) and
                    (DocumentTemplatesTable.spaceId eq template.spaceId?.value) and
                    (DocumentTemplatesTable.version eq template.version - 1)
            }) {
                it[version] = template.version
                it[name] = template.name
                it[body] = encodeBlocks(template.blocks)
            }
        check(count == 1) { "updating a template requires its locked previous version" }
        TemplateAssetReferences.replaceCurrent(template)
    }

    override fun findSaved(
        spaceId: SpaceId,
        selection: VersionedTemplate,
    ): DocumentTemplate? =
        savedVersion(selection)
            .andWhere { (TemplateSaveResultsTable.spaceId eq spaceId.value) or TemplateSaveResultsTable.spaceId.isNull() }
            .singleOrNull()
            ?.let(::saved)

    override fun remember(template: DocumentTemplate) {
        val space = template.spaceId
        val selection = VersionedTemplate(template.id, template.version)
        if (!savedVersion(selection).empty()) return
        TemplateSaveResultsTable.insert {
            it[id] = template.id
            it[spaceId] = space?.value
            it[version] = template.version
            it[name] = template.name
            it[body] = encodeBlocks(template.blocks)
        }
        TemplateAssetReferences.retainSnapshot(template)
    }

    private fun savedVersion(selection: VersionedTemplate) =
        TemplateSaveResultsTable
            .selectAll()
            .where {
                (TemplateSaveResultsTable.id eq selection.id) and
                    (TemplateSaveResultsTable.version eq selection.version)
            }

    private fun inSpace(
        spaceId: SpaceId,
        id: UUID,
    ) = DocumentTemplatesTable
        .selectAll()
        .where {
            ((DocumentTemplatesTable.spaceId eq spaceId.value) or DocumentTemplatesTable.spaceId.isNull()) and
                (DocumentTemplatesTable.id eq id)
        }

    private fun current(row: ResultRow): DocumentTemplate =
        DocumentTemplate.restore(
            row[DocumentTemplatesTable.id],
            row[DocumentTemplatesTable.spaceId]?.let(::SpaceId),
            row[DocumentTemplatesTable.version],
            TemplateContent.of(row[DocumentTemplatesTable.name], decodeBlocks(row[DocumentTemplatesTable.body])),
        )

    private fun saved(row: ResultRow): DocumentTemplate =
        DocumentTemplate.restore(
            row[TemplateSaveResultsTable.id],
            row[TemplateSaveResultsTable.spaceId]?.let(::SpaceId),
            row[TemplateSaveResultsTable.version],
            TemplateContent.of(row[TemplateSaveResultsTable.name], decodeBlocks(row[TemplateSaveResultsTable.body])),
        )
}
