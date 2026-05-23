package ru.whstock.app.data.repo

import com.google.gson.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.whstock.app.data.api.OneCReference
import ru.whstock.app.data.api.OneCReferencesResponse
import ru.whstock.app.domain.model.AppSettings

class OneCReferenceSettingsApplierTest {
    @Test
    fun `positive 1c rate updates settings and marks source`() {
        val updated = OneCReferenceSettingsApplier.apply(
            current = AppSettings(rubPerAccountingUnit = 99.0, oneCAccountingCurrency = "OLD"),
            refs = OneCReferencesResponse(
                rubPerAccountingUnit = JsonPrimitive(100.5),
                accountingCurrency = "UE",
                brands = listOf(OneCReference(name = "Loro Piana"))
            )
        )

        assertEquals(100.5, updated.rubPerAccountingUnit, 0.0)
        assertEquals("UE", updated.oneCAccountingCurrency)
        assertTrue(updated.rubPerAccountingUnitFromOneC)
        assertEquals(listOf("Loro Piana"), updated.knownBrands)
    }

    @Test
    fun `missing 1c rate keeps manual fallback`() {
        val updated = OneCReferenceSettingsApplier.apply(
            current = AppSettings(rubPerAccountingUnit = 99.0, rubPerAccountingUnitFromOneC = false),
            refs = OneCReferencesResponse()
        )

        assertEquals(99.0, updated.rubPerAccountingUnit, 0.0)
        assertFalse(updated.rubPerAccountingUnitFromOneC)
    }

    @Test
    fun `zero or negative 1c rate does not overwrite manual fallback`() {
        val zero = OneCReferenceSettingsApplier.apply(
            current = AppSettings(rubPerAccountingUnit = 99.0, rubPerAccountingUnitFromOneC = false),
            refs = OneCReferencesResponse(rubPerAccountingUnit = JsonPrimitive(0.0))
        )
        val negative = OneCReferenceSettingsApplier.apply(
            current = AppSettings(rubPerAccountingUnit = 99.0, rubPerAccountingUnitFromOneC = false),
            refs = OneCReferencesResponse(rubPerAccountingUnit = JsonPrimitive(-1.0))
        )

        assertEquals(99.0, zero.rubPerAccountingUnit, 0.0)
        assertFalse(zero.rubPerAccountingUnitFromOneC)
        assertEquals(99.0, negative.rubPerAccountingUnit, 0.0)
        assertFalse(negative.rubPerAccountingUnitFromOneC)
    }

    @Test
    fun `numeric string rate is accepted but non numeric rate is ignored`() {
        val numericString = OneCReferenceSettingsApplier.apply(
            current = AppSettings(rubPerAccountingUnit = 99.0),
            refs = OneCReferencesResponse(rubPerAccountingUnit = JsonPrimitive("100,5"))
        )
        val badString = OneCReferenceSettingsApplier.apply(
            current = AppSettings(rubPerAccountingUnit = 99.0),
            refs = OneCReferencesResponse(rubPerAccountingUnit = JsonPrimitive("oops"))
        )

        assertEquals(100.5, numericString.rubPerAccountingUnit, 0.0)
        assertTrue(numericString.rubPerAccountingUnitFromOneC)
        assertEquals(99.0, badString.rubPerAccountingUnit, 0.0)
        assertFalse(badString.rubPerAccountingUnitFromOneC)
    }
}
