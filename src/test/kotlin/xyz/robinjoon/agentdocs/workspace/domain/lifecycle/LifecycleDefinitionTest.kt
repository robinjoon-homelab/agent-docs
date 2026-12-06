package xyz.robinjoon.agentdocs.workspace.domain.lifecycle

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import java.util.UUID

class LifecycleDefinitionTest {
    private val question = LifecycleState(UUID.randomUUID(), "질문 수집", "확인할 질문을 모은다.")
    private val evidence = LifecycleState(UUID.randomUUID(), "자료 대조", "읽은 자료에서 근거를 찾는다.")
    private val space = SpaceId(UUID.randomUUID())

    @Test
    fun `creating independent copies remaps state identities and retains the submitted start`() {
        val original = mutableListOf(question, evidence)
        val first = LifecycleDefinition.create(space, "자료 읽기", evidence.id, original)
        val second = LifecycleDefinition.create(space, "자료 읽기", evidence.id, original)
        original.clear()

        assertThat(first.id).isNotEqualTo(second.id)
        assertThat(first.states.map(LifecycleState::id)).doesNotContain(question.id, evidence.id, second.startStateId)
        assertThat(first.states.map(LifecycleState::name)).containsExactly(question.name, evidence.name)
        assertThat(first.requireState(first.startStateId).name).isEqualTo(evidence.name)
    }

    @Test
    fun `reordering and renaming keeps identities while save cannot remove a state`() {
        val saved = LifecycleDefinition.create(space, "자료 읽기", question.id, listOf(question, evidence))
        val (first, second) = saved.states
        val edited = saved.change("새 이름", second.id, listOf(second, first.copy(meaning = "새 의미")))

        assertThat(edited.states.map(LifecycleState::id)).containsExactly(second.id, first.id)
        assertThat(edited.startStateId).isEqualTo(second.id)
        assertThat(edited.requireState(first.id).meaning).isEqualTo("새 의미")
        assertThat(edited.version).isEqualTo(saved.version + 1)
        assertThatThrownBy { saved.change(saved.name, first.id, listOf(first)) }.isInstanceOf(InvalidLifecycleException::class.java)
    }

    @Test
    fun `removing the start uses the explicit destination and never removes the final state`() {
        val saved = LifecycleDefinition.create(space, "자료 읽기", question.id, listOf(question, evidence))
        val (first, second) = saved.states
        val removed = saved.remove(first.id, second.id)

        assertThat(removed.startStateId).isEqualTo(second.id)
        assertThat(removed.states).containsExactly(second)
        assertThatThrownBy { saved.remove(first.id, null) }.isInstanceOf(InvalidLifecycleException::class.java)
        assertThatThrownBy { saved.remove(first.id, evidence.id) }.isInstanceOf(InvalidLifecycleException::class.java)
        assertThatThrownBy { removed.remove(second.id, null) }.isInstanceOf(InvalidLifecycleException::class.java)
    }
}
