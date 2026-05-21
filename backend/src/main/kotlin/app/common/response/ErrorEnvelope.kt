package app.common.response

data class ErrorEnvelope(
    val success: Boolean = false,
    val error: ErrorBody,
)

data class ErrorBody(
    val code: String,
    val message: String,
    val details: Map<String, Any?>? = null,
)
