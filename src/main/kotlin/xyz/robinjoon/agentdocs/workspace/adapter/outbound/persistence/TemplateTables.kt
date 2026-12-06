package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate

internal object DocumentTemplatesTable : Table("document_templates") {
    val id = javaUUID("id")
    val spaceId = javaUUID("space_id").nullable()
    val version = integer("template_version")
    val name = varchar("template_name", DocumentTemplate.MAX_NAME_LENGTH)
    val body = text("body")

    override val primaryKey = PrimaryKey(id)
}

internal object TemplateSaveResultsTable : Table("template_save_results") {
    val id = javaUUID("template_id")
    val spaceId = javaUUID("space_id").nullable()
    val version = integer("template_version")
    val name = varchar("template_name", DocumentTemplate.MAX_NAME_LENGTH)
    val body = text("body")

    override val primaryKey = PrimaryKey(id, version)
}

internal object TemplateAssetReferencesTable : Table("template_asset_references") {
    val templateId = javaUUID("template_id")
    val assetId = javaUUID("asset_id")

    override val primaryKey = PrimaryKey(templateId, assetId)
}

internal object TemplateSavedAssetReferencesTable : Table("template_saved_asset_references") {
    val templateId = javaUUID("template_id")
    val version = integer("template_version")
    val assetId = javaUUID("asset_id")

    override val primaryKey = PrimaryKey(templateId, version, assetId)
}
