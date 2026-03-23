package ru.whstock.app.core.common

import java.security.MessageDigest

object PasswordHasher {
    fun sha256Hex(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
