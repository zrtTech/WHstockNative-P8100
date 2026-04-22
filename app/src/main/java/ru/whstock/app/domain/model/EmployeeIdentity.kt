package ru.whstock.app.domain.model

data class EmployeeIdentity(
    val id: String,
    val name: String,
    val pinHash: String,
    val qrToken: String = "",
    val active: Boolean = true
)

data class EmployeeSession(
    val employeeId: String,
    val employeeName: String,
    val expiresAt: Long
)
