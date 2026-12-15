package com.example.automation

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class RobotVoiceEngine(context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    private var isReady = false
    private var pendingUtterance: String? = null
    private var lastSpokenText = ""
    private var lastSpokenTimeMs = 0L

    @Volatile
    var isVoiceEnabled: Boolean = true

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            isReady = false
            return
        }
        val engine = tts ?: return
        val frResult = engine.setLanguage(Locale.FRENCH)
        if (frResult == TextToSpeech.LANG_MISSING_DATA || frResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.getDefault())
        }
        engine.setSpeechRate(1.02f)
        engine.setPitch(1.0f)
        isReady = true

        pendingUtterance?.let { queued ->
            pendingUtterance = null
            speakInternal(queued, forceQueueFlush = true)
        }
    }

    fun speak(
        text: String,
        dedupWindowMs: Long = 2600L,
        flushCurrent: Boolean = true
    ) {
        if (!isVoiceEnabled || text.isBlank()) return
        val now = System.currentTimeMillis()
        if (text == lastSpokenText && (now - lastSpokenTimeMs) < dedupWindowMs) {
            return
        }
        lastSpokenText = text
        lastSpokenTimeMs = now
        RobotStateStore.setLastVoiceAnnouncement(text)

        if (!isReady) {
            pendingUtterance = text
            return
        }
        speakInternal(text, flushCurrent)
    }

    private fun speakInternal(text: String, forceQueueFlush: Boolean) {
        val queueMode = if (forceQueueFlush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        runCatching {
            tts?.speak(text, queueMode, null, "clickbot_${System.currentTimeMillis()}")
        }
    }

    fun isSpeaking(): Boolean {
        return runCatching { tts?.isSpeaking == true }.getOrDefault(false)
    }

    fun stopSpeaking() {
        pendingUtterance = null
        runCatching { tts?.stop() }
    }

    fun shutdown() {
        stopSpeaking()
        runCatching { tts?.shutdown() }
        tts = null
        isReady = false
    }
}
