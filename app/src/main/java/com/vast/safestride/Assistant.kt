package com.vast.safestride

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream

/**
 * The free-talking assistant. Anything the rule-based commands do not understand ("what colour is this door?",
 * "read that sign", "I am nervous about the meeting", "tell me a joke") is answered by the language model.
 * It is given live sensor data (objects, distances, location, map) and, when the question is visual, one camera photo.
 * It is NOT in the safety loop: obstacle alerts and vibration never wait for it.
 */
class Assistant(
    private val llm: LlmClient,
    private val frame: () -> Bitmap?,
    private val context: () -> String
) {
    private val history = ArrayList<Pair<String, String>>()      // (user, assistant), only touched on the worker thread
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var busy = false

    fun ask(text: String, onReply: (String) -> Unit) {
        if (!llm.available()) { onReply("The assistant is not set up yet. Add your A P I key to local properties."); return }
        if (busy) { onReply("One moment, I am still thinking about your last question."); return }
        busy = true
        Thread {
            val reply = try {
                val photo = if (AssistantContext.needsVision(text)) frame()?.let { toJpegBase64(it) } else null
                val answer = llm.chat(AssistantContext.SYSTEM, history.takeLast(6), "${context()}\n\nThe user says: $text", photo)
                history.add(text to answer); answer.ifBlank { "Sorry, I have nothing to say to that." }
            } catch (e: Exception) {
                Log.w("Assistant", "LLM call failed", e)
                "I could not reach the assistant. Please check your internet connection."
            } finally { busy = false }
            main.post { onReply(reply) }
        }.start()
    }

    private fun toJpegBase64(src: Bitmap): String {
        val scale = 640f / maxOf(src.width, src.height)
        val b = if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true) else src
        val out = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 70, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
