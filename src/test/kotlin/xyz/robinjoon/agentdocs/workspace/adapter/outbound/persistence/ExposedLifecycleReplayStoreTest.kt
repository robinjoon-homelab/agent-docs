package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import xyz.robinjoon.agentdocs.support.persistence.MigratedH2Database
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.PersistenceFixtures.at
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleReplayRecord
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleWriteResult
import xyz.robinjoon.agentdocs.workspace.application.model.OperationKey
import xyz.robinjoon.agentdocs.workspace.application.model.OperationRecord
import xyz.robinjoon.agentdocs.workspace.application.model.OperationResultState
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleState
import java.util.UUID

class ExposedLifecycleReplayStoreTest {
    private val database = MigratedH2Database()
    private val store = ExposedLifecycleReplayStore()

    @AfterEach
    fun closeDatabase() = database.close()

    @Test
    fun `replays preserve the original definition and assignment snapshots`() {
        val first = LifecycleState(UUID.randomUUID(), "질문", "질문을 모은다")
        val second = LifecycleState(UUID.randomUUID(), "답변", "근거를 비교한다")
        val definition = LifecycleDefinition.create(SpaceId(UUID.randomUUID()), "자료 읽기", first.id, listOf(first, second))
        val document = DocumentId(UUID.randomUUID())
        val removal =
            LifecycleWriteResult.Definition(
                definition.remove(definition.startStateId, definition.states.last().id),
                listOf(document),
            )
        val link = LifecycleWriteResult.Assignment(LifecycleAssignment(definition.id, removal.value.startStateId, 3))
        val removalKey = OperationKey("writer", "remove")
        val moveKey = OperationKey("writer", "move")
        val removalSnapshot = LifecycleReplayRecord("first", removal)
        val linkSnapshot = LifecycleReplayRecord("second", link)

        database.inTransaction {
            val journal = ExposedOperationStore()
            journal.save(removalKey, OperationRecord("lifecycle.remove", definition.id, null, state = OperationResultState.COMPLETED), at)
            journal.save(moveKey, OperationRecord("lifecycle.move", document.value, null, state = OperationResultState.COMPLETED), at)
            store.save(removalKey, removalSnapshot)
            store.save(moveKey, linkSnapshot)
        }

        assertThat(database.inTransaction { store.find(removalKey) }).isEqualTo(removalSnapshot)
        assertThat(database.inTransaction { store.find(moveKey) }).isEqualTo(linkSnapshot)
    }
}
