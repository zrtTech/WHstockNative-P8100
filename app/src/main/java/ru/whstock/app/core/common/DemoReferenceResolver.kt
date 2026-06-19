package ru.whstock.app.core.common

import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.Product

object DemoReferenceResolver {
    val demoCells: List<String> = listOf("A1", "B-03", "C-14", "D5", "E7")
    val demoBrands: List<String> = listOf("Loro Piana", "DemoBrand")

    fun isDemoLike(settings: AppSettings): Boolean =
        settings.serverUrl.isBlank() || settings.kioskDemoMode || settings.developerOfflineMode

    fun effectiveKnownCells(
        settings: AppSettings,
        product: Product? = null,
        extraCells: List<String> = emptyList()
    ): List<String> {
        val productCells = product?.stockRows.orEmpty().map { it.cell }
        val demoSeed = if (isDemoLike(settings)) demoCells else emptyList()
        return (settings.knownCells + productCells + extraCells + demoSeed)
            .map { TextNormalizers.normalizeCell(it) }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    fun effectiveKnownBrands(
        settings: AppSettings,
        product: Product? = null,
        extraBrands: List<String> = emptyList()
    ): List<String> {
        val demoSeed = if (isDemoLike(settings)) demoBrands + listOfNotNull(product?.brand) else emptyList()
        return BrandRules.normalizeList(settings.knownBrands + extraBrands + demoSeed)
    }
}
