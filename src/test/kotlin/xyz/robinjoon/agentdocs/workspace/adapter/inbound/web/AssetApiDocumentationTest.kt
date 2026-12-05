package xyz.robinjoon.agentdocs.workspace.adapter.inbound.web

import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.requestHeaders
import org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.multipart
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.partWithName
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.restdocs.request.RequestDocumentation.requestParts
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import xyz.robinjoon.agentdocs.access.application.model.UploadToken
import xyz.robinjoon.agentdocs.support.web.RestDocsWebTest
import xyz.robinjoon.agentdocs.support.web.documented
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.agent
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.agentAccess
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.at
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.connectionId
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.owner
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.ownerAccess
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.spaceId
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.webContext
import xyz.robinjoon.agentdocs.workspace.application.model.AssetFile
import xyz.robinjoon.agentdocs.workspace.application.model.DownloadedImage
import xyz.robinjoon.agentdocs.workspace.application.model.UploadedAsset
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.AssetUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.UploadGrantUseCase
import xyz.robinjoon.agentdocs.workspace.application.port.input.UploadRejectedException
import xyz.robinjoon.agentdocs.workspace.domain.asset.Asset
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetContent
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetId
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetMediaType
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetOrigin
import xyz.robinjoon.agentdocs.workspace.domain.asset.InvalidAssetException
import xyz.robinjoon.agentdocs.workspace.domain.document.ChangeSource
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import java.util.UUID

class AssetApiDocumentationTest : RestDocsWebTest() {
    private val assets = mockk<AssetUseCase>()
    private val uploads = mockk<UploadGrantUseCase>()
    private val mockMvc = restDocsMockMvc(AssetController(assets, uploads), WorkspaceExceptionHandler())
    private val uploadContext = WriteContext(agentAccess, ChangeSource.MCP, null, null)
    private val uploadToken = UploadToken.of(connectionId, "secret")
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val assetId = AssetId(UUID.fromString("88888888-8888-4888-8888-888888888888"))
    private val asset =
        Asset.upload(
            assetId,
            spaceId,
            AssetContent.of(AssetMediaType.PNG, png),
            AssetOrigin("flow.png", null, ownerAccess.actor, at),
        )

    @Test
    fun `an upload returns the asset and where its bytes are served`() {
        every { assets.upload(webContext.copy(operationId = "upload-1"), SpaceSlug("agent-docs"), any()) } returns UploadedAsset(asset, "")

        mockMvc
            .perform(
                multipart(
                    "/api/spaces/{slug}/assets?opId=upload-1",
                    "agent-docs",
                ).file(MockMultipartFile("file", "flow.png", "image/png", png)).principal(owner),
            ).andExpect(status().isCreated)
            .andExpect(header().string("Location", "/api/assets/$assetId/content"))
            .andDo(
                documented(
                    "assets-upload",
                    queryParameters(parameterWithName("opId").optional().description("재시도 시 최초 첨부를 반환할 작업 ID")),
                    requestParts(
                        partWithName("file").description("이미지, PDF, UTF-8 HTML·텍스트, 일반 파일. 20MB 이하. SVG만 정화하며 HTML 원문은 불변으로 보존한다"),
                    ),
                    responseHeaders(headerWithName("Location").description("파일 내용 경로")),
                    responseFields(*assetFields()),
                ),
            )
    }

    @Test
    fun `HTML source is returned as JSON and direct downloads remain sandboxed`() {
        val bytes = "<html><script>document.body.textContent = '시안'</script></html>".toByteArray()
        val html =
            Asset.upload(
                assetId,
                spaceId,
                AssetContent.of(AssetMediaType.HTML, bytes),
                AssetOrigin("screen.html", null, ownerAccess.actor, at),
            )
        every { assets.content(ownerAccess, assetId) } returns AssetFile(html, bytes)

        mockMvc
            .perform(get("/api/assets/{id}/source", assetId.value).principal(owner))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.source").value(bytes.toString(Charsets.UTF_8)))
            .andDo(
                documented(
                    "assets-source",
                    responseFields(
                        fieldWithPath("assetId").description("HTML 원본 첨부 ID"),
                        fieldWithPath("source").description("불변 UTF-8 HTML 원문. sandbox=allow-scripts 프레임에서만 실행한다"),
                    ),
                ),
            )
        mockMvc
            .perform(get("/api/assets/{id}/content", assetId.value).principal(owner))
            .andExpect(status().isOk)
            .andExpect(header().string("Content-Disposition", "attachment"))
            .andExpect(
                header().string(
                    "Content-Security-Policy",
                    "sandbox; default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:",
                ),
            ).andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(content().bytes(bytes))
    }

