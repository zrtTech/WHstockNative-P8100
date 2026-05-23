package ru.whstock.app.core.common

object TextNormalizers {
    private val uidRegex =
        Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)

    fun normalizeCell(raw: String): String = raw.trim().uppercase()

    fun normalizeArticle(raw: String): String = raw.trim().uppercase()

    fun normalizeWarehouse(raw: String): String = WarehouseNames.normalizeName(raw)

    fun normalizeCurrency(raw: String): String = raw.trim().uppercase()

    fun normalizeUid(raw: String?): String? = raw
        ?.trim()
        ?.lowercase()
        ?.takeIf { it.isNotBlank() }

    fun normalizeScan(raw: String): String = raw.trim().replace("\u0000", "").uppercase()

    fun isUid(raw: String): Boolean = uidRegex.matches(raw.trim())

    fun toDouble(value: String?): Double = value?.replace(',', '.')?.toDoubleOrNull() ?: 0.0

    fun normalizeMeters(value: Double): Double = if (value.isFinite() && value > 0.0) value else 0.0
}
