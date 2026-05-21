package app.ai

import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap

/**
 * Loads versioned Markdown prompt files from classpath `app/ai/prompts/` and splits them into
 * `## system` and `## user` sections. Variables in the form `{{name}}` are replaced at render time
 * using simple literal substitution (no expression language → injection-safe by construction).
 *
 * Files are cached in memory after first load (immutable on classpath).
 */
@Component
class PromptLoader {

    private val cache = ConcurrentHashMap<String, ParsedPrompt>()

    fun load(name: String): ParsedPrompt = cache.computeIfAbsent(name) { parse(readClasspath(it)) }

    private fun readClasspath(name: String): String {
        val resource = ClassPathResource("app/ai/prompts/$name")
        require(resource.exists()) { "Prompt not found on classpath: app/ai/prompts/$name" }
        return resource.inputStream.use { it.bufferedReader(Charsets.UTF_8).readText() }
    }

    private fun parse(content: String): ParsedPrompt {
        val systemIdx = content.indexOf("## system")
        val userIdx = content.indexOf("## user")
        require(systemIdx >= 0 && userIdx > systemIdx) {
            "Prompt must contain '## system' followed by '## user' sections"
        }
        val system = content.substring(systemIdx + "## system".length, userIdx).trim()
        val user = content.substring(userIdx + "## user".length).trim()
        return ParsedPrompt(system, user)
    }
}

data class ParsedPrompt(val system: String, val userTemplate: String) {
    /**
     * Replaces `{{key}}` occurrences in [userTemplate] with `vars[key]`.
     * Values are NOT interpreted as templates themselves (no recursion) — injection-safe.
     * Missing keys leave the placeholder intact (helps test failures surface).
     */
    fun renderUser(vars: Map<String, String>): String {
        var out = userTemplate
        for ((k, v) in vars) {
            out = out.replace("{{$k}}", v)
        }
        return out
    }
}
