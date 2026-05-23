package ru.whstock.app.data.repo

import ru.whstock.app.data.api.OneCReferencesResponse
import ru.whstock.app.domain.model.AppSettings

object OneCReferenceSettingsApplier {
    fun apply(current: AppSettings, refs: OneCReferencesResponse): AppSettings {
        var updated = current

        if (updated.oneCOrganization.isBlank() && refs.organizations.isNotEmpty()) {
            updated = updated.copy(oneCOrganization = refs.organizations.first().name)
        }

        if (updated.oneCDefaultUom == "м" || updated.oneCDefaultUom.isBlank()) {
            val meter = refs.unitsOfMeasure.firstOrNull {
                it.name.equals("м", ignoreCase = true) ||
                    it.name.equals("метр", ignoreCase = true) ||
                    it.code.equals("м", ignoreCase = true)
            }
            if (meter != null) updated = updated.copy(oneCDefaultUom = meter.name)
        }

        val brands = refs.brands
            .map { it.name.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
        if (brands.isNotEmpty()) updated = updated.copy(knownBrands = brands)

        val accountingCurrency = refs.accountingCurrency.trim()
        if (accountingCurrency.isNotBlank()) {
            updated = updated.copy(oneCAccountingCurrency = accountingCurrency)
        }

        val rate = refs.rubPerAccountingUnitValue()
        if (rate > 0.0) {
            updated = updated.copy(
                rubPerAccountingUnit = rate,
                rubPerAccountingUnitFromOneC = true
            )
        }

        return updated
    }
}
