package ru.whstock.app.core.scanner

object ManagerQrCodes {
    private val credentialPrefixes = listOf("EMP:", "EMP_PIN:", "LOGIN:", "MANAGER:", "WHMGR:")

    fun isCandidate(raw: String): Boolean {
        val value = raw.trim().uppercase()
        return value == "MANAGER_MODE" || credentialPrefixes.any(value::startsWith)
    }

    fun isPromptOnly(raw: String): Boolean = raw.trim().equals("MANAGER_MODE", ignoreCase = true)
}
