package xyz.robinjoon.agentdocs.workspace.application

import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import xyz.robinjoon.agentdocs.workspace.application.model.OperationRecord
import xyz.robinjoon.agentdocs.workspace.application.model.OperationResultState
import xyz.robinjoon.agentdocs.workspace.application.model.TemplateDraft
import xyz.robinjoon.agentdocs.workspace.application.model.VersionedTemplate
import xyz.robinjoon.agentdocs.workspace.application.model.WriteContext
import xyz.robinjoon.agentdocs.workspace.application.port.input.PermissionDeniedException
import xyz.robinjoon.agentdocs.workspace.application.port.input.SpaceNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.input.TemplateNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.output.AssetRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.TemplateRepository
import xyz.robinjoon.agentdocs.workspace.application.service.BuiltInDocumentTemplates
import xyz.robinjoon.agentdocs.workspace.application.service.TemplateService
import xyz.robinjoon.agentdocs.workspace.application.service.WriteJournal
import xyz.robinjoon.agentdocs.workspace.domain.Access
import xyz.robinjoon.agentdocs.workspace.domain.Actor
import xyz.robinjoon.agentdocs.workspace.domain.LibraryScope
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.SpaceScope
import xyz.robinjoon.agentdocs.workspace.domain.asset.Asset
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetContent
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetId
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetMediaType
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetOrigin
import xyz.robinjoon.agentdocs.workspace.domain.document.BlockId
import xyz.robinjoon.agentdocs.workspace.domain.document.ChangeSource
import xyz.robinjoon.agentdocs.workspace.domain.document.DrawingBlock
import xyz.robinjoon.agentdocs.workspace.domain.document.ImageBlock
import xyz.robinjoon.agentdocs.workspace.domain.document.InlineText
import xyz.robinjoon.agentdocs.workspace.domain.document.Paragraph
import xyz.robinjoon.agentdocs.workspace.domain.document.TableBlock
import xyz.robinjoon.agentdocs.workspace.domain.document.markdown.BlockMarkdown
import xyz.robinjoon.agentdocs.workspace.domain.space.Space
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceProfile
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate
import xyz.robinjoon.agentdocs.workspace.domain.template.InvalidTemplateException
import xyz.robinjoon.agentdocs.workspace.domain.template.StaleTemplateVersionException
import java.time.Instant
import java.util.UUID

class TemplateServiceTest {
    private val space =
        Space.create(
            SpaceId(UUID.randomUUID()),
            SpaceSlug("workspace"),
            SpaceProfile.of("작업실", "", emptyList()),
            Instant.EPOCH,
        )
    private val templates = mockk<TemplateRepository>(relaxUnitFun = true)
    private val spaces = mockk<SpaceRepository> { every { findBySlug(space.slug) } returns space }
    private val journal = mockk<WriteJournal>(relaxUnitFun = true) { every { replayed(any(), any()) } returns null }
    private val assets = mockk<AssetRepository>()
    private val service =
        TemplateService(templates, spaces, journal, assets, BuiltInDocumentTemplates.originals, "https://docs.example.org")
    private val actor = Actor.human(UUID.randomUUID(), "editor")
    private val editor = access(Permission.EDIT)

    @Test
    fun `observation is the first original and its exact native blocks are replicated independently`() {
        every { templates.list(space.id) } returns emptyList()
        val original = service.list(editor, space.slug).first()
        val preview = service.read(editor, space.slug, original.id)
        val copy = service.instantiate(editor, space.slug, VersionedTemplate(original.id, original.version))
        val table = preview.blocks[4] as TableBlock
        val copiedTable = copy[4] as TableBlock

        assertThat(original.name).isEqualTo("관찰 기록")
        assertThat(preview.blocks.map(BlockMarkdown::of)).containsExactly(
            "## 관찰 질문",
            "무엇의 변화를 살펴볼까요?",
            "## 관찰 메모",
            "눈으로 확인한 사실을 적으세요.",
            BlockMarkdown.of(table),
            "## 다음 관찰",
            "다음에 확인할 조건을 남기세요.",
        )
        assertThat(table.rows.first().cells).containsExactly(InlineText("시각"), InlineText("관찰한 변화"), InlineText("메모"))
        assertThat(table.rows.last().cells).containsExactly(InlineText.empty, InlineText.empty, InlineText.empty)
        assertThat(copy.filterNot { it is TableBlock }.map(BlockMarkdown::of))
            .isEqualTo(preview.blocks.filterNot { it is TableBlock }.map(BlockMarkdown::of))
        assertThat(copiedTable.rows.map { it.cells }).isEqualTo(table.rows.map { it.cells })
        assertThat(copy.map { it.id }).doesNotContainAnyElementsOf(preview.blocks.map { it.id })
        assertThat(copiedTable.rows.map { it.id }).doesNotContainAnyElementsOf(table.rows.map { it.id })
        assertThat(copiedTable.columns.map { it.id }).doesNotContainAnyElementsOf(table.columns.map { it.id })
    }

