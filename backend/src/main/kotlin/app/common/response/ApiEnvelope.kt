package app.common.response

data class ApiEnvelope<T>(
    val success: Boolean,
    val data: T? = null,
    val meta: Map<String, Any?>? = null,
) {
    companion object {
        fun <T> success(data: T, meta: Map<String, Any?>? = null): ApiEnvelope<T> =
            ApiEnvelope(success = true, data = data, meta = meta)
    }
}

data class PaginationMeta(
    val page: Int,
    val size: Int,
    val total: Long,
    val sort: List<String>? = null,
)
