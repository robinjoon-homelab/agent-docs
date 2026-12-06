package xyz.robinjoon.agentdocs.workspace.domain.template

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.document.Block
import xyz.robinjoon.agentdocs.workspace.domain.document.BlockId
import xyz.robinjoon.agentdocs.workspace.domain.document.FlowSettings
import xyz.robinjoon.agentdocs.workspace.domain.document.InlineText
import xyz.robinjoon.agentdocs.workspace.domain.document.InvalidDocumentException
import xyz.robinjoon.agentdocs.workspace.domain.document.Paragraph
import xyz.robinjoon.agentdocs.workspace.domain.document.TableBlock
import xyz.robinjoon.agentdocs.workspace.domain.document.markdown.MarkdownReader
import java.util.UUID

class DocumentTemplateTest {
    private val space = SpaceId(UUID.randomUUID())

    @Test
    fun `instances keep native values and give blocks table rows and columns fresh ids`() {
        val blocks =
            MarkdownReader
                .readBlocks(
                    """
                    | 이름 | 설명 | 담당자 |
                    | :--- | ---: | :---: |
                    | | **형식** | |

                    ## 상세

                    - 할 일
                    """.trimIndent(),
                ).map { it.block }
        val original = DocumentTemplate.create(space, "양식", blocks)
        val first = original.instantiate()
        val second = original.instantiate()
        val table = first.first() as TableBlock
        val sourceTable = blocks.first() as TableBlock

        assertThat(table.rows.map { it.cells }).isEqualTo(sourceTable.rows.map { it.cells })
        assertThat(table.rows.last().cells).containsExactly(InlineText.empty, InlineText("**형식**"), InlineText.empty)
        assertThat(table.columns.map { it.alignment }).isEqualTo(sourceTable.columns.map { it.alignment })
        assertThat(first.drop(1).mapIndexed { index, block -> block.withId(blocks[index + 1].id) }).isEqualTo(blocks.drop(1))
        assertThat(blockIds(first)).doesNotContainAnyElementsOf(blockIds(blocks) + blockIds(second))
        assertThat(original.blocks).isEqualTo(blocks)
    }

    @Test
    fun `new templates keep empty bodies but reject duplicate identities and flow blocks`() {
        val paragraph = Paragraph(BlockId("sameblock"), InlineText("내용"))

        assertThat(DocumentTemplate.create(space, "  초안  ", emptyList()).name).isEqualTo("초안")
        assertThatThrownBy { DocumentTemplate.create(space, "  ", emptyList()) }.isInstanceOf(InvalidTemplateException::class.java)
        assertThatThrownBy { DocumentTemplate.create(space, "초안", listOf(paragraph, paragraph)) }
            .isInstanceOf(InvalidTemplateException::class.java)
        assertThatThrownBy { DocumentTemplate.create(space, "초안", listOf(FlowSettings(BlockId("settings"), "1440", "S"))) }
            .isInstanceOf(InvalidDocumentException::class.java)
    }

    @Test
    fun `custom edits advance the version and reject stale input`() {
        val original = DocumentTemplate.create(space, "초안", emptyList())
        val revised = original.revise(1, "사용할 양식", emptyList())

        assertThat(revised.id).isEqualTo(original.id)
        assertThat(revised.version).isEqualTo(2)
        assertThat(revised.name).isEqualTo("사용할 양식")
        assertThat(original.version).isEqualTo(1)
        assertThatThrownBy { revised.revise(1, "예전 입력", emptyList()) }.isInstanceOf(StaleTemplateVersionException::class.java)
    }

    @Test
    fun `identical normalized name and blocks keep the existing template and version`() {
        val paragraph = Paragraph(BlockId("sameblock"), InlineText("내용"))
        val original = DocumentTemplate.create(space, "초안", listOf(paragraph))

        assertThat(original.revise(original.version, "  초안  ", listOf(paragraph.copy()))).isSameAs(original)
    }

    private fun blockIds(blocks: List<Block>): List<BlockId> =
        blocks.flatMap {
            if (it is TableBlock) listOf(it.id) + it.columns.map { column -> column.id } + it.rows.map { row -> row.id } else listOf(it.id)
        }
}
