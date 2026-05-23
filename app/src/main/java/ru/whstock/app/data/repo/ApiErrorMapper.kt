package ru.whstock.app.data.repo

import com.google.gson.JsonElement
import retrofit2.Response
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.data.api.SimpleResult
import ru.whstock.app.domain.model.AppErrorInfo
import ru.whstock.app.domain.model.AppErrorSeverity
import ru.whstock.app.domain.model.AppErrorSource
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale

object ApiErrorMapper {
    fun fromThrowable(
        throwable: Throwable,
        operation: String,
        docId: String = "",
        docType: String = "",
        articul: String = "",
        idempotencyKey: String = "",
        correlationId: String = ""
    ): AppErrorInfo {
        val source = when (throwable) {
            is SocketTimeoutException, is UnknownHostException -> AppErrorSource.NETWORK
            else -> AppErrorSource.UNKNOWN
        }
        return AppErrorInfo(
            source = source,
            operation = operation,
            retryable = source == AppErrorSource.NETWORK,
            serverCode = when (source) {
                AppErrorSource.NETWORK -> "NETWORK_ERROR"
                else -> throwable.javaClass.simpleName.uppercase(Locale.US)
            },
            message = if (source == AppErrorSource.NETWORK) "Нет связи" else (throwable.message ?: "Неизвестная ошибка"),
            details = throwable.message.orEmpty(),
            docId = docId,
            docType = docType,
            articul = articul,
            idempotencyKey = idempotencyKey,
            correlationId = correlationId
        )
    }

    fun fromResponse(
        response: Response<SimpleResult>,
        operation: String,
        docId: String = "",
        docType: String = "",
        articul: String = "",
        idempotencyKey: String = "",
        correlationId: String = ""
    ): AppErrorInfo {
        val body = response.body()
        val rawError = response.errorBody()?.string().orEmpty()
        val parsed = parseErrorElement(rawError)
        val bodyError = body?.error
        val element = bodyError ?: parsed
        val code = errorField(element, "code").ifBlank { "HTTP_${response.code()}" }
        val rawMeaningful = rawError.takeUnless { it.isBlank() || it.trim() == "{}" }.orEmpty()
        val message = errorField(element, "message")
            .ifBlank { body?.errorMessage().orEmpty() }
            .ifBlank { rawMeaningful.ifBlank { "HTTP ${response.code()}" } }
        val source = parseSource(errorField(element, "source"), response.code())
        val retryable = errorBoolean(element, "retryable")
            ?: response.code().let { it == 408 || it == 409 || it == 425 || it == 429 || it >= 500 }
        return AppErrorInfo(
            source = source,
            operation = operation,
            severity = if (response.code() >= 500) AppErrorSeverity.ERROR else AppErrorSeverity.WARN,
            retryable = retryable,
            httpCode = response.code(),
            serverCode = code,
            message = message,
            details = rawError.ifBlank { element?.toString().orEmpty() },
            docId = docId,
            docType = docType,
            articul = articul,
            idempotencyKey = idempotencyKey,
            correlationId = errorField(element, "correlationId").ifBlank { body?.correlationId.orEmpty() }.ifBlank { correlationId }
        )
    }

    private fun parseErrorElement(raw: String): JsonElement? {
        if (raw.isBlank()) return null
        return runCatching {
            val root = JsonCodec.gson.fromJson(raw, JsonElement::class.java)
            if (root != null && root.isJsonObject && root.asJsonObject.has("error")) {
                root.asJsonObject.get("error")
            } else root
        }.getOrNull()
    }

    private fun errorField(element: JsonElement?, field: String): String {
        if (element == null || element.isJsonNull) return ""
        return when {
            element.isJsonObject -> element.asJsonObject.get(field)
                ?.takeIf { !it.isJsonNull }
                ?.asString
                .orEmpty()
            field == "message" && element.isJsonPrimitive -> element.asJsonPrimitive.asString
            else -> ""
        }
    }

    private fun errorBoolean(element: JsonElement?, field: String): Boolean? {
        if (element == null || !element.isJsonObject) return null
        return element.asJsonObject.get(field)
            ?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
            ?.asBoolean
    }

    private fun parseSource(raw: String, httpCode: Int?): AppErrorSource {
        return when (raw.uppercase(Locale.US)) {
            "NETWORK" -> AppErrorSource.NETWORK
            "MIDDLEWARE" -> AppErrorSource.MIDDLEWARE
            "ONE_C", "1C" -> AppErrorSource.ONE_C
            "VALIDATION" -> AppErrorSource.VALIDATION
            "DATABASE" -> AppErrorSource.DATABASE
            "PRINT" -> AppErrorSource.PRINT
            else -> when {
                httpCode == null -> AppErrorSource.UNKNOWN
                httpCode in 400..499 -> AppErrorSource.VALIDATION
                httpCode >= 500 -> AppErrorSource.ONE_C
                else -> AppErrorSource.UNKNOWN
            }
        }
    }
}
