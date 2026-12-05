package xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import xyz.robinjoon.agentdocs.support.persistence.MigratedH2Database
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.PersistenceFixtures.at
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.PersistenceFixtures.document
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.PersistenceFixtures.paragraph
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.PersistenceFixtures.revisionOf
import xyz.robinjoon.agentdocs.workspace.adapter.outbound.persistence.PersistenceFixtures.space
import xyz.robinjoon.agentdocs.workspace.application.model.NavigationDocument
import xyz.robinjoon.agentdocs.workspace.application.model.NavigationPage
import xyz.robinjoon.agentdocs.workspace.domain.document.Document
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import java.util.UUID

class ExposedNavigationCatalogTest {
    private val database = MigratedH2Database()
    private val catalog = ExposedNavigationCatalog("https://docs.example.com")

    @AfterEach
    fun closeDatabase() = database.close()

    @Test
    fun `catalog keeps archived spaces and returns only actual links in visible current documents`() {
        val visible = database.inTransaction { ExposedSpaceRepository().add(space("visible").archive(at)) }
        val hidden = database.inTransaction { ExposedSpaceRepository().add(space("hidden")) }
        val target = document(visible.id, "target", emptyList())
        val source = document(visible.id, "source", listOf(paragraph("source0001", "[target](doc:${target.id})")))
        val canonicalSource =
            document(visible.id, "canonical", listOf(paragraph("canon00001", "[canon](https://docs.example.com/s/visible/d/${target.id})")))
        val foreignSource =
            document(visible.id, "foreign", listOf(paragraph("forgn00001", "[other](https://evil.example/s/visible/d/${target.id})")))
        val secret = document(hidden.id, "secret", listOf(paragraph("secret0001", "[target](https://docs.example.com/d/${target.id})")))
        database.inTransaction {
            val repository = ExposedDocumentRepository()
            listOf(target, source, canonicalSource, foreignSource, secret).forEach { repository.add(it, revisionOf(it)) }
        }
        val found = database.inTransaction { catalog.linkingTo(target.id, setOf(visible.id)) }
        assertThat(found.map { it.id }).containsExactlyInAnyOrder(source.id, canonicalSource.id)
    }

    @Test
    fun `personal pages count live documents of the given spaces and return the latest marked first`() {
        val visible = database.inTransaction { ExposedSpaceRepository().add(space("visible").archive(at)) }
        val hidden = database.inTransaction { ExposedSpaceRepository().add(space("hidden")) }
        val older = document(visible.id, "older", emptyList())
        val newer = document(visible.id, "newer", emptyList())
        val favorite = document(visible.id, "favorite", emptyList())
        val trashed = requireNotNull(document(visible.id, "trashed", emptyList()).trash(at))
        val secret = document(hidden.id, "secret", emptyList())
        val user = UUID.randomUUID()
        database.inTransaction {
            val repository = ExposedDocumentRepository()
            listOf(older, newer, favorite, trashed, secret).forEach { repository.add(it, revisionOf(it)) }
            val personal = ExposedPersonalDocumentStore()
            personal.recordView(user, older.id, at)
            personal.recordView(user, newer.id, at.plusSeconds(1))
            personal.recordView(user, trashed.id, at.plusSeconds(2))
            personal.recordView(user, secret.id, at.plusSeconds(3))
            personal.recordView(UUID.randomUUID(), favorite.id, at.plusSeconds(4))
            personal.favorite(user, favorite.id, at)
            personal.favorite(user, older.id, at.plusSeconds(1))
        }

        val recent = database.inTransaction { catalog.recent(user, setOf(visible.id), 1) }
        val favorites = database.inTransaction { catalog.favorites(user, setOf(visible.id, hidden.id), 10) }

        assertThat(recent).isEqualTo(
            NavigationPage(listOf(NavigationDocument(newer.id, visible.id, "visible", "visible", "newer", "Title of newer")), 2),
        )
        assertThat(favorites.documents.map { it.id }).containsExactly(older.id, favorite.id)
        assertThat(favorites.total).isEqualTo(2)
        assertThat(database.inTransaction { catalog.recent(user, emptySet(), 10) }).isEqualTo(NavigationPage(emptyList(), 0))
    }

    @Test
    fun `documents marked at the same time come in document id order across the page limit`() {
        val space = database.inTransaction { ExposedSpaceRepository().add(space("visible")) }

        fun withId(
            id: String,
            path: String,
        ) = Document.create(DocumentId(UUID.fromString(id)), document(space.id, path, emptyList()).header, emptyList(), at)
        val later = withId("00000000-0000-4000-8000-000000000002", "later")
        val earlier = withId("00000000-0000-4000-8000-000000000001", "earlier")
        val user = UUID.randomUUID()
        database.inTransaction {
            listOf(later, earlier).forEach { ExposedDocumentRepository().add(it, revisionOf(it)) }
            val personal = ExposedPersonalDocumentStore()
            listOf(later, earlier).forEach {
                personal.recordView(user, it.id, at)
                personal.favorite(user, it.id, at)
            }
        }

        val pages = database.inTransaction { listOf(catalog.recent(user, setOf(space.id), 1), catalog.favorites(user, setOf(space.id), 1)) }

        pages.forEach { page ->
            assertThat(page.documents.map { it.id }).containsExactly(earlier.id)
            assertThat(page.total).isEqualTo(2)
        }
    }
}
