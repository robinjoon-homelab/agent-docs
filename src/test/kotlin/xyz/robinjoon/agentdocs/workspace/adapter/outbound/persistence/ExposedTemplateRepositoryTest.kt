package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import xyz.robinjoon.agentdocs.config.TemplateConfig
import xyz.robinjoon.agentdocs.support.persistence.MigratedH2Database
import xyz.robinjoon.agentdocs.workspace.application.model.VersionedTemplate
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.asset.AssetId
import xyz.robinjoon.agentdocs.workspace.domain.document.BlockId
import xyz.robinjoon.agentdocs.workspace.domain.document.ImageBlock
import xyz.robinjoon.agentdocs.workspace.domain.document.InlineText
import xyz.robinjoon.agentdocs.workspace.domain.document.Paragraph
import xyz.robinjoon.agentdocs.workspace.domain.document.markdown.MarkdownReader
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate

class ExposedTemplateRepositoryTest {
    private val database = MigratedH2Database(postgresqlMode = false)
    private val repository = TemplateConfig().templateRepository(JsonMapper.builder().build())
    private val space = addSpace("template-space")
    private val otherSpace = addSpace("other-space")

    @AfterEach
    fun closeDatabase() = database.close()

    @Test
    fun `stores native block order ids blank table cells and formatting in one space`() {
        val blocks =
            MarkdownReader
                .readBlocks(
                    """
                    ## **정리**

                    | 첫째 | 둘째 | 셋째 |
                    | --- | ---: | :---: |
                    | | | |

                    - [x] 완료
                    """.trimIndent(),
                ).map { it.block }
        val template = DocumentTemplate.create(space, "기록", blocks)
        database.inTransaction { repository.add(template) }

        assertThat(database.inTransaction { repository.find(space, template.id) }).isEqualTo(template)
        assertThat(database.inTransaction { repository.list(space) }).containsExactly(template)
        assertThat(database.inTransaction { repository.find(otherSpace, template.id) }).isNull()
        assertThat(database.inTransaction { repository.list(otherSpace) }).isEmpty()
    }

    @Test
    fun `a prior save result survives the next version without crossing the space boundary`() {
        val original = DocumentTemplate.create(space, "처음 저장한 이름", emptyList())
        val selection = VersionedTemplate(original.id, original.version)
        database.inTransaction {
            repository.add(original)
            repository.remember(original)
        }
        val latest =
            database.inTransaction {
                val locked = requireNotNull(repository.findForWrite(space, original.id))
                locked.revise(1, "최신 이름", emptyList()).also(repository::update)
            }

        assertThat(database.inTransaction { repository.find(space, original.id) }).isEqualTo(latest)
        assertThat(database.inTransaction { repository.findSaved(space, selection) }).isEqualTo(original)
        assertThat(database.inTransaction { repository.findSaved(otherSpace, selection) }).isNull()
    }

    @Test
    fun `current references follow edits while once saved references survive repeated saves`() {
        val fixture = TransferPersistenceFixtures(database)
        val previous = fixture.asset(fixture.source)
        val next = fixture.asset(fixture.source)
        val image = ImageBlock(BlockId("photo"), previous.id, "사진", "")
        val original = DocumentTemplate.create(fixture.source.id, "원본", listOf(image))
        val selection = VersionedTemplate(original.id, 1)
        database.inTransaction {
            repository.add(original)
            repository.remember(original)
        }
        database.inTransaction {
            val locked = requireNotNull(repository.findForWrite(fixture.source.id, original.id))
            repository.remember(locked)
        }
        val inline = Paragraph(BlockId("attached"), InlineText("[자료](asset:${next.id})"))
        val revised = original.revise(1, "개정", listOf(inline))
        database.inTransaction { repository.update(revised) }

        assertThat(database.inTransaction { repository.find(fixture.source.id, original.id) }).isEqualTo(revised)
        assertThat(database.inTransaction { repository.findSaved(fixture.source.id, selection) }).isEqualTo(original)
        val active =
            database.inTransaction {
                TemplateAssetReferencesTable.selectAll().map {
                    AssetId(
                        it[TemplateAssetReferencesTable.assetId],
                    )
                }
            }
        val retained =
            database.inTransaction {
                TemplateSavedAssetReferencesTable.selectAll().map { AssetId(it[TemplateSavedAssetReferencesTable.assetId]) }
            }
        val snapshots = database.inTransaction { TemplateSaveResultsTable.selectAll().count() }
        assertThat(active).containsExactly(next.id)
        assertThat(retained).containsExactly(previous.id)
        assertThat(snapshots).isEqualTo(1L)
    }

    @Test
    fun `global original and snapshots are visible through both spaces with a separate same named local original`() {
        val global = DocumentTemplate.create(null, "같은 이름", emptyList())
        val local = DocumentTemplate.create(space, global.name, emptyList())
        val selection = VersionedTemplate(global.id, global.version)

        database.inTransaction {
            repository.add(global)
            repository.add(local)
            repository.remember(global)
            val locked = requireNotNull(repository.findForWrite(otherSpace, global.id))
            repository.update(locked.revise(1, "새 이름", emptyList()))
        }

        assertThat(database.inTransaction { repository.list(space).map { it.id } }).containsExactlyInAnyOrder(local.id, global.id)
        assertThat(database.inTransaction { repository.list(otherSpace).map { it.id } }).containsExactly(global.id)
        assertThat(database.inTransaction { repository.findSaved(otherSpace, selection) }).isEqualTo(global)
        assertThat(database.inTransaction { repository.find(otherSpace, local.id) }).isNull()
    }

    private fun addSpace(slug: String): SpaceId =
        database.inTransaction { ExposedSpaceRepository().add(PersistenceFixtures.space(slug)).id }
}
