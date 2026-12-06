package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.mcp

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import xyz.robinjoon.agentdocs.config.McpConfig
import xyz.robinjoon.agentdocs.support.web.RestDocsWebTest
import xyz.robinjoon.agentdocs.support.web.documented
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.agent
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.agentAccess
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.at
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.connectionId
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.documentId
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.ownerAccess
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.spaceId
import xyz.robinjoon.agentdocs.workspace.application.model.InvalidRequestException
import xyz.robinjoon.agentdocs.workspace.application.model.ThreadQuery
import xyz.robinjoon.agentdocs.workspace.application.model.ThreadView
import xyz.robinjoon.agentdocs.workspace.application.model.UploadPass
import xyz.robinjoon.agentdocs.workspace.application.model.UploadedAsset
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentQueryUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.NavigationUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.SearchUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.ThreadUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.UploadGrantUseCase
import xyz.robinjoon.agentdocs.workspace.domain.asset.Asset
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetContent
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetId
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetMediaType
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetOrigin
import xyz.robinjoon.agentdocs.workspace.domain.document.ChangeSource
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import xyz.robinjoon.agentdocs.workspace.domain.thread.Anchor
import xyz.robinjoon.agentdocs.workspace.domain.thread.AnchorResolution
import xyz.robinjoon.agentdocs.workspace.domain.thread.Comment
import xyz.robinjoon.agentdocs.workspace.domain.thread.CommentId
import xyz.robinjoon.agentdocs.workspace.domain.thread.CommentThread
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadId
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadLocation
import xyz.robinjoon.agentdocs.workspace.domain.thread.ThreadStatus
import java.util.UUID
import org.junit.jupiter.params.provider.Arguments as TestArguments

class McpArgumentsApiDocumentationTest : RestDocsWebTest() {
    private val threads = mockk<ThreadUseCase>()
    private val queries =
        mockk<DocumentQueryUseCase> {
            every { open(any(), any()) } returns
                xyz.robinjoon.agentdocs.workspace.application.model.DocumentView(
                    xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures
                        .document(),
                    xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.space,
                    emptyList(),
                )
        }
    private val documents = mockk<DocumentUseCase>()
    private val search = mockk<SearchUseCase>()
    private val documentAssets = mockk<xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentAssetUseCase>()
    private val assets = mockk<xyz.robinjoon.agentdocs.workspace.application.port.input.AssetUseCase>()
    private val uploads = mockk<UploadGrantUseCase>()
    private val navigation = mockk<NavigationUseCase>()
    private val tools =
        listOf(
            CommentsQueryTool(threads, mockk()),
            CommentsWriteTool(threads, mockk()),
            DocsReadTool(queries, mockk()),
            DocsListTool(queries),
            DocsCreateTool(documents, mockk(relaxed = true), mockk()),
            DocsEditTool(documents, mockk(relaxed = true), queries),
            DocsMoveTool(documents, mockk(relaxed = true)),
            DocsHistoryTool(queries, documents, mockk(relaxed = true)),
            DocsSearchTool(search),
            NavigationTool(navigation),
            DocsUploadTool(assets, uploads, "https://docs.example.com/api/uploads", documentAssets),
            ChangesSinceTool(mockk()),
            SpacesResolveTool(mockk()),
        )
    private val json = JsonMapper.builder().build()
    private val meters = SimpleMeterRegistry()
    private val config = McpConfig()
    private val mapper = config.mcpJsonMapper(json)
    private val settings = McpSettings(setOf("https://docs.example.com"))

    // Building the server installs it as the transport's handler.
    private val transport =
        config.mcpTransport(mapper, settings).also {
            config.mcpServer(it, tools, config.mcpToolSpecifications(json, meters), mapper)
        }
    private val mockMvc = restDocsMockMvc(config.mcpRoutes(transport))
    private val thread =
        CommentThread.open(
            ThreadId(UUID.fromString("66666666-6666-4666-8666-666666666666")),
            ThreadLocation(spaceId, documentId, Anchor.Document, 3),
            Comment.write(CommentId(UUID.fromString("77777777-7777-4777-8777-777777777777")), ownerAccess.actor, "확인해 주세요", at),
            at,
        )

