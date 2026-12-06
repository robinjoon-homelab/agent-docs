package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetId
import xyz.robinjoon.agentdocs.workspace.domain.document.AssetReferences
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate

internal object TemplateAssetReferences {
    private const val QUERY_BATCH_SIZE = 5000

    fun replaceCurrent(template: DocumentTemplate) {
        TemplateAssetReferencesTable.deleteWhere { templateId eq template.id }
        TemplateAssetReferencesTable.batchInsert(AssetReferences.of(template.blocks), shouldReturnGeneratedValues = false) { asset ->
            this[TemplateAssetReferencesTable.templateId] = template.id
            this[TemplateAssetReferencesTable.assetId] = asset.value
        }
    }

    fun retainSnapshot(template: DocumentTemplate) {
        TemplateSavedAssetReferencesTable.batchInsert(AssetReferences.of(template.blocks), shouldReturnGeneratedValues = false) { asset ->
            this[TemplateSavedAssetReferencesTable.templateId] = template.id
            this[TemplateSavedAssetReferencesTable.version] = template.version
            this[TemplateSavedAssetReferencesTable.assetId] = asset.value
        }
    }

    fun shared(assets: Set<AssetId>): Set<AssetId> =
        assets
            .map { it.value }
            .chunked(QUERY_BATCH_SIZE)
            .flatMapTo(HashSet()) { ids ->
                val current =
                    TemplateAssetReferencesTable
                        .select(TemplateAssetReferencesTable.assetId)
                        .where { TemplateAssetReferencesTable.assetId inList ids }
                        .withDistinct()
                val saved =
                    TemplateSavedAssetReferencesTable
                        .select(TemplateSavedAssetReferencesTable.assetId)
                        .where { TemplateSavedAssetReferencesTable.assetId inList ids }
                        .withDistinct()
                current.map { AssetId(it[TemplateAssetReferencesTable.assetId]) } +
                    saved.map { AssetId(it[TemplateSavedAssetReferencesTable.assetId]) }
            }
}
