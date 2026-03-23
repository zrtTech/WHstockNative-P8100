package ru.whstock.app.core.common

import kotlin.math.abs

object CompositionValidator {
    data class InputFormatResult(
        val text: String,
        val cursor: Int
    )

    private val percentRegex = Regex("""(\d+(?:[.,]\d+)?)\s*%""")
    private val compositionLetter = Regex("""[A-ZА-ЯЁ]""")
    private val digit = Regex("""\d""")

    fun sum(input: String): Double {
        return percentRegex.findAll(input.uppercase())
            .sumOf { match -> match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: 0.0 }
    }

    fun isValid(input: String): Boolean {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return true
        val total = sum(trimmed)
        if (total == 0.0) return true
        return abs(total - 100.0) < 0.01
    }

    fun normalize(input: String): String {
        var value = input.uppercase()
        value = value.replace(Regex("""[,;]+"""), " ")
        value = value.replace(Regex("""(\d)\s+([A-ZА-ЯЁ])"""), "$1$2")
        value = value.replace(Regex("""(\d+(?:[.,]\d+)?)\s*%?\s*(?=[A-ZА-ЯЁ])"""), "$1%")
        value = value.replace(Regex("""([A-ZА-ЯЁ])(\d)"""), "$1 $2")
        return value.replace(Regex("""\s{2,}"""), " ").trim()
    }

    fun formatInput(input: String, cursor: Int): InputFormatResult {
        val raw = input.uppercase()
        val safeCursor = cursor.coerceIn(0, raw.length)
        val out = StringBuilder()
        var insertedBeforeCursor = 0

        for (index in raw.indices) {
            val char = raw[index]
            val last = out.lastOrNull()?.toString().orEmpty()

            if (compositionLetter.matches(char.toString()) && digit.matches(last)) {
                out.append('%')
                if (index <= safeCursor) insertedBeforeCursor++
            } else if (digit.matches(char.toString()) && compositionLetter.matches(last)) {
                out.append(' ')
                if (index <= safeCursor) insertedBeforeCursor++
            }
            out.append(char)
        }

        val formatted = out.toString()
        val newCursor = (safeCursor + insertedBeforeCursor).coerceAtMost(formatted.length)
        return InputFormatResult(formatted, newCursor)
    }

    fun buildHint(input: String): String? {
        val total = sum(input)
        if (total == 0.0) return null
        return when {
            abs(total - 100.0) < 0.01 -> "Сумма: 100%"
            total > 100.0 -> "Превышение: ${"%.1f".format(total)}% (на ${"%.1f".format(total - 100.0)}% больше)"
            else -> "Сумма: ${"%.1f".format(total)}% — не хватает ${"%.1f".format(100.0 - total)}%"
        }
    }
}
