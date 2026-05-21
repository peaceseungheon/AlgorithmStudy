package app.common.exception

import org.springframework.http.HttpStatus

abstract class DomainException(
    val errorCode: String,
    val httpStatus: HttpStatus,
    message: String,
    val details: Map<String, Any?>? = null,
) : RuntimeException(message)

class ProblemNotFoundException(id: Any) :
    DomainException("PROBLEM_NOT_FOUND", HttpStatus.NOT_FOUND, "문제를 찾을 수 없습니다: $id")

class AttemptNotFoundException(id: Any) :
    DomainException("ATTEMPT_NOT_FOUND", HttpStatus.NOT_FOUND, "풀이를 찾을 수 없습니다: $id")

class ReviewCardNotFoundException(id: Any) :
    DomainException("REVIEW_CARD_NOT_FOUND", HttpStatus.NOT_FOUND, "복습 카드를 찾을 수 없습니다: $id")

class JobNotFoundException(id: Any) :
    DomainException("JOB_NOT_FOUND", HttpStatus.NOT_FOUND, "잡을 찾을 수 없습니다: $id")

class TagNotFoundException(slug: String) :
    DomainException("TAG_NOT_FOUND", HttpStatus.NOT_FOUND, "태그를 찾을 수 없습니다: $slug")

class AttemptNotAcceptedException :
    DomainException("ATTEMPT_NOT_ACCEPTED", HttpStatus.BAD_REQUEST, "정답 풀이만 AI 리뷰를 요청할 수 있습니다")

class AuthRequiredException :
    DomainException("AUTH_REQUIRED", HttpStatus.UNAUTHORIZED, "인증이 필요합니다")

class InvalidCredentialsException :
    DomainException("AUTH_INVALID_CREDENTIALS", HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다")

class RefreshTokenInvalidException :
    DomainException("AUTH_REFRESH_INVALID", HttpStatus.UNAUTHORIZED, "리프레시 토큰이 유효하지 않습니다")

class ForbiddenException(message: String = "권한이 없습니다") :
    DomainException("AUTH_FORBIDDEN", HttpStatus.FORBIDDEN, message)

class ConflictException(message: String = "리소스 상태가 충돌합니다") :
    DomainException("CONFLICT", HttpStatus.CONFLICT, message)

class LlmBudgetExceededException(resetAt: String) :
    DomainException(
        "LLM_BUDGET_EXCEEDED",
        HttpStatus.PAYMENT_REQUIRED,
        "오늘의 AI 사용 예산을 모두 사용했습니다",
        mapOf("resetAt" to resetAt),
    )

class SandboxUnavailableException(message: String = "샌드박스를 사용할 수 없습니다") :
    DomainException("SANDBOX_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, message)

class RateLimitedException :
    DomainException("RATE_LIMITED", HttpStatus.TOO_MANY_REQUESTS, "요청 한도를 초과했습니다")
