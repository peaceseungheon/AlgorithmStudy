package app.ai

import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/**
 * DB-backed AI response cache + interaction recorder.
 *
 * Persists every interaction to `ai_interaction` (cost tracking + audit) and serves cached
 * results keyed by `cache_key` while `cached_until > now`.
 *
 * Typed result objects (e.g. ReviewService.ParsedReview) are serialized to JSON maps via Jackson
 * at the boundary; callers read them back through [CachedAIResult.parsedResult] as a JsonNode.
 */
interface AIResponseCache {
    fun get(cacheKey: String): CachedAIResult?

    fun put(spec: CachePutSpec): UUID

    /** Records a cache-hit row (cost 0). Per data model §3.4, hits also produce a stats row. */
    fun recordCacheHit(
        userId: UUID,
        type: String,
        problemId: UUID?,
        attemptId: UUID?,
        cacheKey: String,
        model: String,
        promptVersion: String,
        parsedResult: Any,
    ): UUID

    fun recordFailure(
        userId: UUID,
        type: String,
        problemId: UUID?,
        attemptId: UUID?,
        cacheKey: String,
        model: String,
        promptVersion: String,
        status: String,
        errorCode: String,
        errorMessage: String,
        costCents: Int = 0,
    ): UUID
}

/** All inputs needed to persist a successful, freshly-computed interaction. */
data class CachePutSpec(
    val userId: UUID,
    val type: String,
    val problemId: UUID?,
    val attemptId: UUID?,
    val cacheKey: String,
    val model: String,
    val promptVersion: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val costCents: Int,
    val latencyMs: Int,
    val requestPayload: Any,
    val responsePayload: Any,
    val parsedResult: Any,
    val ttl: Duration,
)

data class CachedAIResult(
    val originalInteractionId: UUID,
    val model: String,
    val parsedResult: com.fasterxml.jackson.databind.JsonNode,
)

@Service
class AIResponseCacheImpl(
    private val repo: AIInteractionRepository,
    private val objectMapper: ObjectMapper,
) : AIResponseCache {

    private fun toMap(o: Any): Map<String, Any?> =
        objectMapper.convertValue(o, object : com.fasterxml.jackson.core.type.TypeReference<Map<String, Any?>>() {})

    @Transactional(readOnly = true)
    override fun get(cacheKey: String): CachedAIResult? {
        val hit = repo.findCached(cacheKey, OffsetDateTime.now()) ?: return null
        val parsed = hit.parsedResult ?: return null
        return CachedAIResult(hit.id, hit.model, objectMapper.valueToTree(parsed))
    }

    @Transactional
    override fun put(spec: CachePutSpec): UUID {
        val entity = AIInteractionEntity(
            userId = spec.userId,
            type = spec.type,
            problemId = spec.problemId,
            attemptId = spec.attemptId,
            cacheKey = spec.cacheKey,
            cacheHit = false,
            model = spec.model,
            promptVersion = spec.promptVersion,
            inputTokens = spec.inputTokens,
            outputTokens = spec.outputTokens,
            costCents = spec.costCents,
            requestPayload = toMap(spec.requestPayload),
            responsePayload = toMap(spec.responsePayload),
            parsedResult = toMap(spec.parsedResult),
            status = "SUCCEEDED",
            latencyMs = spec.latencyMs,
            // GENERATE uses ttl=ZERO → never served from cache (cached_until == now).
            cachedUntil = OffsetDateTime.now().plus(spec.ttl),
        )
        return repo.save(entity).id
    }

    @Transactional
    override fun recordCacheHit(
        userId: UUID,
        type: String,
        problemId: UUID?,
        attemptId: UUID?,
        cacheKey: String,
        model: String,
        promptVersion: String,
        parsedResult: Any,
    ): UUID {
        val entity = AIInteractionEntity(
            userId = userId,
            type = type,
            problemId = problemId,
            attemptId = attemptId,
            cacheKey = cacheKey,
            cacheHit = true,
            model = model,
            promptVersion = promptVersion,
            inputTokens = 0,
            outputTokens = 0,
            costCents = 0,
            requestPayload = emptyMap(),
            parsedResult = toMap(parsedResult),
            status = "SUCCEEDED",
        )
        return repo.save(entity).id
    }

    @Transactional
    override fun recordFailure(
        userId: UUID,
        type: String,
        problemId: UUID?,
        attemptId: UUID?,
        cacheKey: String,
        model: String,
        promptVersion: String,
        status: String,
        errorCode: String,
        errorMessage: String,
        costCents: Int,
    ): UUID {
        val entity = AIInteractionEntity(
            userId = userId,
            type = type,
            problemId = problemId,
            attemptId = attemptId,
            cacheKey = cacheKey,
            cacheHit = false,
            model = model,
            promptVersion = promptVersion,
            costCents = costCents,
            requestPayload = emptyMap(),
            status = status,
            errorCode = errorCode,
            errorMessage = errorMessage.take(2000),
        )
        return repo.save(entity).id
    }
}

object CacheKeys {
    fun sha256(s: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun reviewKey(problemId: UUID, codeHash: String, promptVersion: String): String =
        sha256("REVIEW|$problemId|$codeHash|$promptVersion")

    fun hintKey(attemptId: UUID, hintLevel: Int, promptVersion: String): String =
        sha256("HINT|$attemptId|$hintLevel|$promptVersion")

    fun generateKey(tagSlugs: List<String>, difficulty: String, promptVersion: String, salt: String): String =
        sha256("GENERATE|${tagSlugs.sorted().joinToString(",")}|$difficulty|$promptVersion|$salt")
}
