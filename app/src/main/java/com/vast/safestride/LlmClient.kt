package com.vast.safestride

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gemini API client supporting text, images
 * and conversation history.
 * Call from a background thread.
 */
class LlmClient(
    private val apiKey: String,
    private val model: String
) {
    fun available() = apiKey.isNotBlank()

    fun chat(
        system: String,
        history: List<Pair<String, String>>,
        userText: String,
        jpegBase64: String?
    ): String {

        val contents = JSONArray()

        // Previous conversation
        for ((u, a) in history) {

            contents.put(
                JSONObject()
                    .put("role", "user")
                    .put(
                        "parts",
                        JSONArray().put(
                            JSONObject().put("text", u)
                        )
                    )
            )

            contents.put(
                JSONObject()
                    .put("role", "model")
                    .put(
                        "parts",
                        JSONArray().put(
                            JSONObject().put("text", a)
                        )
                    )
            )
        }

        val parts = JSONArray()

        // Add camera image
        if (!jpegBase64.isNullOrBlank()) {
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", jpegBase64)
                )
            )
        }

        // Add user's question
        parts.put(
            JSONObject().put("text", userText)
        )

        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", parts)
        )

        val body = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put("text", system)
                    )
                )
            )
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.3)
                    .put("maxOutputTokens", 512)
            )

        val modelName = model.removePrefix("models/")

        val endpoint =
            "https://generativelanguage.googleapis.com/" +
                    "v1beta/models/$modelName:generateContent"

        val conn = URL(endpoint)
            .openConnection() as HttpURLConnection

        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10000
            conn.readTimeout = 30000
            conn.doOutput = true

            conn.setRequestProperty(
                "Content-Type",
                "application/json"
            )

            conn.setRequestProperty(
                "x-goog-api-key",
                apiKey
            )

            conn.outputStream.use {
                it.write(
                    body.toString().toByteArray(Charsets.UTF_8)
                )
            }

            val code = conn.responseCode

            val stream = if (code in 200..299) {
                conn.inputStream
            } else {
                conn.errorStream
            }

            val text = stream?.bufferedReader()?.use {
                it.readText()
            } ?: ""

            if (code !in 200..299) {
                throw IOException("Gemini HTTP $code: $text")
            }

            val candidates = JSONObject(text)
                .optJSONArray("candidates")
                ?: throw IOException("No Gemini response")

            if (candidates.length() == 0) {
                throw IOException("No response generated")
            }

            val responseParts = candidates
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")

            val answer = (0 until responseParts.length())
                .map {
                    responseParts.getJSONObject(it)
                }
                .filter {
                    !it.optBoolean("thought", false)
                }
                .map {
                    it.optString("text", "")
                }
                .joinToString(" ")
                .trim()

            if (answer.isBlank()) {
                throw IOException("Empty Gemini response")
            }

            return answer

        } finally {
            conn.disconnect()
        }
    }
}