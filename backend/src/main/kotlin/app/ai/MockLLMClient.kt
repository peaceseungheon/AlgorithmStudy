package app.ai

import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

/**
 * Test/dev replacement when `ai.provider=mock` or profile=test.
 * Returns canned responses keyed by prompt heuristics. Cost always 0 unless staged.
 *
 * Tests stage exact responses via [queue]; each call pops the head, falling back to a
 * heuristic default when empty.
 */
@Component
@Profile("test")
class MockLLMClient : LLMClient {

    val queue: ArrayDeque<CompletionResponse> = ArrayDeque()

    override fun complete(req: CompletionRequest): CompletionResponse {
        queue.removeFirstOrNull()?.let { return it }
        val text = defaultResponse(req)
        return CompletionResponse(
            text = text,
            model = req.model,
            inputTokens = 100,
            outputTokens = 50,
            cachedInputTokens = 0,
            costCents = 0,
            latencyMs = 5,
            stopReason = "end_turn",
        )
    }

    private fun defaultResponse(req: CompletionRequest): String {
        val sys = req.systemPrompt
        return when {
            sys.contains("코드 리뷰어") -> """{"complexity":{"time":"O(N)","space":"O(1)"},"improvements":[],"variants":[]}"""
            sys.contains("문제 출제자") -> """{"title":"mock","descriptionMd":"mock","difficulty":"EASY","languageHints":["python"],"examples":[{"input":"1","expectedOutput":"1","explanation":null},{"input":"2","expectedOutput":"2","explanation":null}],"testCases":[{"input":"1","expectedOutput":"1","hidden":false,"weight":1},{"input":"2","expectedOutput":"2","hidden":false,"weight":1},{"input":"3","expectedOutput":"3","hidden":true,"weight":1},{"input":"4","expectedOutput":"4","hidden":true,"weight":1}],"constraintsMd":"none","expectedComplexity":"O(1)","suggestedTagSlugs":["dp"],"referenceSolutionPseudocode":"print input"}"""
            sys.contains("의사코드를 실제") -> "print(input())"
            sys.contains("학습 코치") -> "**현재 접근 요약** mock\n**막힌 부분 진단** mock\n**다음 한 걸음** 자료구조를 다시 살펴보라"
            else -> "mock response"
        }
    }
}
