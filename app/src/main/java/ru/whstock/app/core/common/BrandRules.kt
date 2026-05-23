package ru.whstock.app.core.common

object BrandRules {
    fun normalizeList(brands: List<String>): List<String> =
        brands.map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)

    fun canonicalOrNull(input: String, brands: List<String>): String? {
        val value = input.trim()
        if (value.isBlank()) return ""
        return brands.firstOrNull { it.equals(value, ignoreCase = true) }
    }

    fun canonicalOrInput(input: String, brands: List<String>): String {
        val value = input.trim()
        return canonicalOrNull(value, brands) ?: value
    }

    fun suggestions(query: String, brands: List<String>): List<String> {
        val normalized = normalizeList(brands)
        val value = query.trim()
        if (value.isBlank()) return normalized
        return normalized.filter { it.startsWith(value, ignoreCase = true) }
            .ifEmpty { normalized.filter { it.contains(value, ignoreCase = true) } }
    }

    fun validate(input: String, brands: List<String>, allowNew: Boolean): Result {
        val value = input.trim()
        if (value.isBlank()) return Result.Valid("")
        val normalizedBrands = normalizeList(brands)
        val canonical = canonicalOrNull(value, normalizedBrands)
        if (canonical != null) return Result.Valid(canonical)
        if (allowNew) return Result.Valid(value)
        return when {
            normalizedBrands.isEmpty() -> Result.Invalid("Справочник брендов 1С не загружен")
            else -> Result.Invalid("Выберите бренд из справочника 1С")
        }
    }

    sealed interface Result {
        data class Valid(val value: String) : Result
        data class Invalid(val message: String) : Result
    }
}
