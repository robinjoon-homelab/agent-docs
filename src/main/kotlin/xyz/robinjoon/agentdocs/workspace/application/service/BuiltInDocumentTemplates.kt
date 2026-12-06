package xyz.robinjoon.agentdocs.workspace.application.service

import xyz.robinjoon.agentdocs.workspace.domain.document.markdown.MarkdownReader
import xyz.robinjoon.agentdocs.workspace.domain.template.DocumentTemplate
import java.util.UUID

internal object BuiltInDocumentTemplates {
    val originals =
        listOf(
            original(
                "6f6307a8-2ba2-4b45-a483-24dcfc73e300",
                "관찰 기록",
                """
                <!-- b:obsquestion -->
                ## 관찰 질문

                <!-- b:obsquestiontext -->
                무엇의 변화를 살펴볼까요?

                <!-- b:obsnotes -->
                ## 관찰 메모

                <!-- b:obsnotestext -->
                눈으로 확인한 사실을 적으세요.

                <!-- b:obstable cols:obscoltime,obscolchange,obscolmemo -->
                | <!--r:obsheader--> 시각 | 관찰한 변화 | 메모 |
                | --- | --- | --- |
                | <!--r:obsempty--> | | |

                <!-- b:obsnext -->
                ## 다음 관찰

                <!-- b:obsnexttext -->
                다음에 확인할 조건을 남기세요.
                """.trimIndent(),
            ),
            original(
                "a2ce5ffb-4c49-4c39-8108-211417b4521b",
                "회의록",
                """
                <!-- b:mtagenda -->
                ## 안건

                <!-- b:mtdecisions -->
                ## 결정 사항

                <!-- b:mtactions -->
                ## 후속 작업

                <!-- b:mttable cols:mtcoltask,mtcolowner,mtcoldate -->
                | <!--r:mtheader--> 할 일 | 담당자 | 기한 |
                | --- | --- | --- |
                | <!--r:mtempty--> | | |
                """.trimIndent(),
            ),
            original(
                "7812ad83-0f02-4aed-9869-e84c3950ed19",
                "프로젝트 계획",
                """
                <!-- b:plgoal -->
                ## 목표

                <!-- b:plscope -->
                ## 범위

                <!-- b:plmilestones -->
                ## 주요 일정

                <!-- b:plrisks -->
                ## 위험과 대응
                """.trimIndent(),
            ),
        )

    // Keep the source version and annotated IDs stable when the process restarts.
    private fun original(
        id: String,
        name: String,
        markdown: String,
    ): DocumentTemplate = DocumentTemplate.builtIn(UUID.fromString(id), 1, name, MarkdownReader.readBlocks(markdown).map { it.block })
}
