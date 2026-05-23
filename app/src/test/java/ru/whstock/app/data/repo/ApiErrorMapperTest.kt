package ru.whstock.app.data.repo

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import ru.whstock.app.data.api.SimpleResult
import ru.whstock.app.domain.model.AppErrorSource
import java.net.SocketTimeoutException

class ApiErrorMapperTest {
    @Test
    fun `maps structured middleware error body without losing details`() {
        val json = """
            {
              "ok": false,
              "error": {
                "code": "ONE_C_REF_NOT_FOUND",
                "message": "Не найден склад",
                "source": "ONE_C",
                "retryable": false,
                "details": "Склад X",
                "correlationId": "corr-1"
              }
            }
        """.trimIndent()

        val error = ApiErrorMapper.fromResponse(
            response = Response.error(400, json.toResponseBody("application/json".toMediaType())),
            operation = "post-document",
            docId = "doc-1",
            idempotencyKey = "idem-1"
        )

        assertEquals(AppErrorSource.ONE_C, error.source)
        assertEquals("ONE_C_REF_NOT_FOUND", error.serverCode)
        assertEquals("Не найден склад", error.message)
        assertFalse(error.retryable)
        assertTrue(error.details.contains("Склад X"))
        assertEquals("corr-1", error.correlationId)
        assertEquals("idem-1", error.idempotencyKey)
    }

    @Test
    fun `maps legacy string error from successful SimpleResult body`() {
        val json = """{"ok":false,"error":"старый текст ошибки"}"""
        val result = ru.whstock.app.core.common.JsonCodec.gson.fromJson(json, SimpleResult::class.java)

        val error = ApiErrorMapper.fromResponse(
            response = Response.success(200, result),
            operation = "test"
        )

        assertEquals("HTTP_200", error.serverCode)
        assertEquals("старый текст ошибки", error.message)
    }

    @Test
    fun `maps timeout as retryable network error`() {
        val error = ApiErrorMapper.fromThrowable(
            throwable = SocketTimeoutException("timeout"),
            operation = "post-document"
        )

        assertEquals(AppErrorSource.NETWORK, error.source)
        assertEquals("NETWORK_ERROR", error.serverCode)
        assertEquals("Нет связи", error.message)
        assertTrue(error.retryable)
    }
}