    @Test
    fun `read only access can inspect originals but cannot save or preview a foreign space`() {
        val reader = access(Permission.READ)
        every { templates.list(space.id) } returns emptyList()
        val original = service.list(reader, space.slug).first { it.blocks.any { block -> block is TableBlock } }

        assertThat(service.read(reader, space.slug, original.id)).isEqualTo(original)
        assertThat(original.builtIn).isTrue()
        assertThatThrownBy { service.save(write(reader), space.slug, TemplateDraft(null, null, "사본", original.blocks)) }
            .isInstanceOf(PermissionDeniedException::class.java)
        val outsider = Access(actor, SpaceScope.Listed(emptyMap()), Permission.EDIT)
        assertThatThrownBy { service.read(outsider, space.slug, original.id) }.isInstanceOf(SpaceNotFoundException::class.java)
        every { templates.find(space.id, UUID(0, 1)) } returns null
        assertThatThrownBy { service.read(reader, space.slug, UUID(0, 1)) }.isInstanceOf(TemplateNotFoundException::class.java)
    }

    @Test
    fun `saving as new makes a user copy and does not edit a built in original`() {
        val source = BuiltInDocumentTemplates.originals.first()
        val original = service.read(editor, space.slug, source.id)
        val copy = service.save(write(editor), space.slug, TemplateDraft(null, null, "우리 양식", original.blocks))

        assertThat(copy.id).isNotEqualTo(original.id)
        assertThat(copy.builtIn).isFalse()
        assertThat(copy.version).isEqualTo(1)
        assertThat(copy.blocks).isEqualTo(original.blocks)
        assertThatThrownBy { service.save(write(editor), space.slug, TemplateDraft(original.id, original.version, copy.name, copy.blocks)) }
            .isInstanceOf(InvalidTemplateException::class.java)
        assertThat(service.read(editor, space.slug, original.id)).isEqualTo(source)
    }

    @Test
    fun `changed originals cannot be used with a stale selection`() {
        val source = DocumentTemplate.create(space.id, "최신 원본", emptyList()).revise(1, "새 이름", emptyList())
        every { templates.findForWrite(space.id, source.id) } returns source

        assertThatThrownBy { service.instantiate(editor, space.slug, VersionedTemplate(source.id, 1)) }
            .isInstanceOf(StaleTemplateVersionException::class.java)
        assertThat(service.instantiate(editor, space.slug, VersionedTemplate(source.id, 2))).isEmpty()
    }

    @Test
    fun `repeated saves return the first recorded version in the requested space`() {
        val first = DocumentTemplate.create(space.id, "첫 결과", emptyList())
        val selection = VersionedTemplate(first.id, first.version)
        val context = write(editor, "save-template")
        every { journal.replayed(context, "template.save") } returns
            OperationRecord("template.save", first.id, first.version, state = OperationResultState.COMPLETED)
        every { templates.findSaved(space.id, selection) } returns first

        assertThat(service.save(context, space.slug, TemplateDraft(null, null, "바뀐 요청", emptyList()))).isEqualTo(first)
    }

    @Test
    fun `same space images inline attachments and drawing pairs retain all references`() {
        val image = uploaded(AssetMediaType.PNG)
        val file = uploaded(AssetMediaType.PDF)
        val svg = uploaded(AssetMediaType.SVG)
        val scene = uploaded(AssetMediaType.EXCALIDRAW)
        val blocks =
            listOf(
                ImageBlock(BlockId("image"), image.id, "사진", "설명"),
                Paragraph(BlockId("attachment"), InlineText("[자료](asset:${file.id})")),
                DrawingBlock(BlockId("drawing"), svg.id, scene.id, "흐름"),
            )

        val saved = service.save(write(editor), space.slug, TemplateDraft(null, null, "양식", blocks))
        every { templates.findForWrite(space.id, saved.id) } returns saved
        val instance = service.instantiate(editor, space.slug, VersionedTemplate(saved.id, saved.version))

        assertThat(saved.blocks).isEqualTo(blocks)
        assertThat(instance.mapIndexed { index, block -> block.withId(blocks[index].id) }).isEqualTo(blocks)
    }

    @Test
    fun `missing and foreign attachments return the same error and a drawing scene must have the scene type`() {
        val svg = uploaded(AssetMediaType.SVG)
        val foreign = uploaded(AssetMediaType.EXCALIDRAW, SpaceId(UUID.randomUUID()))
        val missing = AssetId(UUID.randomUUID())
        val wrongType = uploaded(AssetMediaType.PNG)
        every { assets.findByIdForUpdate(missing) } returns null

        listOf(foreign.id, missing).forEach { id ->
            val draft = TemplateDraft(null, null, "양식", listOf(DrawingBlock(BlockId("drawing"), svg.id, id, "")))
            assertThatThrownBy { service.save(write(editor), space.slug, draft) }
                .isInstanceOf(InvalidTemplateException::class.java)
                .hasMessage("template attachments must be uploaded in this space")
        }
        val draft = TemplateDraft(null, null, "양식", listOf(DrawingBlock(BlockId("drawing"), svg.id, wrongType.id, "")))
        assertThatThrownBy { service.save(write(editor), space.slug, draft) }
            .isInstanceOf(InvalidTemplateException::class.java)
            .hasMessage("template drawing attachments must match their SVG and scene types")
    }