    @Test
    fun `docs_search accepts an explicit all spaces search`() {
        every { search.search(agentAccess, "설계", null, allSpaces = true) } returns emptyList()

        call("docs_search", """{"query":"설계","allSpaces":true}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(false))
            .andExpect(jsonPath("$.result.content[0].text").value("""{"hits":[]}"""))
            .andDo(
                documented(
                    "mcp-search-all-spaces",
                    requestFields(
                        fieldWithPath("jsonrpc").description("2.0"),
                        fieldWithPath("id").description("요청 ID"),
                        fieldWithPath("method").description("tools/call"),
                        fieldWithPath("params.name").description("docs_search"),
                        fieldWithPath("params.arguments.query").description("제목·본문·댓글에서 찾을 글자, 1~100자"),
                        fieldWithPath("params.arguments.space").type(JsonFieldType.STRING).optional().description("검색할 스페이스 주소"),
                        fieldWithPath("params.arguments.allSpaces").optional().description("true이면 보관한 공간을 포함해 접근 가능한 모든 스페이스를 검색"),
                    ),
                ),
            )
    }

    @ParameterizedTest
    @MethodSource("singleSpaceSearches")
    fun `docs_search accepts a default or named single space search`(
        arguments: String,
        slug: String?,
    ) {
        every { search.search(agentAccess, "설계", slug?.let(::SpaceSlug), allSpaces = false) } returns emptyList()

        call("docs_search", arguments)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(false))
            .andExpect(jsonPath("$.result.content[0].text").value("""{"hits":[]}"""))
    }

    @Test
    fun `docs_search returns the scope correction as a tool error`() {
        val fix = "Choose a space or set allSpaces=true"
        every { search.search(agentAccess, "설계", SpaceSlug("agent-docs"), allSpaces = true) } throws
            InvalidRequestException("space and allSpaces=true cannot be combined", fix)

        call("docs_search", """{"query":"설계","space":"agent-docs","allSpaces":true}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(true))
            .andExpect(jsonPath("$.result.content[0].text", containsString("\"code\":\"invalid\"")))
            .andExpect(jsonPath("$.result.content[0].text", containsString(fix)))
            .andDo(documented("mcp-search-conflicting-scope"))
    }

    @Test
    fun `a scalar comment status fails the input schema as a tool error`() {
        call("comments_query", """{"status":"resolved"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(true))
            .andExpect(jsonPath("$.result.content[0].text", containsString("comments_query")))
            .andExpect(jsonPath("$.result.content[0].text", containsString("input validation failed")))
            .andDo(
                documented(
                    "mcp-invalid-argument",
                    requestFields(
                        fieldWithPath("jsonrpc").description("2.0"),
                        fieldWithPath("id").description("요청 ID"),
                        fieldWithPath("method").description("tools/call"),
                        fieldWithPath("params.name").description("comments_query"),
                        fieldWithPath("params.arguments.status").description("잘못된 문자열 예시. [\"resolved\"]처럼 문자열 배열로 전달한다"),
                    ),
                    responseFields(
                        fieldWithPath("jsonrpc").description("2.0"),
                        fieldWithPath("id").description("요청 ID"),
                        fieldWithPath("result.content[].type").description("text"),
                        fieldWithPath("result.isError").description("입력이 도구의 inputSchema에 맞지 않으면 true"),
                        fieldWithPath("result.content[].text").description("어느 인자가 어떻게 어긋났는지 알려 주는 검증 메시지"),
                    ),
                ),
            )
    }

    @Test
    fun `a string array of resolved statuses returns resolved threads`() {
        val resolved = requireNotNull(thread.resolve(ownerAccess.actor, at))
        every {
            threads.query(
                agentAccess,
                ThreadQuery(null, null, setOf(ThreadStatus.RESOLVED), null, null, null, flowTargets = true),
            )
        } returns
            listOf(ThreadView(resolved, AnchorResolution.Attached(null, null), null))

        call("comments_query", """{"status":["resolved"]}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(false))
            .andExpect(jsonPath("$.result.content[0].text", containsString("\"id\":\"${thread.id}\"")))
            .andExpect(jsonPath("$.result.content[0].text", containsString("\"status\":\"resolved\"")))
    }

