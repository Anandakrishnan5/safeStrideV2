package com.vast.safestride

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** The single speaking channel. HIGH priority flushes whatever is being said, so obstacle warnings interrupt everything. */
class VoiceOutput(context: Context, private val onReady: () -> Unit) : TextToSpeech.OnInitListener {

    enum class Priority { HIGH, NORMAL }

    private val tts = TextToSpeech(context, this)
    @Volatile private var ready = false

    /** True while the microphone is listening, so the app never speaks over (or into) the user's question. */
    @Volatile var muted = false

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale.getDefault()
            ready = true
            onReady()
        }
    }

    fun speak(text: String, priority: Priority = Priority.NORMAL) {
        if (!ready || muted) return
        when (priority) {
            Priority.HIGH -> tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hi-${System.nanoTime()}")
            Priority.NORMAL -> tts.speak(text, TextToSpeech.QUEUE_ADD, null, "n-${System.nanoTime()}")
        }
    }

    fun stop() { if (ready) tts.stop() }

    fun shutdown() { tts.stop(); tts.shutdown() }
}
