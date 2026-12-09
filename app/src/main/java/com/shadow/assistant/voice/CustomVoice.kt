package com.shadow.assistant.voice

import android.net.Uri
import com.shadow.assistant.data.CustomVoiceConfig
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cloud text-to-speech using an ElevenLabs-compatible API (Voice API Key + Voice ID).
 * Blocking: call from a background thread only.
 */
object CustomVoice {
    private const val CONNECT_MS = 6_000
    private const val READ_MS = 15_000
    private const val MAX_CHARS = 1_200

    /** Returns MP3 bytes. Throws [IOException] with a readable message on any failure. */
    fun synthesize(cfg: CustomVoiceConfig, text: String): ByteArray {
        val url = URL("https://api.elevenlabs.io/v1/text-to-speech/${Uri.encode(cfg.voiceId)}?output_format=mp3_44100_64")
        val body = JSONObject().put("text", text.take(MAX_CHARS)).put("model_id", cfg.model).toString().toByteArray(Charsets.UTF_8)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_MS
            readTimeout = READ_MS
            doOutput = true
            setRequestProperty("xi-api-key", cfg.apiKey.trim())
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "audio/mpeg")
            setFixedLengthStreamingMode(body.size)
        }
        try {
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val detail = runCatching {
                    val d = JSONObject(err).opt("detail")
                    if (d is JSONObject) d.optString("message") else d?.toString()
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: err.take(120)
                throw IOException(
                    when (code) {
                        401 -> "Voice API key গ্রহণ হয়নি (401)"
                        404 -> "Voice ID পাওয়া যায়নি (404)"
                        429 -> "Voice API limit/rate limit (429)"
                        else -> "Voice API HTTP $code $detail"
                    }
                )
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) throw IOException("Voice API খালি অডিও দিয়েছে")
            return bytes
        } finally {
            conn.disconnect()
        }
    }
}
