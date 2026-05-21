package app.sandbox

import app.common.exception.SandboxUnavailableException
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.PropertyNamingStrategies
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.kotlinModule
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.body
import java.time.Duration

@Component
@Profile("!test")
class HttpSandboxExecutor(
    @Value("\${app.sandbox.base-url}") private val baseUrl: String,
    @Value("\${app.sandbox.timeout-seconds:30}") private val timeoutSeconds: Long,
) : SandboxExecutor {

    private val log = LoggerFactory.getLogger(javaClass)

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(kotlinModule())
        .registerModule(JavaTimeModule())
        .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)

    private val client: RestClient = RestClient.builder()
        .baseUrl(baseUrl)
        .messageConverters { converters ->
            converters.removeIf { it is MappingJackson2HttpMessageConverter }
            converters.add(0, MappingJackson2HttpMessageConverter(mapper))
        }
        .requestFactory(SimpleClientHttpRequestFactory().also {
            it.setConnectTimeout(Duration.ofSeconds(5))
            it.setReadTimeout(Duration.ofSeconds(timeoutSeconds))
        })
        .build()

    override fun execute(req: SandboxExecuteRequest): SandboxExecuteResult {
        // 429 CAPACITY_EXCEEDED 시 200ms 백오프 + 최대 3회 재시도 (sandbox §4 계약).
        var lastError: Exception? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            try {
                return client.post()
                    .uri("/execute")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(req)
                    .retrieve()
                    .body<SandboxExecuteResult>()
                    ?: throw SandboxUnavailableException("샌드박스 응답이 비어있음")
            } catch (e: HttpClientErrorException) {
                if (e.statusCode == HttpStatus.TOO_MANY_REQUESTS) {
                    lastError = e
                    log.warn("Sandbox 429 capacity exceeded (attempt {}/{})", attempt + 1, MAX_ATTEMPTS)
                    if (attempt < MAX_ATTEMPTS - 1) Thread.sleep(CAPACITY_BACKOFF_MS)
                } else {
                    throw SandboxUnavailableException("샌드박스 클라이언트 오류: ${e.statusCode}")
                }
            } catch (e: SandboxUnavailableException) {
                throw e
            } catch (e: Exception) {
                log.error("Sandbox execution failed", e)
                throw SandboxUnavailableException("샌드박스 호출 실패: ${e.message}")
            }
        }
        throw SandboxUnavailableException("샌드박스 용량 초과 (재시도 ${MAX_ATTEMPTS}회 실패): ${lastError?.message}")
    }

    companion object {
        private const val MAX_ATTEMPTS = 3
        private const val CAPACITY_BACKOFF_MS = 200L
    }

    override fun isHealthy(): Boolean = try {
        client.get().uri("/health").retrieve().toBodilessEntity()
        true
    } catch (_: Exception) {
        false
    }
}
