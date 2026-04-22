package ru.whstock.app.core.common

import android.os.SystemClock
import android.view.View
import java.util.WeakHashMap

private object ClickDebounceStore {
    private val lastClickAt = WeakHashMap<View, Long>()

    fun canClick(view: View, intervalMs: Long): Boolean {
        val now = SystemClock.elapsedRealtime()
        val last = lastClickAt[view] ?: 0L
        if (now - last < intervalMs) return false
        lastClickAt[view] = now
        return true
    }
}

fun View.setSafeOnClickListener(
    intervalMs: Long = 500L,
    onClick: (View) -> Unit
) {
    setOnClickListener { view ->
        if (!ClickDebounceStore.canClick(view, intervalMs)) return@setOnClickListener
        onClick(view)
    }
}
