package ru.whstock.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Test

class WarehouseNamesTest {
    @Test
    fun `fixed warehouses keep business order regardless of input order`() {
        val normalized = WarehouseNames.normalizeList(
            listOf("розница", "Склад", "магазин")
        )

        assertEquals(listOf("Магазин", "Склад", "Розница"), normalized)
    }

    @Test
    fun `unknown warehouses follow fixed warehouses without changing their order`() {
        val normalized = WarehouseNames.normalizeList(
            listOf("Резерв", "розница", "магазин", "склад", "Аутлет")
        )

        assertEquals(
            listOf("Магазин", "Склад", "Розница", "Аутлет", "Резерв"),
            normalized
        )
    }
}
