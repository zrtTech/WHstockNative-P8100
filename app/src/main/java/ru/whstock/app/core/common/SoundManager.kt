package ru.whstock.app.core.common

import android.media.ToneGenerator
import android.media.AudioManager

object SoundManager {
    private var toneGenerator: ToneGenerator? = null

    fun playBeep() {
        try {
            if (toneGenerator == null) {
                toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            }
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
        } catch (_: Exception) {
            // Silently ignore if audio is unavailable
        }
    }

    fun release() {
        toneGenerator?.release()
        toneGenerator = null
    }
}
