package xyz.robinjoon.agentdocs.workspace.adapter.inbound.scheduling

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import xyz.robinjoon.agentdocs.workspace.application.port.input.DocumentUseCase
import xyz.robinjoon.agentdocs.workspace.domain.document.DocumentId

// 만료된 확정 전 편집을 문서마다 따로 확정한다. 확정마다 트랜잭션이 하나씩 열리고 닫히며, 트랜잭션은 서비스가 맡는다.
// 이 스케줄러는 후보를 묻고 문서별 실패를 기록할 뿐이다.
class PendingEditScheduler(
    private val documents: DocumentUseCase,
) {
    // 다음 후보를 찾기 시작할 문서 ID다. 계속 실패하는 문서가 한 묶음을 다 채워도 뒤 문서까지 차례가 오도록 문서 ID
    // 순서로 묶음을 넘기고, 끝에 닿으면 처음부터 다시 본다. fixedDelay라 한 번에 한 실행만 이 값을 바꾼다.
    private var after: DocumentId? = null

    @Scheduled(fixedDelay = 1_000)
    fun finalizeExpired() {
        val candidates = documents.expiredEdits(after)
        for (id in candidates) {
            // 중단돼 다 돌지 못했으면 커서를 그대로 두어 같은 자리에서 다시 시작한다.
            if (Thread.currentThread().isInterrupted) return
            finalize(id)
        }
        after = candidates.lastOrNull()
    }

    // 한 문서의 실패가 뒤 문서를 막지 않도록 문서 ID와 함께 기록하고 넘어간다. 확정은 문서마다 따로 트랜잭션이라 실패한
    // 문서만 되돌아가고, 다음 순회에서 다시 시도한다. JVM 오류는 그대로 던지고, 인터럽트는 중단 상태를 되살린 뒤 던진다.
    private fun finalize(id: DocumentId) {
        runCatching { documents.finalizeExpiredEdit(id) }
            .onFailure { failure ->
                when (failure) {
                    is InterruptedException -> {
                        Thread.currentThread().interrupt()
                        throw failure
                    }

                    is Error -> {
                        throw failure
                    }

                    else -> {
                        log.warn("could not confirm the expired pending edit of document {}", id.value, failure)
                    }
                }
            }
    }

    private companion object {
        val log = LoggerFactory.getLogger(PendingEditScheduler::class.java)
    }
}