    @Test
    fun `a missing status queries open threads`() {
        every {
            threads.query(
                agentAccess,
                ThreadQuery(null, null, setOf(ThreadStatus.OPEN), null, null, null, flowTargets = true),
            )
        } returns
            listOf(ThreadView(thread, AnchorResolution.Attached(null, null), null))

        call("comments_query", "{}")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(false))
            .andExpect(jsonPath("$.result.content[0].text", containsString("\"status\":\"open\"")))
    }

    @Test
    fun `docs_upload without a file hands back a one-time command that sends the token in a header`() {
        val context = WriteContext(agentAccess, ChangeSource.MCP, null, null)
        every { uploads.grant(context, SpaceSlug("agent-docs"), "흐름") } returns UploadPass(connectionId, "s3cret", at)

        call("docs_upload", """{"space":"agent-docs","alt":"흐름"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(false))
            .andExpect(jsonPath("$.result.content[0].text", containsString("Authorization: Bearer adt_u_$connectionId.s3cret")))
            .andExpect(jsonPath("$.result.content[0].text", containsString("<FILE_PATH>")))
            .andExpect(jsonPath("$.result.content[0].text", containsString("no quotes or escaping")))
            .andExpect(jsonPath("$.result.content[0].text", containsString("https://docs.example.com/api/uploads")))
            .andExpect(jsonPath("$.result.content[0].text", containsString("\"expiresAt\":\"$at\"")))
    }

    @Test
    fun `a direct upload retry displays the first Markdown label`() {
        val context = WriteContext(agentAccess, ChangeSource.MCP, "upload", null)
        val asset =
            Asset.upload(
                AssetId(UUID.randomUUID()),
                spaceId,
                AssetContent.of(AssetMediaType.PNG, byteArrayOf(1)),
                AssetOrigin("photo.png", null, agentAccess.actor, at),
            )
        every { assets.upload(context, SpaceSlug("agent-docs"), any(), "changed") } returns UploadedAsset(asset, "first")

        call("docs_upload", """{"space":"agent-docs","contentBase64":"AQ==","alt":"changed","opId":"upload"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(false))
            .andExpect(jsonPath("$.result.content[0].text", containsString("![first](asset:${asset.id})")))
    }

    @Test
    fun `requesting a fresh upload command with a retry key asks for a new command`() {
        call("docs_upload", """{"space":"agent-docs","opId":"upload"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(true))
            .andExpect(jsonPath("$.result.content[0].text", containsString("omit opId")))
    }

    @Test
    fun `a personal navigation write accepts a retry key`() {
        val context = WriteContext(agentAccess, ChangeSource.MCP, "visit", null)
        every { navigation.recordView(context, documentId) } just Runs

        call("docs_navigation", """{"action":"view","document":"$documentId","opId":"visit"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(false))
            .andExpect(jsonPath("$.result.content[0].text", containsString("\"saved\":true")))
    }

    @Test
    fun `base64 that does not decode says how to upload without writing the file out`() {
        call("docs_upload", """{"space":"agent-docs","contentBase64":"A"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(true))
            .andExpect(jsonPath("$.result.content[0].text", containsString("leave out contentBase64")))
    }

    @Test
    fun `HTML source resolves a transferred document logical asset reference`() {
        val id =
            xyz.robinjoon.agentdocs.workspace.domain.asset
                .AssetId(UUID.randomUUID())
        val bytes = "<html>transferred</html>".toByteArray()
        val asset =
            xyz.robinjoon.agentdocs.workspace.domain.asset.Asset.upload(
                xyz.robinjoon.agentdocs.workspace.domain.asset
                    .AssetId(UUID.randomUUID()),
                spaceId,
                xyz.robinjoon.agentdocs.workspace.domain.asset.AssetContent.of(
                    xyz.robinjoon.agentdocs.workspace.domain.asset.AssetMediaType.HTML,
                    bytes,
                ),
                xyz.robinjoon.agentdocs.workspace.domain.asset
                    .AssetOrigin("preview.html", null, agentAccess.actor, at),
            )
        every { documentAssets.source(agentAccess, documentId, id) } returns
            xyz.robinjoon.agentdocs.workspace.application.model
                .AssetSource(asset, bytes.toString(Charsets.UTF_8), null)
        call("docs_upload", """{"space":"agent-docs","document":"$documentId","assetId":"$id"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(false))
            .andExpect(jsonPath("$.result.content[0].text", containsString(id.toString())))
            .andExpect(jsonPath("$.result.content[0].text", containsString("transferred")))
            .andDo(
                documented(
                    "mcp-upload-document-source",
                    requestFields(
                        fieldWithPath("jsonrpc").description("2.0"),
                        fieldWithPath("id").description("요청 ID"),
                        fieldWithPath("method").description("tools/call"),
                        fieldWithPath("params.name").description("docs_upload"),
                        fieldWithPath("params.arguments.space").description("기존 필수 스페이스 slug"),
                        fieldWithPath("params.arguments.document").description("선택 문서 UUID. assetId와 함께 주면 현재 문서 권한·실제 참조와 바인딩으로 원문 조회"),
                        fieldWithPath("params.arguments.assetId").description("불변 본문에 기록된 논리 첨부 UUID"),
                    ),
                    responseFields(
                        fieldWithPath("jsonrpc").description("2.0"),
                        fieldWithPath("id").description("요청 ID"),
                        fieldWithPath("result.isError").description("false"),
                        fieldWithPath("result.content[].type").description("text"),
                        fieldWithPath("result.content[].text").description("JSON: assetId는 불변 논리 참조 ID, source는 현재 문서 권한으로 읽은 바인딩 HTML 원문"),
                    ),
                ),
            )
    }

    @Test
    fun `HTML source rejects an unrelated document reference`() {
        val id =
            xyz.robinjoon.agentdocs.workspace.domain.asset
                .AssetId(UUID.randomUUID())
        every { documentAssets.source(agentAccess, documentId, id) } throws
            xyz.robinjoon.agentdocs.workspace.application.port.input
                .AssetNotFoundException(id)
        call("docs_upload", """{"space":"agent-docs","document":"$documentId","assetId":"$id"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(true))
            .andExpect(jsonPath("$.result.content[0].text", containsString("not_found")))
    }

    @ParameterizedTest
    @MethodSource("invalidArguments")
    fun `tools reject arguments that do not match their input schema`(
        tool: String,
        arguments: String,
        name: String,
    ) {
        call(tool, arguments)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.result.isError").value(true))
            .andExpect(jsonPath("$.result.content[0].text", containsString("input validation failed")))
            .andExpect(jsonPath("$.result.content[0].text", containsString(name)))
    }

    private fun call(
        tool: String,
        arguments: String,
    ): ResultActions =
        mockMvc.perform(
            post("/mcp")
                .principal(agent)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$tool","arguments":$arguments}}"""),
        )

    companion object {
        @JvmStatic
        fun singleSpaceSearches(): List<TestArguments> =
            listOf(
                TestArguments.of("""{"query":"설계"}""", null),
                TestArguments.of("""{"query":"설계","allSpaces":false}""", null),
                TestArguments.of("""{"query":"설계","space":"agent-docs"}""", "agent-docs"),
            )

        @JvmStatic
        fun invalidArguments(): List<TestArguments> =
            listOf(
                TestArguments.of("comments_query", """{"status":["resolved",1]}""", "status"),
                TestArguments.of("comments_query", """{"status":null}""", "status"),
                TestArguments.of("comments_query", """{"document":1}""", "document"),
                TestArguments.of("comments_query", """{"since":true}""", "since"),
                TestArguments.of("comments_query", """{"opId":1}""", "opId"),
                TestArguments.of("comments_query", """{"summary":[]}""", "summary"),
                TestArguments.of(
                    "comments_write",
                    """{"action":"reply","thread":"$documentId","body":"reply","markAnswered":"true"}""",
                    "markAnswered",
                ),
                TestArguments.of("comments_write", """{"action":"link","revision":"1"}""", "revision"),
                TestArguments.of("docs_read", """{"blocks":"para01"}""", "blocks"),
                TestArguments.of("docs_read", """{"cursor":"1"}""", "cursor"),
                TestArguments.of("docs_list", """{"trashed":"true"}""", "trashed"),
                TestArguments.of("docs_create", """{"tags":[1]}""", "tags"),
                TestArguments.of("docs_edit", """{"answering":true}""", "answering"),
                TestArguments.of("docs_move", """{"tags":"tag"}""", "tags"),
                TestArguments.of("docs_move", """{"baseVersion":"1"}""", "baseVersion"),
                TestArguments.of("docs_move", """{"assignee":false}""", "assignee"),
                TestArguments.of("docs_history", """{"document":"$documentId","action":"diff","from":1,"to":"2"}""", "to"),
                TestArguments.of("docs_search", """{"query":"text","space":false}""", "space"),
                TestArguments.of("docs_search", """{"query":"text","allSpaces":"true"}""", "allSpaces"),
                TestArguments.of(
                    "docs_upload",
                    """{"space":"agent-docs","url":"https://example.com/image.png","alt":true}""",
                    "alt",
                ),
                TestArguments.of("docs_upload", """{"space":"agent-docs","document":1}""", "document"),
                TestArguments.of("changes_since", """{"limit":"100"}""", "limit"),
                TestArguments.of("spaces_resolve", """{"remote":[]}""", "remote"),
            )
    }
}
