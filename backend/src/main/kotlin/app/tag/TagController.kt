package app.tag

import app.common.exception.ConflictException
import app.common.response.ApiEnvelope
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.util.UUID

data class TagResponse(
    val id: UUID,
    val name: String,
    val slug: String,
    val description: String?,
) {
    companion object {
        fun from(t: Tag) = TagResponse(t.id, t.name, t.slug, t.description)
    }
}

data class CreateTagRequest(
    @field:NotBlank @field:Size(max = 60) val name: String,
    @field:NotBlank @field:Size(max = 40) @field:Pattern(regexp = "^[a-z0-9_-]+$") val slug: String,
    @field:Size(max = 200) val description: String? = null,
)

@RestController
@RequestMapping("/tags")
class TagController(private val repo: TagRepository) {

    @GetMapping
    fun list(): ApiEnvelope<List<TagResponse>> =
        ApiEnvelope.success(repo.findAll().map(TagResponse::from))

    @PostMapping
    fun create(@RequestBody req: CreateTagRequest): ResponseEntity<ApiEnvelope<TagResponse>> {
        if (repo.findBySlug(req.slug) != null) throw ConflictException("이미 존재하는 슬러그입니다: ${req.slug}")
        val saved = repo.save(Tag(name = req.name, slug = req.slug, description = req.description, createdAt = Instant.now()))
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiEnvelope.success(TagResponse.from(saved)))
    }
}
