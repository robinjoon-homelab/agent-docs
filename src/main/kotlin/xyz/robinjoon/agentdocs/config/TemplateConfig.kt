package xyz.robinjoon.agentdocs.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.json.JsonMapper
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.BlockJson
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.ExposedTemplateRepository
import xyz.robinjoon.agentdocs.workspace.application.port.input.TemplateUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.output.TemplateRepository
import xyz.robinjoon.agentdocs.workspace.application.service.BuiltInDocumentTemplates
import xyz.robinjoon.agentdocs.workspace.application.service.TemplateService
import xyz.robinjoon.agentdocs.workspace.application.service.WriteJournal

@Configuration
class TemplateConfig {
    @Bean
    fun templateRepository(json: JsonMapper): TemplateRepository =
        ExposedTemplateRepository(
            encodeBlocks = { blocks -> json.writeValueAsString(blocks.map(BlockJson::write)) },
            decodeBlocks = { body -> json.readTree(body).values().map(BlockJson::read) },
        )

    @Bean
    fun templateUseCase(
        templates: TemplateRepository,
        workspace: WorkspacePersistence,
        journal: WriteJournal,
        properties: AgentDocsProperties,
    ): TemplateUseCase =
        TemplateService(templates, workspace.spaces, journal, workspace.assets, BuiltInDocumentTemplates.originals, properties.publicUrl)
}
