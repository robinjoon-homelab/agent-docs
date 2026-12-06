package xyz.robinjoon.agentdocs.workspace.application.port.output

import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleReplayRecord
import xyz.robinjoon.agentdocs.workspace.application.model.OperationKey

interface LifecycleReplayStore {
    fun find(key: OperationKey): LifecycleReplayRecord?

    fun save(
        key: OperationKey,
        record: LifecycleReplayRecord,
    )
}
