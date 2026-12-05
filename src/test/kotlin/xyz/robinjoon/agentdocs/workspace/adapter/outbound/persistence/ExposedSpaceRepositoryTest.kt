package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import xyz.robinjoon.agentdocs.support.persistence.MigratedH2Database
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.PersistenceFixtures.at
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.PersistenceFixtures.space
import xyz.robinjoon.agentdocs.workspace.domain.SpaceId
import xyz.robinjoon.agentdocs.workspace.domain.space.ExternalLink
import xyz.robinjoon.agentdocs.workspace.domain.space.ExternalLinkKind
import xyz.robinjoon.agentdocs.workspace.domain.space.SlugTakenException
import xyz.robinjoon.agentdocs.workspace.domain.space.Space
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceGuidance
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceProfile
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import java.util.UUID

class ExposedSpaceRepositoryTest {
    private val database = MigratedH2Database()
    private val repository = ExposedSpaceRepository()

    @AfterEach
    fun closeDatabase() = database.close()

    @Test
    fun `a space round trips with its links in order and its former slugs`() {
        val links =
            listOf(
                ExternalLink.of(ExternalLinkKind.LOCAL_PATH, "/srv/docs"),
                ExternalLink.of(ExternalLinkKind.GITHUB_REPOSITORY, "homelab/agent-docs"),
            )
        val created = Space.create(SpaceId(UUID.randomUUID()), SpaceSlug("agent-docs"), SpaceProfile.of("Agent Docs", "Plans", links), at)
        database.inTransaction { repository.add(created) }

        val moved = database.inTransaction { repository.update(created.moveTo(SpaceSlug("docs")).moveTo(SpaceSlug("adocs"))) }

        assertThat(moved.profile.links).containsExactlyElementsOf(links)
        assertThat(moved.address.formerSlugs).containsExactly(SpaceSlug("agent-docs"), SpaceSlug("docs"))
        assertThat(database.inTransaction { repository.findById(created.id) }).isEqualTo(moved)
    }

    @Test
    fun `the agent guide and the default repository are kept, and dropping the repository link clears the default`() {
        val links =
            listOf(
                ExternalLink.of(ExternalLinkKind.GITHUB_REPOSITORY, "homelab/agent-docs"),
                ExternalLink.of(ExternalLinkKind.GITHUB_REPOSITORY, "homelab/scraping-platform"),
            )
        val created = database.inTransaction { repository.add(space("docs").describe(SpaceProfile.of("Docs", "", links))) }
        val guide = UUID.fromString("77777777-7777-4777-8777-777777777777")

        val guided = database.inTransaction { repository.update(created.guideBy(guide).chooseRepository("homelab/scraping-platform")) }
        val dropped = guided.describe(SpaceProfile.of("Docs", "", links.take(1), guided.guidance))
        val unlinked = database.inTransaction { repository.update(dropped) }

        assertThat(database.inTransaction { repository.findById(created.id) }).isEqualTo(unlinked)
        assertThat(guided.guidance).isEqualTo(SpaceGuidance.of(guide, "homelab/scraping-platform"))
        assertThat(unlinked.guidance).isEqualTo(SpaceGuidance.of(guide, null))
    }

    @Test
    fun `an archived space keeps when it was archived until it is brought back`() {
        val created = database.inTransaction { repository.add(space("agent-docs")) }

        val archived = database.inTransaction { repository.update(created.archive(at.plusSeconds(60))) }
        val restored = database.inTransaction { repository.update(archived.unarchive()) }

        assertThat(archived.lifecycle.archivedAt).isEqualTo(at.plusSeconds(60))
        assertThat(restored.isArchived).isFalse()
    }

    @Test
    fun `a former slug still finds the space`() {
        val created = database.inTransaction { repository.add(space("agent-docs")) }
        database.inTransaction { repository.update(created.moveTo(SpaceSlug("docs"))) }

        assertThat(database.inTransaction { repository.findBySlug(SpaceSlug("agent-docs")) }?.slug).isEqualTo(SpaceSlug("docs"))
        assertThat(database.inTransaction { repository.findBySlugForUpdate(SpaceSlug("docs")) }?.id).isEqualTo(created.id)
        assertThat(database.inTransaction { repository.findBySlug(SpaceSlug("missing")) }).isNull()
    }

    // 데이터베이스는 현재 슬러그끼리, 이전 슬러그끼리 겹치지 않도록 막는다. 새 현재 슬러그가 이전 슬러그와 겹치는지는
    // 유스케이스가 쓰기 전에 따로 확인한다.
    @Test
    fun `a slug is unique among current slugs and among former slugs`() {
        val first = database.inTransaction { repository.add(space("agent-docs")) }
        database.inTransaction { repository.update(first.moveTo(SpaceSlug("docs"))) }
        val second = database.inTransaction { repository.add(space("agent-docs")) }

        assertThatThrownBy { database.inTransaction { repository.add(space("docs")) } }.isInstanceOf(SlugTakenException::class.java)
        assertThatThrownBy {
            database.inTransaction { repository.update(second.moveTo(SpaceSlug("notes"))) }
        }.isInstanceOf(SlugTakenException::class.java)
    }

    @Test
    fun `spaces are found by ids and listed oldest first`() {
        val first = database.inTransaction { repository.add(space("first")) }
        val second = database.inTransaction { repository.add(space("second")) }

        assertThat(database.inTransaction { repository.findByIds(setOf(second.id)) }).containsExactly(second)
        assertThat(database.inTransaction { repository.findAll() }.map { it.id }).containsExactlyInAnyOrder(first.id, second.id)
        assertThat(database.inTransaction { repository.findByIds(emptySet()) }).isEmpty()
    }

    @Test
    fun `spaces read together each keep their own links and former slugs in order`() {
        val links =
            listOf(
                ExternalLink.of(ExternalLinkKind.LOCAL_PATH, "/srv/docs"),
                ExternalLink.of(ExternalLinkKind.GITHUB_REPOSITORY, "homelab/agent-docs"),
            )
        val linked = Space.create(SpaceId(UUID.randomUUID()), SpaceSlug("linked"), SpaceProfile.of("Linked", "", links), at)
        val plain =
            Space.create(
                SpaceId(UUID.randomUUID()),
                SpaceSlug("plain"),
                SpaceProfile.of("Plain", "", emptyList()),
                at.plusSeconds(1),
            )
        database.inTransaction { listOf(linked, plain).forEach(repository::add) }
        val moved = database.inTransaction { repository.update(linked.moveTo(SpaceSlug("linked-two")).moveTo(SpaceSlug("linked-three"))) }
        val renamed = database.inTransaction { repository.update(plain.moveTo(SpaceSlug("plain-two"))) }

        assertThat(database.inTransaction { repository.findAll() }).containsExactly(moved, renamed)
        assertThat(database.inTransaction { repository.findByIds(setOf(plain.id, linked.id)) }).containsExactlyInAnyOrder(moved, renamed)
        assertThat(database.inTransaction { repository.findBySlug(SpaceSlug("linked")) }).isEqualTo(moved)
        assertThat(moved.address.formerSlugs).containsExactly(SpaceSlug("linked"), SpaceSlug("linked-two"))
        assertThat(database.inTransaction { repository.findByIds(emptySet()) }).isEmpty()
    }
}
