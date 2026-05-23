package ru.whstock.app.core.common

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object DateFormats {
    private val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    private val displayFormatter = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru"))

    fun toIso(timestamp: Long): String = isoFormatter.format(Date(timestamp))

    fun toDisplay(timestamp: Long): String = displayFormatter.format(Date(timestamp))
}
