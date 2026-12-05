package xyz.robinjoon.agentdocs.workspace.adapter.inbound.scheduling

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentUseCase
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId
import java.util.UUID

// 스케줄러가 실제로 남긴 경고로 실패 격리와 후보 커서의 진행을 본다.
class PendingEditSchedulerTest {
    private val documents = mockk<DocumentUseCase>()
    private val scheduler = PendingEditScheduler(documents)
    private val first = DocumentId(UUID.fromString("00000000-0000-4000-8000-000000000001"))
    private val healthy = DocumentId(UUID.fromString("00000000-0000-4000-8000-000000000002"))
    private val second = DocumentId(UUID.fromString("00000000-0000-4000-8000-000000000003"))
    private val logger = requireNotNull(LoggerFactory.getLogger(PendingEditScheduler::class.java)) as Logger
    private val logged = ListAppender<ILoggingEvent>()

    @BeforeEach
    fun watchWarnings() {
        logged.start()
        logger.addAppender(logged)
    }

    @AfterEach
    fun stopWatching() {
        logger.detachAppender(logged)
    }

    @Test
    fun `a document that fails to confirm is warned about with its ID and the rest of the batch still runs`() {
        every { documents.expiredEdits(null) } returns listOf(first, healthy, second)
        every { documents.finalizeExpiredEdit(first) } throws IllegalStateException("the pending revision is damaged")
        every { documents.finalizeExpiredEdit(healthy) } returns true
        every { documents.finalizeExpiredEdit(second) } throws IllegalStateException("the pending revision is damaged")

        scheduler.finalizeExpired()

        assertThat(warnedAbout()).containsExactly(first, second)
    }

    @Test
    fun `candidates move past a failing batch and start over once they run out`() {
        every { documents.expiredEdits(null) } returns listOf(first)
        every { documents.expiredEdits(first) } returns listOf(second)
        every { documents.expiredEdits(second) } returns emptyList()
        every { documents.finalizeExpiredEdit(any()) } throws IllegalStateException("the pending revision is damaged")

        val rounds =
            (1..4).map {
                logged.list.clear()
                scheduler.finalizeExpired()
                warnedAbout()
            }

        assertThat(rounds).containsExactly(listOf(first), listOf(second), emptyList(), listOf(first))
    }

    private fun warnedAbout(): List<DocumentId> =
        logged.list
            .filter { it.level == Level.WARN }
            .flatMap { it.argumentArray.filterIsInstance<UUID>() }
            .map(::DocumentId)
}
