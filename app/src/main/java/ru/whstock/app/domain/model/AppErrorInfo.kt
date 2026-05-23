package ru.whstock.app.domain.model

data class AppErrorInfo(
    val source: AppErrorSource,
    val operation: String,
    val severity: AppErrorSeverity = AppErrorSeverity.ERROR,
    val retryable: Boolean,
    val httpCode: Int? = null,
    val serverCode: String = "",
    val message: String,
    val details: String = "",
    val docId: String = "",
    val docType: String = "",
    val articul: String = "",
    val idempotencyKey: String = "",
    val correlationId: String = "",
    val createdAt: Long = System.currentTimeMillis()
) {
    fun summary(): String = when {
        serverCode.isNotBlank() -> "$serverCode: $message"
        httpCode != null -> "HTTP $httpCode: $message"
        else -> message
    }
}

enum class AppErrorSource {
    NETWORK,
    MIDDLEWARE,
    ONE_C,
    VALIDATION,
    DATABASE,
    PRINT,
    UNKNOWN
}

enum class AppErrorSeverity {
    INFO,
    WARN,
    ERROR,
    CRITICAL
}
