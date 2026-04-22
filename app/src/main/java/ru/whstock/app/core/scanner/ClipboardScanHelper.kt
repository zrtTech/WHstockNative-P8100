package ru.whstock.app.core.scanner

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build

object ClipboardScanHelper {
    /** Plain text from primary clip, or null if unavailable / not text. */
    fun readPlainText(context: Context): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        if (Build.VERSION.SDK_INT >= 29 && !cm.hasPrimaryClip()) return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        val desc = clip.description
        if (desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)) {
            return clip.getItemAt(0).text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        }
        return clip.getItemAt(0).coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotBlank() }
    }
}
