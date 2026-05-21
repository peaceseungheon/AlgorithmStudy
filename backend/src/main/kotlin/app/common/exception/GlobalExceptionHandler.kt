package app.common.exception

import app.ai.exceptions.LLMBudgetExceededException
import app.ai.exceptions.PromptInjectionRejectedException
import app.common.response.ErrorBody
import app.common.response.ErrorEnvelope
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class GlobalExceptionHandler {

    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(DomainException::class)
    fun handleDomain(e: DomainException): ResponseEntity<ErrorEnvelope> {
        return ResponseEntity.status(e.httpStatus).body(
            ErrorEnvelope(error = ErrorBody(e.errorCode, e.message ?: "", e.details))
        )
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidation(e: MethodArgumentNotValidException): ResponseEntity<ErrorEnvelope> {
        val fields = e.bindingResult.fieldErrors.associate { it.field to (it.defaultMessage ?: "invalid") }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(
            ErrorEnvelope(error = ErrorBody("VALIDATION_ERROR", "요청 본문 검증에 실패했습니다", mapOf("fields" to fields)))
        )
    }

    @ExceptionHandler(LLMBudgetExceededException::class)
    fun handleBudget(e: LLMBudgetExceededException): ResponseEntity<ErrorEnvelope> =
        ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED).body(
            ErrorEnvelope(
                error = ErrorBody(
                    "LLM_BUDGET_EXCEEDED",
                    "오늘의 AI 사용 예산을 모두 사용했습니다",
                    mapOf("usedCents" to e.usedCents, "dailyLimitCents" to e.dailyLimitCents),
                )
            )
        )

    @ExceptionHandler(PromptInjectionRejectedException::class)
    fun handlePromptInjection(e: PromptInjectionRejectedException): ResponseEntity<ErrorEnvelope> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST).body(
            ErrorEnvelope(error = ErrorBody("VALIDATION_ERROR", "입력이 거부되었습니다", mapOf("reason" to "prompt_injection")))
        )

    @ExceptionHandler(IllegalArgumentException::class)
    fun handleIllegal(e: IllegalArgumentException): ResponseEntity<ErrorEnvelope> {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(
            ErrorEnvelope(error = ErrorBody("VALIDATION_ERROR", e.message ?: "잘못된 요청"))
        )
    }

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(e: Exception): ResponseEntity<ErrorEnvelope> {
        log.error("Unhandled exception", e)
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(
            ErrorEnvelope(error = ErrorBody("INTERNAL_ERROR", "서버 오류가 발생했습니다"))
        )
    }
}