    @Test
    fun `an unchanged save with a new opId returns the same saved version`() {
        val original = DocumentTemplate.create(space.id, "양식", emptyList())
        every { templates.findForWrite(space.id, original.id) } returns original
        val draft = TemplateDraft(original.id, original.version, "양식", emptyList())

        assertThat(service.save(write(editor, "no-change"), space.slug, draft)).isSameAs(original)
    }

    @Test
    fun `global templates require management while reading and copying use space permission`() {
        val draft = TemplateDraft(null, null, "공유 기록", emptyList(), LibraryScope.GLOBAL)
        val reader = WorkspaceFixtures.agentAccess(Permission.READ, setOf(space.id))
        val delegated = reader.copy(globalLibraryDelegated = true)

        assertThatThrownBy { service.save(write(editor), space.slug, draft) }.isInstanceOf(PermissionDeniedException::class.java)
        val global = service.save(write(delegated), space.slug, draft)
        every { templates.find(space.id, global.id) } returns global
        every { templates.findForWrite(space.id, global.id) } returns global
        assertThat(global.scope).isEqualTo(LibraryScope.GLOBAL)
        assertThat(global.builtIn).isFalse()
        assertThat(service.read(reader, space.slug, global.id)).isEqualTo(global)
        assertThat(service.instantiate(editor, space.slug, VersionedTemplate(global.id, 1))).isEmpty()
        assertThatThrownBy {
            service.save(write(editor), space.slug, draft.copy(id = global.id, baseVersion = 1, scope = null))
        }.isInstanceOf(PermissionDeniedException::class.java)
        assertThatThrownBy {
            service.save(write(delegated), space.slug, draft.copy(id = global.id, baseVersion = 1, scope = LibraryScope.SPACE))
        }.isInstanceOf(InvalidTemplateException::class.java)
        assertThat(service.save(write(editor), space.slug, draft.copy(scope = null)).spaceId).isEqualTo(space.id)
    }

    @Test
    fun `global publication rejects the whole drawing and restricted links without naming their targets`() {
        val owner = WorkspaceFixtures.ownerAccess
        val drawing = DrawingBlock(BlockId("drawing"), AssetId(UUID.randomUUID()), AssetId(UUID.randomUUID()), "")
        val draft = TemplateDraft(null, null, "공유 기록", emptyList(), LibraryScope.GLOBAL)
        val restricted =
            listOf(
                "doc:private",
                "/d/private",
                "https://docs.example.org/d/private",
                "https://docs.example.org/api/assets/private/content",
                "http://docs.example.org:80/api/documents/private",
                "https://docs.example.org./s/private/d/document",
                "https://docs.example.org/assets/../d/private",
                "https://docs.example.org/assets/%2e%2e%2fd/private",
            ).map { Paragraph(BlockId("link"), InlineText("[자료]($it)")) }

        (listOf(drawing) + restricted).forEach { block ->
            assertThatThrownBy { service.save(write(owner), space.slug, draft.copy(blocks = listOf(block))) }
                .isInstanceOf(InvalidTemplateException::class.java)
                .hasMessage("replace space attachments and private links before saving this global template")
        }
    }

    @Test
    fun `global publication accepts external document-like paths and public instance documentation and assets`() {
        val owner = WorkspaceFixtures.ownerAccess
        val references =
            listOf(
                "https://discuss.flarum.org/d/38830/6",
                "https://example.org/api/documents/example",
                "https://docs.example.org/docs/index.html#templates",
                "https://docs.example.org/assets/logo.png",
            ).mapIndexed { index, url -> Paragraph(BlockId("link$index"), InlineText("[자료]($url)")) }
        val draft = TemplateDraft(null, null, "공유 기록", references, LibraryScope.GLOBAL)

        assertThat(service.save(write(owner), space.slug, draft).blocks).containsExactlyElementsOf(references)
    }

    private fun uploaded(
        type: AssetMediaType,
        spaceId: SpaceId = space.id,
    ): Asset {
        val asset =
            Asset.upload(
                AssetId(UUID.randomUUID()),
                spaceId,
                AssetContent.of(type, byteArrayOf(1)),
                AssetOrigin("file.${type.extension}", null, actor, Instant.EPOCH),
            )
        every { assets.findByIdForUpdate(asset.id) } returns asset
        return asset
    }

    private fun access(permission: Permission): Access = Access(actor, SpaceScope.Listed(mapOf(space.id to permission)), permission)

    private fun write(
        access: Access,
        opId: String? = null,
    ): WriteContext = WriteContext(access, ChangeSource.WEB, opId, null)
}
