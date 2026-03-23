package ru.whstock.app.core.scanner

interface ScanConsumer {
    fun onScan(code: String)
}
