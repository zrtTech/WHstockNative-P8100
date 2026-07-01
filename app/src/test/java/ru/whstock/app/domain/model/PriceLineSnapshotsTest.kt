package ru.whstock.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceLineSnapshotsTest {
    @Test
    fun `rub prices are converted to accounting currency with fixed snapshot`() {
        val result = PriceLineSnapshots.fromRubAmounts(
            newRub = 4590.0,
            oldRub = 4500.0,
            settings = AppSettings(
                rubPerAccountingUnit = 100.0,
                oneCAccountingCurrency = "EUR"
            )
        ).getOrThrow()

        assertEquals("4590.00", result.rubNewFormatted)
        assertEquals("45.900000", result.ueNewFormatted)
        assertEquals("45.000000", result.ueOldFormatted)
        assertEquals("100.00000000", result.fxRateFormatted)
        assertEquals("EUR", result.docCurrency)
    }

    @Test
    fun `rub conversion fails when accounting rate is missing`() {
        val result = PriceLineSnapshots.fromRubAmounts(
            newRub = 4590.0,
            oldRub = 4500.0,
            settings = AppSettings(rubPerAccountingUnit = 0.0)
        )

        assertTrue(result.isFailure)
    }
}
