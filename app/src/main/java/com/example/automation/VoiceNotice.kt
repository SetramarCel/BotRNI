package com.example.automation

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceNotice(context: Context) {
    companion object {
        const val NOTICE_TEXT = "Il est interdit de vendre cet APK, car le partager endommage le bot."
        const val REPEAT_INTERVAL_MS = 180_000L
    }

    @Volatile private var ready = false
    @Volatile private var lastSpokenMs = 0L

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            runCatching {
                val res = tts.setLanguage(Locale.FRENCH)
                ready = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
    }

    fun speakIfDue(enabled: Boolean, force: Boolean = false) {
        if (!enabled || !ready) return
        val now = System.currentTimeMillis()
        if (!force && (now - lastSpokenMs) < REPEAT_INTERVAL_MS) return
        lastSpokenMs = now
        val mode = if (force) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        runCatching { tts.speak(NOTICE_TEXT, mode, null, "asabyrnimada_notice") }
    }

    fun shutdown() {
        runCatching {
            tts.stop()
            tts.shutdown()
        }
    }
}
