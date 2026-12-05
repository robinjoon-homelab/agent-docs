package xyz.robinjoon.agentdocs.workspace.application.service

import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.ownerAccess
import xyz.robinjoon.agentdocs.workspace.adapter.inbound.web.WebFixtures.space
import xyz.robinjoon.agentdocs.workspace.application.WorkspaceFixtures
import xyz.robinjoon.agentdocs.workspace.application.model.DocumentHead
import xyz.robinjoon.agentdocs.workspace.application.model.NavigationDocument
import xyz.robinjoon.agentdocs.workspace.application.model.NavigationPage
import xyz.robinjoon.agentdocs.workspace.application.model.OperationKey
import xyz.robinjoon.agentdocs.workspace.application.model.OperationRecord
import xyz.robinjoon.agentdocs.workspace.application.model.OperationResultState
import xyz.robinjoon.agentdocs.workspace.application.model.PersonalDocument
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentNotFoundException
import xyz.robinjoon.agentdocs.workspace.application.port.output.DocumentRepository
import xyz.robinjoon.agentdocs.workspace.application.port.output.NavigationCatalog
import xyz.robinjoon.agentdocs.workspace.application.port.output.OperationStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.PersonalDocumentStore
import xyz.robinjoon.agentdocs.workspace.application.port.output.SpaceRepository
import xyz.robinjoon.agentdocs.workspace.domain.Permission
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import xyz.robinjoon.agentdocs.workspace.domain.space.Space
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceProfile
import xyz.robinjoon.agentdocs.workspace.domain.space.SpaceSlug
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class NavigationServiceTest {
    private val personal = mockk<PersonalDocumentStore>()
    private val catalog = mockk<NavigationCatalog>()
    private val documents = mockk<DocumentRepository>()
    private val spaces = mockk<SpaceRepository>()
    private val now = Instant.parse("2026-11-16T00:00:00Z")
    private val operations = mockk<OperationStore>()
    private val service =
        NavigationService(personal, catalog, documents, spaces, WriteJournal(mockk(), operations, Clock.fixed(now, ZoneOffset.UTC)))

    @Test
    fun `recent and favorites page the caller's documents in the spaces it can see with the page size capped`() {
        val other = Space.create(WorkspaceFixtures.otherSpaceId, SpaceSlug("other"), SpaceProfile.of("Other", "", emptyList()), now)
        val access = WorkspaceFixtures.agentAccess(Permission.READ, setOf(space.id))
        val visits = NavigationPage(listOf(entry("visited")), 2)
        val marks = NavigationPage(listOf(entry("marked")), 1)
        every { spaces.findAll() } returns listOf(space, other)
        every { catalog.recent(access.actor.userId, setOf(space.id), 1000) } returns visits
        every { catalog.favorites(access.actor.userId, setOf(space.id), 1) } returns marks

        assertThat(service.recent(access, 5000)).isEqualTo(visits)
        assertThat(service.favorites(access, 0)).isEqualTo(marks)
    }

    @Test
    fun `missing target cannot expose backlink list or count`() {
        val id = DocumentId(UUID.randomUUID())
        every { documents.findHead(id) } returns null
        assertThatThrownBy { service.backlinks(ownerAccess, id, 20) }.isInstanceOf(DocumentNotFoundException::class.java)
    }

    @Test
    fun `a repeated favorite does not undo a later removal and still requires access to the original document`() {
        val document = WorkspaceFixtures.document(emptyList(), 1)
        val context = WorkspaceFixtures.context(ownerAccess, operationId = "mark")
        val key = OperationKey(ownerAccess.actor.userId.toString(), "mark")
        val record = OperationRecord("navigation.favorite", document.id.value, null, state = OperationResultState.COMPLETED)
        every { operations.findForWrite(key) } returns record
        every { documents.findHead(document.id) } returns DocumentHead(document.id, document.header, document.lifecycle)
        every { personal.list(ownerAccess.actor.userId) } returns listOf(PersonalDocument(document.id, now, null))

        service.favorite(context, document.id, true)

        assertThat(service.isFavorite(ownerAccess, document.id)).isFalse()
        every { documents.findHead(document.id) } returns null
        service.favorite(context, document.id, true)
    }

    @Test
    fun `a purged visit is replayable only inside the document's last space`() {
        val id = WorkspaceFixtures.documentId
        val access = WorkspaceFixtures.agentAccess(Permission.READ, setOf(space.id))
        val context = WorkspaceFixtures.context(access, operationId = "visit")
        val key = OperationKey(WorkspaceFixtures.connectionId.toString(), "visit")
        val record = OperationRecord("navigation.view", id.value, null, state = OperationResultState.COMPLETED, purgedFrom = space.id)
        every { operations.findForWrite(key) } returns record
        every { documents.findHead(id) } returns null

        service.recordView(context, id)

        val other = WorkspaceFixtures.agentAccess(Permission.READ, setOf(WorkspaceFixtures.otherSpaceId))
        assertThatThrownBy { service.recordView(context.copy(access = other), id) }.isInstanceOf(DocumentNotFoundException::class.java)
        every { operations.findForWrite(key) } returns record.copy(purgedFrom = null)
        assertThatThrownBy { service.recordView(context, id) }.isInstanceOf(DocumentNotFoundException::class.java)
    }

    private fun entry(title: String) =
        NavigationDocument(
            DocumentId(UUID.randomUUID()),
            space.id,
            space.slug.value,
            space.profile.name,
            title,
            title,
        )
}
