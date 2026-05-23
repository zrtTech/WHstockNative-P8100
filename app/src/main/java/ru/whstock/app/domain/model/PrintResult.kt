package ru.whstock.app.domain.model

enum class PrintStatus {
    SENT_TO_SERVER,
    QUEUED_OR_ACCEPTED,
    FAILED
}

data class PrintResult(
    val status: PrintStatus,
    val message: String,
    val printerName: String = "",
    val jobId: String = "",
    val source: String = "MIDDLEWARE"
)