    @Test
    fun `an image address is downloaded and keeps its source`() {
        val imported =
            Asset.upload(
                assetId,
                spaceId,
                AssetContent.of(AssetMediaType.PNG, png),
                AssetOrigin("flow.png", "https://example.com/flow.png", ownerAccess.actor, at),
            )
        val context = webContext.copy(operationId = "import-1")
        val image = DownloadedImage(imported.content, imported.origin)
        every { assets.replayedImport(context, SpaceSlug("agent-docs")) } returns null
        every { assets.download(context, "https://example.com/flow.png") } returns image
        every { assets.keepImport(context, SpaceSlug("agent-docs"), image, "") } returns UploadedAsset(imported, "")

        mockMvc
            .perform(
                post("/api/spaces/{slug}/assets/import", "agent-docs")
                    .principal(owner)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"url":"https://example.com/flow.png","opId":"import-1"}"""),
            ).andExpect(status().isCreated)
            .andDo(
                documented(
                    "assets-import",
                    requestFields(
                        fieldWithPath("url").description("공개 http(s) 이미지 주소. 홈랩 내부 주소는 받지 않는다"),
                        fieldWithPath("opId").optional().description("같은 URL을 다시 가져오지 않고 최초 첨부를 반환할 작업 ID"),
                    ),
                    responseFields(*assetFields()),
                ),
            )
    }

    @Test
    fun `content is served immutable with a sandbox policy`() {
        every { assets.content(ownerAccess, assetId) } returns AssetFile(asset, png)

        mockMvc
            .perform(get("/api/assets/{id}/content", assetId.value).principal(owner))
            .andExpect(status().isOk)
            .andExpect(content().bytes(png))
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andDo(
                documented(
                    "assets-content",
                    responseHeaders(
                        headerWithName("Content-Type").description("파일 종류"),
                        headerWithName("Content-Security-Policy").description(
                            "sandbox. SVG나 잘못 표시된 파일의 스크립트가 실행되지 않고, 외부를 불러오지 않으며 data: 이미지·폰트만 쓴다",
                        ),
                        headerWithName("Cache-Control").description("파일은 바뀌지 않으므로 1년 동안 캐시한다"),
                        headerWithName("X-Content-Type-Options").description("nosniff"),
                    ),
                ),
            )
    }

    @Test
    fun `a file that is not a supported image is refused`() {
        every { assets.upload(webContext, SpaceSlug("agent-docs"), any()) } throws
            InvalidAssetException("only PNG, JPEG, GIF, WebP, and SVG images can be uploaded")

        mockMvc
            .perform(
                multipart(
                    "/api/spaces/{slug}/assets",
                    "agent-docs",
                ).file(MockMultipartFile("file", "notes.pdf", "application/pdf", "%PDF".toByteArray())).principal(owner),
            ).andExpect(status().isBadRequest)
            .andDo(documented("assets-invalid", responseFields(*workspaceProblemFields())))
    }

    @Test
    fun `a file sent with an upload token answers with the markdown to put in a document`() {
        every { uploads.upload(uploadContext, "secret", any()) } returns UploadedAsset(asset, "흐름 [초안]")

        mockMvc
            .perform(
                multipart("/api/uploads")
                    .file(MockMultipartFile("file", "flow.png", "image/png", png))
                    .header("Authorization", "Bearer $uploadToken")
                    .principal(agent),
            ).andExpect(status().isCreated)
            .andExpect(header().string("Location", "/api/assets/$assetId/content"))
            .andExpect(jsonPath("$.assetId").value(assetId.value.toString()))
            .andExpect(jsonPath("$.markdown").value("![흐름 [초안\\]](asset:$assetId)"))
            .andDo(
                documented(
                    "uploads-token",
                    requestHeaders(
                        headerWithName("Authorization").description("docs_upload가 돌려준 명령의 Bearer adt_u_ 토큰. 파일 하나를 10분 안에 올리는 데만 쓴다"),
                    ),
                    requestParts(partWithName("file").description("올릴 파일. 형식과 크기 제한은 첨부 업로드와 같다")),
                    responseHeaders(headerWithName("Location").description("파일 내용 경로")),
                    responseFields(
                        fieldWithPath("assetId").description("첨부 ID"),
                        fieldWithPath("mediaType").description("파일 종류"),
                        fieldWithPath("markdown").description("문서에 넣을 이미지 마크다운. docs_upload에 준 대체 텍스트가 들어 있다"),
                    ),
                ),
            )
    }

    @Test
    fun `a spent upload token is refused with how to get a new one`() {
        every { uploads.upload(uploadContext, "secret", any()) } throws UploadRejectedException()

        mockMvc
            .perform(
                multipart("/api/uploads")
                    .file(MockMultipartFile("file", "flow.png", "image/png", png))
                    .header("Authorization", "Bearer $uploadToken")
                    .principal(agent),
            ).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("upload_rejected"))
            .andDo(documented("uploads-rejected", responseFields(*workspaceProblemFields())))
    }

    private fun assetFields(): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath("id").description("첨부 ID. 이미지 블록과 ![alt](asset:ID)가 이 ID를 쓴다"),
            fieldWithPath("mediaType").description("파일 종류"),
            fieldWithPath("size").description("바이트 수"),
            fieldWithPath("fileName").description("원래 파일 이름"),
            fieldWithPath("sourceUrl").type(JsonFieldType.STRING).optional().description("주소로 가져왔을 때 원래 주소"),
            fieldWithPath("contentUrl").description("내용 경로"),
        )
}
