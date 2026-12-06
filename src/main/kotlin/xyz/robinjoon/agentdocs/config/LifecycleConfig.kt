package xyz.robinjoon.agentdocs.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.ExposedLifecycleAssignmentStore
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.ExposedLifecycleReplayStore
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.ExposedLifecycleRepository
import xyz.robinjoon.agentdocs.workspace.application.port.input.LifecycleUseCase
import xyz.robinjoon.agentdocs.workspace.application.service.LifecycleService
import xyz.robinjoon.agentdocs.workspace.application.service.WriteJournal

@Configuration(proxyBeanMethods = false)
class LifecycleConfig {
    @Bean
    fun lifecycleUseCase(
        workspace: WorkspacePersistence,
        journal: WriteJournal,
    ): LifecycleUseCase =
        LifecycleService(
            ExposedLifecycleRepository(),
            ExposedLifecycleAssignmentStore(),
            workspace.documents,
            workspace.spaces,
            journal,
            ExposedLifecycleReplayStore(),
        )
}
