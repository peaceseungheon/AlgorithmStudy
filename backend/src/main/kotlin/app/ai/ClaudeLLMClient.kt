package app.ai

import app.ai.exceptions.LLMProviderException
import app.ai.exceptions.LLMRateLimitException
import app.ai.exceptions.LLMTimeoutException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration

/**
 * Anthropic Messages API client.
 *
 * - Endpoint: https://api.anthropic.com/v1/messages
 * - Retries 429/5xx with 1s/2s/4s backoff (3 attempts total).
 * - 30s per-request timeout.
 * - Costs computed via [Pricing].
 *
 * Active when `ai.provider != mock`. Tests use [MockLLMClient].
 */
@Component
@Profile("!test")
class ClaudeLLMClient(
    @Value("\${app.ai.anthropic-api-key:}") private val apiKey: String,
    @Value("\${app.ai.anthropic-base-url:https://api.anthropic.com}") private val baseUrl: String,
    private val objectMapper: ObjectMapper,
) : LLMClient {

    private val log = LoggerFactory.getLogger(ClaudeLLMClient::class.java)
    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    override fun complete(req: CompletionRequest): CompletionResponse {
        val body = buildRequestBody(req)
        val request = HttpRequest.newBuilder()
            .uri(URI.create("$baseUrl/v1/messages"))
            .timeout(Duration.ofSeconds(30))
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("content-type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

        var lastException: Exception? = null
        val startedAt = System.currentTimeMillis()

        for (attempt in 1..3) {
            try {
                val response = http.send(request, HttpResponse.BodyHandlers.ofString())
                when (response.statusCode()) {
                    in 200..299 -> {
                        val latency = (System.currentTimeMillis() - startedAt).toInt()
                        return parseResponse(req.model, response.body(), latency)
                    }
                    429 -> {
                        log.warn("Anthropic 429 (attempt {}/3)", attempt)
                        lastException = LLMRateLimitException("HTTP 429 from Anthropic")
                    }
                    in 500..599 -> {
                        log.warn("Anthropic {} (attempt {}/3): {}", response.statusCode(), attempt, response.body().take(200))
                        lastException = LLMProviderException("HTTP ${response.statusCode()} from Anthropic")
                    }
                    else -> {
                        throw LLMProviderException("HTTP ${response.statusCode()} from Anthropic: ${response.body().take(500)}")
                    }
                }
            } catch (e: HttpTimeoutException) {
                lastException = LLMTimeoutException("HTTP timeout to Anthropic (attempt $attempt)", e)
                log.warn("Anthropic timeout (attempt {}/3)", attempt)
            } catch (e: java.io.IOException) {
                lastException = LLMProviderException("Network error: ${e.message}", e)
                log.warn("Anthropic network error (attempt {}/3): {}", attempt, e.message)
            }

            if (attempt < 3) {
                Thread.sleep((1000L shl (attempt - 1)))
            }
        }
        throw lastException ?: LLMProviderException("Anthropic call failed after 3 attempts")
    }

    private fun buildRequestBody(req: CompletionRequest): String {
        val systemBlock = if (req.cacheKey != null) {
            // ephemeral prompt-cache marker on system message
            listOf(mapOf(
                "type" to "text",
                "text" to req.systemPrompt,
                "cache_control" to mapOf("type" to "ephemeral"),
            ))
        } else {
            req.systemPrompt
        }

        val payload = mutableMapOf<String, Any>(
            "model" to req.model,
            "max_tokens" to req.maxTokens,
            "temperature" to req.temperature,
            "system" to systemBlock,
            "messages" to listOf(
                mapOf("role" to "user", "content" to req.userMessage)
            ),
        )
        if (req.stopSequences.isNotEmpty()) {
            payload["stop_sequences"] = req.stopSequences
        }
        return objectMapper.writeValueAsString(payload)
    }

    private fun parseResponse(model: String, body: String, latencyMs: Int): CompletionResponse {
        val root: JsonNode = objectMapper.readTree(body)
        val text = root.path("content")
            .filter { it.path("type").asText() == "text" }
            .joinToString("") { it.path("text").asText() }
        val usage = root.path("usage")
        val inputTokens = usage.path("input_tokens").asInt(0)
        val outputTokens = usage.path("output_tokens").asInt(0)
        val cachedInputTokens = usage.path("cache_read_input_tokens").asInt(0)
        val stopReason = root.path("stop_reason").asText("end_turn")
        val cost = Pricing.computeCostCents(model, inputTokens, outputTokens, cachedInputTokens)
        return CompletionResponse(
            text = text,
            model = model,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            cachedInputTokens = cachedInputTokens,
            costCents = cost,
            latencyMs = latencyMs,
            stopReason = stopReason,
        )
    }
}
