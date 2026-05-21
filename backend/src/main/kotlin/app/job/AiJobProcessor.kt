package app.job

/**
 * AI 잡 실제 처리 훅. ai-integration-engineer가 app.ai에서 구현체(@Component)를 제공하면
 * AiPoller가 자동으로 사용한다. 구현체가 없으면 NoopAiJobProcessor가 잡을 실패 처리한다.
 *
 * 반환: 성공 시 Job.result에 저장될 Map. 예외를 던지면 AiPoller가 errorCode로 매핑한다.
 */
interface AiJobProcessor {
    /** 처리 가능한 잡 타입(AI_REVIEW, AI_HINT, AI_GENERATE_PROBLEM). */
    fun supports(type: JobType): Boolean

    fun process(job: Job): Map<String, Any?>
}

data class AiJobException(
    val errorCode: String,
    override val message: String,
) : RuntimeException(message)
