package ru.whstock.app.data.repo

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.whstock.app.domain.model.PendingProductEdit
import ru.whstock.app.domain.model.Product

class PendingEditStorageKeyTest {
    @Test
    fun `characteristics of same article use different queue keys`() {
        val first = edit("char-light")
        val second = edit("char-dark")

        assertNotEquals(pendingEditStorageKey(first), pendingEditStorageKey(second))
        assertTrue(pendingEditStorageKey(first).startsWith("LP001|"))
    }

    private fun edit(characteristic: String) = PendingProductEdit(
        articul = "LP001",
        baseline = Product(articul = "LP001", selectedCharacteristicUid = characteristic),
        current = Product(articul = "LP001", selectedCharacteristicUid = characteristic)
    )
}
