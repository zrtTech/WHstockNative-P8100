package ru.whstock.app.data.repo

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import ru.whstock.app.data.api.SimpleResult
import ru.whstock.app.domain.model.PrintStatus

class PrintResponseMapperTest {
    @Test
    fun `http 200 ok true returns print result with server message`() {
        val result = PrintResponseMapper.requireSuccess(
            Response.success(
                SimpleResult(
                    ok = true,
                    status = "SENT_TO_SERVER",
                    message = "Этикетка: данные отправлены на Zebra-1",
                    printer = "Zebra-1",
                    jobId = "job-1"
                )
            ),
            defaultLabel = "Этикетка"
        )

        assertEquals(PrintStatus.SENT_TO_SERVER, result.status)
        assertEquals("Этикетка: данные отправлены на Zebra-1", result.message)
        assertEquals("Zebra-1", result.printerName)
        assertEquals("job-1", result.jobId)
    }

    @Test
    fun `http 200 ok false is treated as print failure`() {
        val failure = runCatching {
            PrintResponseMapper.requireSuccess(
                Response.success(SimpleResult(ok = false, error = ru.whstock.app.core.common.JsonCodec.gson.toJsonTree("Принтер не найден"))),
                defaultLabel = "A4"
            )
        }

        assertTrue(failure.isFailure)
        assertEquals("Принтер не найден", failure.exceptionOrNull()?.message)
    }

    @Test
    fun `legacy http 200 without ok falls back to accepted status`() {
        val result = PrintResponseMapper.requireSuccess(
            Response.success(SimpleResult(message = "legacy accepted")),
            defaultLabel = "Хангер"
        )

        assertEquals(PrintStatus.QUEUED_OR_ACCEPTED, result.status)
        assertEquals("legacy accepted", result.message)
    }

    @Test
    fun `http error body exposes meaningful print error`() {
        val body = """{"ok":false,"error":{"message":"1С вернула 500"}}"""
            .toResponseBody("application/json".toMediaType())

        val failure = runCatching {
            PrintResponseMapper.requireSuccess(
                Response.error(500, body),
                defaultLabel = "A4"
            )
        }

        assertTrue(failure.isFailure)
        assertEquals("1С вернула 500", failure.exceptionOrNull()?.message)
    }
}
