package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web

import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import xyz.robinjoon.agentdocs.support.web.RestDocsWebTest
import xyz.robinjoon.agentdocs.support.web.documented
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentCreationDraft
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentView
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentWrite
import xyz.robinjoon.agentdocs.workspace.application.model.LifecycleSelection
import xyz.robinjoon.agentdocs.workspace.application.model.VersionedTemplate
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentCreationUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentQueryUseCase
import java.util.UUID

class ConfiguredDocumentApiDocumentationTest : RestDocsWebTest() {
    private val creation = mockk<DocumentCreationUseCase>()
    private val queries = mockk<DocumentQueryUseCase>()
    private val mvc =
        restDocsMockMvc(DocumentController(mockk(), queries, mockk(), mockk(relaxed = true), creation), WorkspaceExceptionHandler())
    private val document = WebFixtures.document()
    private val space = WebFixtures.space

    @Test
    fun `create a document with the previewed template and selected starting definition`() {
        val template = VersionedTemplate(UUID.randomUUID(), 3)
        val lifecycle = LifecycleSelection(UUID.randomUUID(), 2)
        every { queries.open(any(), document.id) } returns DocumentView(document, space, emptyList())
        every {
            creation.create(
                any(),
                space.slug,
                match<DocumentCreationDraft> { it.choices.template == template && it.choices.lifecycle == lifecycle },
            )
        } returns DocumentWrite(document, document.revision, emptyList(), false, false)

        mvc
            .perform(
                post("/api/spaces/{slug}/documents", space.slug.value)
                    .principal(WebFixtures.owner)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"template":{"id":"${template.id}","version":3},"lifecycle":{"definitionId":"${lifecycle.definitionId}","version":2},"opId":"create"}""",
                    ),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.id").value(document.id.toString()))
            .andDo(
                documented(
                    "document-create-configured",
                    requestFields(
                        fieldWithPath("template.id").description("미리 본 템플릿 식별자").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("template.version").description("미리 본 템플릿 버전").type(JsonFieldType.NUMBER).optional(),
                        fieldWithPath("lifecycle.definitionId").description("시작 상태를 적용할 정의 식별자").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("lifecycle.version").description("선택한 정의 버전").type(JsonFieldType.NUMBER).optional(),
                        fieldWithPath("title").description("제목을 직접 지정할 때 사용").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("path").description("문서 경로를 직접 지정할 때 사용").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("parentPath").description("경로를 자동으로 정할 때의 부모 경로").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("opId").description("멱등 키").type(JsonFieldType.STRING).optional(),
                    ),
                ),
            )
    }
}
