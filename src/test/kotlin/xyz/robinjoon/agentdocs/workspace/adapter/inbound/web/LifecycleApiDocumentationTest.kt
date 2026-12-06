package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web

import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import xyz.robinjoon.agentdocs.support.web.RestDocsWebTest
import xyz.robinjoon.agentdocs.support.web.documented
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleBoard
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleCard
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleConflictException
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalDraft
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalImpact
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleRemovalResult
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleSelection
import xyz.robinjoon.agentdocs.workspace.application.port.input.LifecycleUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.PermissionDeniedException
import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleAssignment
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleDefinition
import xyz.robinjoon.agentdocs.workspace.domain.lifecycle.LifecycleState
import java.util.UUID

class LifecycleApiDocumentationTest : RestDocsWebTest() {
    private val lifecycles = mockk<LifecycleUseCase>()
    private val mvc = restDocsMockMvc(LifecycleController(lifecycles), WorkspaceExceptionHandler())
    private val space = WebFixtures.space
    private val document = WebFixtures.document()
    private val first = LifecycleState(UUID.randomUUID(), "확인", "검토할 내용을 확인합니다.")
    private val next = LifecycleState(UUID.randomUUID(), "검토", "검토 결과를 남깁니다.")
    private val definition = LifecycleDefinition.create(space.id, "문서 검토", first.id, listOf(first, next))
    private val start = definition.states[0]
    private val destination = definition.states[1]

