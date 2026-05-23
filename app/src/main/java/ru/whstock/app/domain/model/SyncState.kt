package ru.whstock.app.domain.model

enum class SyncState {
    NONE,
    PENDING,
    /** Middleware accepted the document into its own queue, but no 1C Ref is known yet. */
    QUEUED_ON_SERVER,
    SENT,
    ERROR
}
