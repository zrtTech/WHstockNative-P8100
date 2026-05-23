package ru.whstock.app.domain.model

import java.util.Locale

/**
 * Snapshots for a PRICE document line: UI in RUB, payload to 1С in accounting units (У.Е.) with fixed FX.
 * [AppSettings.rubPerAccountingUnit] = RUB per 1 accounting unit (must be > 0).
 */
data class PriceLineSnapshots(
    val rubNewFormatted: String,
    val rubOldFormatted: String,
    val ueNewFormatted: String,
    val ueOldFormatted: String,
    val fxRateFormatted: String,
    val docCurrency: String
) {
    companion object {
        fun fromUeAmounts(newUe: Double, oldUe: Double, settings: AppSettings): PriceLineSnapshots {
            val rate = settings.rubPerAccountingUnit
            val newRub = newUe * rate
            val oldRub = oldUe * rate
            val docCurrency = settings.oneCAccountingCurrency.ifBlank { "UE" }
            return PriceLineSnapshots(
                rubNewFormatted = String.format(Locale.US, "%.2f", newRub),
                rubOldFormatted = String.format(Locale.US, "%.2f", oldRub),
                ueNewFormatted = String.format(Locale.US, "%.6f", newUe),
                ueOldFormatted = String.format(Locale.US, "%.6f", oldUe),
                fxRateFormatted = String.format(Locale.US, "%.8f", rate),
                docCurrency = docCurrency
            )
        }

        fun fromRubAmounts(newRub: Double, oldRub: Double, settings: AppSettings): Result<PriceLineSnapshots> {
            val rate = settings.rubPerAccountingUnit
            if (rate <= 0.0) {
                return Result.failure(IllegalStateException("Курс руб./ед.учёта не задан или ≤ 0 (настройки 1С)"))
            }
            val docCurrency = settings.oneCAccountingCurrency.trim().ifBlank { "UE" }
            val ueNew = newRub / rate
            val ueOld = oldRub / rate
            return Result.success(
                PriceLineSnapshots(
                    rubNewFormatted = String.format(Locale.US, "%.2f", newRub),
                    rubOldFormatted = String.format(Locale.US, "%.2f", oldRub),
                    ueNewFormatted = String.format(Locale.US, "%.6f", ueNew),
                    ueOldFormatted = String.format(Locale.US, "%.6f", ueOld),
                    fxRateFormatted = String.format(Locale.US, "%.8f", rate),
                    docCurrency = docCurrency
                )
            )
        }
    }
}
