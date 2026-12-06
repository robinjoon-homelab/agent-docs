package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web

import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.relaxedResponseFields
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import xyz.robinjoon.agentdocs.support.web.RestDocsWebTest
import xyz.robinjoon.agentdocs.support.web.documented
import xyz.robinjoon.agentdocs.workspace.application.model.TemplateDraft
import xyz.robinjoon.agentdocs.workspace.application.port.input.TemplateNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.TemplateUseCase
import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope
import xyz.robinjoon.agentdocs.workspace.domain.document.markdown.MarkdownReader
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate
import xyz.robinjoon.agentdocs.workspace.domain.template.TemplateContent
import java.util.UUID

class TemplateApiDocumentationTest : RestDocsWebTest() {
    private val templates = mockk<TemplateUseCase>()
    private val mvc = restDocsMockMvc(TemplateController(templates), WorkspaceExceptionHandler())
    private val slug = WebFixtures.space.slug
    private val blocks = MarkdownReader.readBlocks("# 제목\n\n첫 문단").map { it.block }
    private val template = DocumentTemplate.restore(UUID.randomUUID(), WebFixtures.spaceId, 2, TemplateContent.of("기록 양식", blocks))

    @Test
    fun `list names and versions without returning the body`() {
        every { templates.list(any(), slug) } returns listOf(template)
        mvc
            .perform(get(PATH, slug.value).principal(WebFixtures.owner))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].id").value(template.id.toString()))
            .andExpect(jsonPath("$[0].version").value(2))
            .andExpect(jsonPath("$[0].blocks").doesNotExist())
            .andDo(documented("template-list"))
    }

    @Test
    fun `read a saved native body and reject an older version`() {
        every { templates.read(any(), slug, template.id) } returns template
        mvc
            .perform(get("$PATH/{id}", slug.value, template.id).param("version", "2").principal(WebFixtures.owner))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.blocks[0].type").value("heading"))
            .andExpect(jsonPath("$.blocks.length()").value(2))
            .andDo(
                documented(
                    "template-read",
                    relaxedResponseFields(
                        fieldWithPath("id").description("템플릿 식별자"),
                        fieldWithPath("name").description("템플릿 이름"),
                        fieldWithPath("version").description("저장본 버전"),
                        fieldWithPath("builtIn").description("읽기 전용 기본 제공 원본 여부"),
                        fieldWithPath("scope").description("space는 현재 스페이스, global은 모든 스페이스"),
                        fieldWithPath("blocks").description("일반 문서와 같은 순서의 전체 블록"),
                    ),
                ),
            )
        mvc
            .perform(get("$PATH/{id}", slug.value, template.id).param("version", "1").principal(WebFixtures.owner))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.currentVersion").value(2))
    }

    @Test
    fun `save a native markdown body with a version guard`() {
        every { templates.save(any(), slug, match<TemplateDraft> { it.baseVersion == 1 && it.blocks.size == 2 }) } returns template
        mvc
            .perform(
                put(PATH, slug.value)
                    .principal(WebFixtures.owner)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"id":"${template.id}","baseVersion":1,"name":"기록 양식","markdown":"# 제목\n\n첫 문단","opId":"template-save"}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(2))
            .andDo(
                documented(
                    "template-save",
                    requestFields(
                        fieldWithPath("id").description("수정할 사용자 템플릿 식별자").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("baseVersion").description("수정 기준 버전").type(JsonFieldType.NUMBER).optional(),
                        fieldWithPath("scope").description("새 원본·사본의 범위. 생략하면 space").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("name").description("템플릿 이름"),
                        fieldWithPath("markdown").description("일반 문서 마크다운 본문").type(JsonFieldType.STRING).optional(),
                        fieldWithPath("blocks").description("마크다운 대신 보낼 전체 블록 배열").type(JsonFieldType.ARRAY).optional(),
                        fieldWithPath("opId").description("멱등 키").type(JsonFieldType.STRING).optional(),
                    ),
                ),
            )
    }

    @Test
    fun `save a global custom template with explicit scope`() {
        val global = DocumentTemplate.create(null, "공유 기록", emptyList())
        every { templates.save(any(), slug, match<TemplateDraft> { it.scope == LibraryScope.GLOBAL }) } returns global

        mvc
            .perform(
                put(PATH, slug.value)
                    .principal(WebFixtures.owner)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"name":"공유 기록","scope":"global","blocks":[]}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.scope").value("global"))
            .andExpect(jsonPath("$.builtIn").value(false))
            .andDo(documented("template-global-save"))
    }

    @Test
    fun `invisible template is not found`() {
        every { templates.read(any(), slug, template.id) } throws TemplateNotFoundException(template.id)
        mvc
            .perform(get("$PATH/{id}", slug.value, template.id).principal(WebFixtures.owner))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("not_found"))
    }

    private companion object {
        const val PATH = "/api/spaces/{slug}/templates"
    }
}
