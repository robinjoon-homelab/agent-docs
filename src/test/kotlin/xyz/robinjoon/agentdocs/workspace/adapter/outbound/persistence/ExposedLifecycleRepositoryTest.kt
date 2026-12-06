package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import xyz.robinjoon.agentdocs.support.persistence.MigratedH2Database
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.PersistenceFixtures.space
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleState
import java.util.UUID

class ExposedLifecycleRepositoryTest {
    private val database = MigratedH2Database()
    private val definitions = ExposedLifecycleRepository()

    @AfterEach
    fun closeDatabase() = database.close()

    @Test
    fun `global custom and built in definitions both appear but a foreign local definition does not`() {
        val (one, two) = database.inTransaction { listOf(space("one"), space("two")).map(ExposedSpaceRepository()::add) }
        val start = LifecycleState(UUID.randomUUID(), "시작", "작업을 시작한다")
        val global = LifecycleDefinition.create(null, "확인 작업", start.id, listOf(start))
        val local = LifecycleDefinition.create(one.id, global.name, start.id, listOf(start))
        database.inTransaction {
            definitions.add(global)
            definitions.add(local)
        }

        assertThat(database.inTransaction { definitions.list(one.id) }.filterNot { it.builtIn })
            .containsExactlyInAnyOrder(global, local)
        val elsewhere = database.inTransaction { definitions.list(two.id) }
        assertThat(elsewhere.filterNot { it.builtIn }).containsExactly(global)
        assertThat(elsewhere.filter { it.builtIn }.map { it.name }).containsExactly("자료 읽기")
    }

    @Test
    fun `stored definitions and order are scoped and the only preset is the product example`() {
        val (one, two) = database.inTransaction { listOf(space("one"), space("two")).map(ExposedSpaceRepository()::add) }
        val start = LifecycleState(UUID.randomUUID(), "모으기", "질문을 모은다")
        val end = LifecycleState(UUID.randomUUID(), "답하기", "근거와 답을 기록한다")
        val definition = LifecycleDefinition.create(one.id, "확인 작업", start.id, listOf(start, end))
        database.inTransaction { definitions.add(definition) }
        val edited =
            database.inTransaction {
                val current = requireNotNull(definitions.lock(definition.id))
                val ordered = current.states.reversed()
                current.change(current.name, ordered.first().id, ordered).also(definitions::update)
            }

        val scoped = database.inTransaction { definitions.list(one.id) }
        assertThat(scoped.filter { !it.builtIn }).containsExactly(edited)
        assertThat(edited.states.map(LifecycleState::name)).containsExactly("답하기", "모으기")
        val preset = database.inTransaction { definitions.list(two.id) }.single()
        assertThat(preset.builtIn).isTrue()
        assertThat(preset.name).isEqualTo("자료 읽기")
        assertThat(preset.states.map(LifecycleState::name)).containsExactly("질문 수집", "자료 대조")
    }
}
