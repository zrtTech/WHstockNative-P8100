package ru.whstock.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandRulesTest {
    @Test
    fun suggestionsPreferPrefixMatches() {
        val result = BrandRules.suggestions("lor", listOf("DemoBrand", "Loro Piana", "Other Loro"))

        assertEquals(listOf("Loro Piana"), result)
    }

    @Test
    fun validateUsesCanonicalOneCBrandIgnoringCase() {
        val result = BrandRules.validate("loro piana", listOf("Loro Piana"), allowNew = false)

        assertEquals(BrandRules.Result.Valid("Loro Piana"), result)
    }

    @Test
    fun validateBlocksUnknownBrandByDefault() {
        val result = BrandRules.validate("Loro", listOf("Loro Piana"), allowNew = false)

        assertTrue(result is BrandRules.Result.Invalid)
    }

    @Test
    fun validateAllowsUnknownBrandOnlyWhenEnabled() {
        val result = BrandRules.validate("New Brand", listOf("Loro Piana"), allowNew = true)

        assertEquals(BrandRules.Result.Valid("New Brand"), result)
    }
}
