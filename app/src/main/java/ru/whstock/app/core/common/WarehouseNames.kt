package ru.whstock.app.core.common

import java.util.LinkedHashMap
import java.util.Locale

object WarehouseNames {
    private val locale = Locale.forLanguageTag("ru-RU")

    val defaults: List<String> = listOf("Магазин", "Розница", "Склад")

    fun normalizeName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isBlank()) return ""
        return when (cleaned.lowercase(locale)) {
            "магазин" -> "Магазин"
            "розница" -> "Розница"
            "склад" -> "Склад"
            else -> cleaned.split(' ').joinToString(" ") { token ->
                token.lowercase(locale).replaceFirstChar { char ->
                    if (char.isLowerCase()) {
                        char.titlecase(locale)
                    } else {
                        char.toString()
                    }
                }
            }
        }
    }

    fun normalizeList(values: List<String>): List<String> {
        val ordered = LinkedHashMap<String, String>()
        values.forEach { raw ->
            val normalized = normalizeName(raw)
            if (normalized.isNotBlank()) {
                val key = normalized.lowercase(locale)
                if (!ordered.containsKey(key)) {
                    ordered[key] = normalized
                }
            }
        }
        return ordered.values.toList().ifEmpty { defaults }
    }
}