    @Test
    fun `list definitions and read the board in state order`() {
        every { lifecycles.list(any(), space.slug) } returns listOf(definition)
        every { lifecycles.board(any(), space.slug, definition.id) } returns
            LifecycleBoard(definition, listOf(LifecycleCard(document.id, document.header.title, destination.id, 2)))
        mvc
            .perform(get(DEFINITIONS, space.slug.value).principal(WebFixtures.owner))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].startStateId").value(start.id.toString()))
            .andDo(documented("lifecycle-list"))
        mvc
            .perform(get("$DEFINITION/board", space.slug.value, definition.id).principal(WebFixtures.owner))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.definition.states[0].id").value(start.id.toString()))
            .andExpect(jsonPath("$.cards[0].stateId").value(destination.id.toString()))
            .andDo(documented("lifecycle-board"))
    }

    @Test
    fun `list attachable definitions excludes built in examples`() {
        every { lifecycles.listAttachable(any(), space.slug) } returns emptyList()
        mvc
            .perform(get(DEFINITIONS, space.slug.value).param("attachable", "true").principal(WebFixtures.owner))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$").isEmpty)
            .andDo(documented("lifecycle-attachable-list"))
    }

    @Test
    fun `save a global definition with ordered states and an explicit start`() {
        val global = LifecycleDefinition.create(null, definition.name, first.id, listOf(first, next))
        every { lifecycles.save(any(), space.slug, match { it.scope == LibraryScope.GLOBAL }) } returns global
        mvc
            .perform(
                put(DEFINITIONS, space.slug.value)
                    .principal(WebFixtures.owner)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"name":"문서 검토","scope":"global","states":[{"id":"${first.id}","name":"확인","meaning":"검토 준비"}],"startStateId":"${first.id}","opId":"save"}""",
                    ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.startStateId").value(global.startStateId.toString()))
            .andExpect(jsonPath("$.scope").value("global"))
            .andExpect(jsonPath("$.builtIn").value(false))
            .andDo(
                documented(
                    "lifecycle-save",
                    requestFields(
                        fieldWithPath("id").description("수정할 정의 식별자").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("baseVersion").description("수정 기준 버전").type(JsonFieldType.NUMBER).optional(),
                        fieldWithPath("scope").description("새 정의·사본의 범위. 생략하면 space").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("name").description("정의 이름"),
                        fieldWithPath("states[].id").description("상태 식별자. 새 정의를 저장하면 재발급됩니다."),
                        fieldWithPath("states[].name").description("상태 표시 이름"),
                        fieldWithPath("states[].meaning").description("상태 의미"),
                        fieldWithPath("startStateId").description("시작 상태 식별자"),
                        fieldWithPath("opId").description("멱등 키").type(JsonFieldType.STRING).optional(),
                    ),
                ),
            )
    }

    @Test
    fun `an unconnected document can attach in a middle state`() {
        every { lifecycles.getAssignment(any(), document.id) } returns null
        every { lifecycles.attach(any(), document.id, match { it.stateId == destination.id }) } returns
            LifecycleAssignment(definition.id, destination.id, 1)
        mvc
            .perform(get(ASSIGNMENT, document.id).principal(WebFixtures.owner))
            .andExpect(status().isNoContent)
            .andDo(documented("lifecycle-document-unassigned"))
        mvc
            .perform(
                put(ASSIGNMENT, document.id)
                    .principal(WebFixtures.owner)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"definitionId":"${definition.id}","definitionVersion":1,"stateId":"${destination.id}","documentVersion":1,"opId":"attach"}""",
                    ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.stateId").value(destination.id.toString()))
            .andDo(
                documented(
                    "lifecycle-attach",
                    requestFields(
                        fieldWithPath("definitionId").description("연결할 정의 식별자"),
                        fieldWithPath("definitionVersion").description("조회한 정의 버전"),
                        fieldWithPath("stateId").description("정의에서 명시한 상태"),
                        fieldWithPath("documentVersion").description("조회한 문서 본문 버전"),
                        fieldWithPath("expectedVersion").description("이미 연결된 경우 현재 연결 버전").type(JsonFieldType.NUMBER).optional(),
                        fieldWithPath("opId").description("멱등 키").type(JsonFieldType.STRING).optional(),
                    ),
                ),
            )
    }

    @Test
    fun `move one document and surface a version conflict`() {
        every { lifecycles.move(any(), document.id, match { it.version == 1 }) } returns
            LifecycleAssignment(definition.id, destination.id, 2)
        every { lifecycles.move(any(), document.id, match { it.version == 2 }) } throws LifecycleConflictException("state changed")
        mvc
            .perform(move(1))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(2))
            .andDo(
                documented(
                    "lifecycle-move",
                    requestFields(
                        fieldWithPath("definitionId").description("현재 정의 식별자"),
                        fieldWithPath("definitionVersion").description("조회한 정의 버전"),
                        fieldWithPath("expectedStateId").description("조회한 현재 상태"),
                        fieldWithPath("destinationId").description("같은 정의 안에서 옮길 상태"),
                        fieldWithPath("version").description("조회한 문서 연결 버전"),
                        fieldWithPath("opId").description("멱등 키").type(JsonFieldType.STRING).optional(),
                    ),
                ),
            )
        mvc.perform(move(2)).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("conflict"))
    }

    @Test
    fun `remove a saved state with the reviewed impact and one destination`() {
        every { lifecycles.removalImpact(any(), space.slug, LifecycleSelection(definition.id, 1), start.id) } returns
            LifecycleRemovalImpact(3, listOf(destination), "impact-key")
        every {
            lifecycles.remove(
                any(),
                space.slug,
                definition.id,
                match<LifecycleRemovalDraft> { it.impactToken == "impact-key" },
            )
        } returns
            LifecycleRemovalResult(definition.remove(start.id, destination.id), 3)
        mvc
            .perform(get(REMOVAL, space.slug.value, definition.id, start.id).param("version", "1").principal(WebFixtures.owner))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.affectedCount").value(3))
            .andDo(documented("lifecycle-removal-impact"))
        mvc
            .perform(
                post(REMOVAL, space.slug.value, definition.id, start.id)
                    .principal(WebFixtures.owner)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"version":1,"destinationId":"${destination.id}","impactToken":"impact-key","expectedAffectedCount":3,"opId":"remove"}""",
                    ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.startStateId").value(destination.id.toString()))
            .andExpect(jsonPath("$.movedCount").value(3))
            .andDo(
                documented(
                    "lifecycle-remove",
                    requestFields(
                        fieldWithPath("version").description("영향 조회에 사용한 정의 버전"),
                        fieldWithPath("destinationId").description("전체 문서의 목적 상태 또는 새 시작 상태").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("impactToken").description("제거 영향 조회가 반환한 대상 집합 토큰"),
                        fieldWithPath("expectedAffectedCount").description("사용자가 확인한 대상 수").type(JsonFieldType.NUMBER).optional(),
                        fieldWithPath("opId").description("멱등 키").type(JsonFieldType.STRING).optional(),
                    ),
                ),
            )
    }

    @Test
    fun `a count without an impact token does not allow removal`() {
        mvc
            .perform(
                post(REMOVAL, space.slug.value, definition.id, start.id)
                    .principal(WebFixtures.owner)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"version":1,"destinationId":"${destination.id}","expectedAffectedCount":1}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("invalid"))
            .andExpect(jsonPath("$.detail").value("impactToken is required"))
            .andDo(documented("lifecycle-remove-token-required"))
    }

    @Test
    fun `forbidden impact sends no data about protected documents`() {
        every { lifecycles.removalImpact(any(), space.slug, LifecycleSelection(definition.id, 1), start.id) } throws
            PermissionDeniedException(Permission.EDIT, "removing a lifecycle state")
        mvc
            .perform(get(REMOVAL, space.slug.value, definition.id, start.id).param("version", "1").principal(WebFixtures.owner))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.affectedCount").doesNotExist())
            .andExpect(jsonPath("$.destinations").doesNotExist())
    }

    private fun move(version: Int) =
        post("$ASSIGNMENT/move", document.id)
            .principal(WebFixtures.owner)
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """{"definitionId":"${definition.id}","definitionVersion":1,"expectedStateId":"${start.id}","destinationId":"${destination.id}","version":$version}""",
            )

    private companion object {
        const val DEFINITIONS = "/api/spaces/{slug}/lifecycles"
        const val DEFINITION = "$DEFINITIONS/{definitionId}"
        const val REMOVAL = "$DEFINITION/states/{stateId}/removal"
        const val ASSIGNMENT = "/api/documents/{id}/lifecycle"
    }
}
