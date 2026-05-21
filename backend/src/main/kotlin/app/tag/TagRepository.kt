package app.tag

import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface TagRepository : JpaRepository<Tag, UUID> {
    fun findBySlug(slug: String): Tag?
    fun findBySlugIn(slugs: Collection<String>): List<Tag>
}
