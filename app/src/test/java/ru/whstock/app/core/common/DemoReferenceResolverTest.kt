package ru.whstock.app.core.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.whstock.app.domain.model.AppSettings
import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.StockRow

class DemoReferenceResolverTest {
    @Test
    fun demoLikeSettingsIncludeDemoCells() {
        val cells = DemoReferenceResolver.effectiveKnownCells(AppSettings(serverUrl = ""))

        listOf("A1", "B-03", "C-14", "D5", "E7").forEach { cell ->
            assertTrue(cells.contains(cell))
        }
    }

    @Test
    fun productionSettingsDoNotIncludeDemoCells() {
        val cells = DemoReferenceResolver.effectiveKnownCells(AppSettings(serverUrl = "https://example.test"))

        assertFalse(cells.contains("D5"))
    }

    @Test
    fun demoLikeSettingsAcceptDemoBrands() {
        val brands = DemoReferenceResolver.effectiveKnownBrands(AppSettings(serverUrl = ""))
        val result = BrandRules.validate("loro piana", brands, allowNew = false)

        assertTrue(result is BrandRules.Result.Valid)
    }

    @Test
    fun productionSettingsKeepBrandRestrictions() {
        val brands = DemoReferenceResolver.effectiveKnownBrands(AppSettings(serverUrl = "https://example.test"))
        val result = BrandRules.validate("Loro Piana", brands, allowNew = false)

        assertTrue(result is BrandRules.Result.Invalid)
    }

    @Test
    fun demoLikeSettingsIncludeProductCells() {
        val product = Product(stockRows = listOf(StockRow("Магазин", "Z9", 1.0)))
        val cells = DemoReferenceResolver.effectiveKnownCells(AppSettings(serverUrl = ""), product)

        assertTrue(cells.contains("Z9"))
    }
}
