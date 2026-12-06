package xyz.robinjoon.agentdocs.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.mcp.LifecyclesReadTool
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.mcp.LifecyclesWriteTool
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.mcp.McpTool
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.mcp.TemplatesReadTool
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.mcp.TemplatesSaveTool
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentCreationUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.LifecycleUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.TemplateUseCase
import xyz.robinjoon.agentdocs.workspace.application.service.DocumentCreationService
import xyz.robinjoon.agentdocs.workspace.application.service.WriteJournal

@Configuration(proxyBeanMethods = false)
class DocumentCreationConfig(
    private val workspace: WorkspacePersistence,
    private val journal: WriteJournal,
) {
    @Bean
    fun documentCreation(
        documents: DocumentUseCase,
        templates: TemplateUseCase,
        lifecycles: LifecycleUseCase,
    ): DocumentCreationUseCase = DocumentCreationService(documents, templates, lifecycles, workspace.spaces, workspace.documents, journal)

    @Bean
    fun templatesReadTool(templates: TemplateUseCase): McpTool = TemplatesReadTool(templates)

    @Bean
    fun templatesSaveTool(templates: TemplateUseCase): McpTool = TemplatesSaveTool(templates)

    @Bean
    fun lifecyclesReadTool(lifecycles: LifecycleUseCase): McpTool = LifecyclesReadTool(lifecycles)

    @Bean
    fun lifecyclesWriteTool(lifecycles: LifecycleUseCase): McpTool = LifecyclesWriteTool(lifecycles)
}
