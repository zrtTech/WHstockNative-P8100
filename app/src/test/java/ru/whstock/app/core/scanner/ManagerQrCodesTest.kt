package ru.whstock.app.core.scanner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagerQrCodesTest {
    @Test
    fun `employee and manager qr formats are recognized case-insensitively`() {
        listOf("EMP:42", "emp_pin:token", "LOGIN:token", "manager:42", "WHMGR:key", "MANAGER_MODE")
            .forEach { assertTrue(it, ManagerQrCodes.isCandidate(it)) }
    }

    @Test
    fun `ordinary product codes are never treated as manager commands`() {
        listOf("LP001", "4600123456789", "1234", "A-42")
            .forEach { assertFalse(it, ManagerQrCodes.isCandidate(it)) }
    }

    @Test
    fun `manager mode command requires manual credential`() {
        assertTrue(ManagerQrCodes.isPromptOnly("manager_mode"))
        assertFalse(ManagerQrCodes.isPromptOnly("EMP:42"))
    }
}
