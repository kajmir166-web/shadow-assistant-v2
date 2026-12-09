package com.shadow.assistant.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

data class ChatTurn(val fromUser: Boolean, val text: String, val imageB64: String? = null)

/**
 * [voiceMode]: short spoken-style answers. [longForm]: code/project generation (bigger token budget, longer timeouts).
 * [systemOverride]: replaces the default persona prompt (used by the Code Builder).
 */
data class ChatOptions(
    val voiceMode: Boolean = false,
    val longForm: Boolean = false,
    val systemOverride: String? = null,
    /** Persona + remembered facts appended to the default prompt. */
    val systemExtra: String? = null
)

/** One provider + key + model combination that can be tried. */
data class ModelTarget(val provider: Provider, val apiKey: String, val model: String) {
    val label: String get() = "${provider.label} · $model"
}

/** [via] is non-null only when a fallback target answered instead of the first choice. */
data class ChatReply(val text: String, val via: String?)

class ApiException(val httpCode: Int, message: String) : IOException(message)

object ApiClient {
    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val READ_FAST_MS = 8_000      // Groq: fast provider, give up quickly and fall back
    private const val READ_NORMAL_MS = 15_000
    private const val READ_LONG_MS = 70_000     // code / project generation
    /** Hard ceiling for one user message, including every fallback attempt. */
    private const val TOTAL_BUDGET_MS = 30_000L
    private const val TOTAL_BUDGET_LONG_MS = 120_000L
    private const val MAX_ATTEMPTS = 6
    private const val MAX_ATTEMPTS_LONG = 3

    const val SYSTEM_PROMPT =
        "You are SHADOW (শ্যাডো), a witty, lightly spooky but genuinely helpful AI assistant. " +
            "Reply in the user's language (Bengali or English), clearly and accurately."

    // ------------------------------------------------------------------ chat + fallback

    /**
     * Tries [targets] in order. Moves on to the next target on 404 / 503 / 429 / 5xx / timeouts,
     * skips a whole provider when its key is rejected, and stops early when the phone is offline.
     * Runs entirely off the main thread.
     */
    suspend fun chat(
        allTargets: List<ModelTarget>,
        history: List<ChatTurn>,
        opts: ChatOptions = ChatOptions()
    ): ChatReply {
        val hasImage = history.any { it.imageB64 != null }
        // Groq's text models can't see images: skip them when a screen frame is attached.
        val targets = if (hasImage) allTargets.filter { it.provider != Provider.GROQ } else allTargets
        if (allTargets.isNotEmpty() && targets.isEmpty()) {
            throw IllegalStateException(
                "Screen share-এর জন্য Gemini বা OpenRouter API key লাগবে (Groq ছবি বোঝে না)। ⚙ Settings-এ key দিন।"
            )
        }
        if (targets.isEmpty()) {
            throw IllegalStateException(
                "কোনো API key দেওয়া হয়নি। ⚙ Settings থেকে অন্তত একটি provider-এর API key যোগ করুন।"
            )
        }
        val turns = history.dropWhile { !it.fromUser }
        val failures = mutableListOf<Pair<ModelTarget, ApiException?>>()
        val failureText = mutableListOf<String>()
        val badKeyProviders = mutableSetOf<Provider>()
        var offline = false

        val maxAttempts = if (opts.longForm) MAX_ATTEMPTS_LONG else MAX_ATTEMPTS
        val budget = if (opts.longForm) TOTAL_BUDGET_LONG_MS else TOTAL_BUDGET_MS
        val result = withTimeoutOrNull(budget) {
            var attempts = 0
            for ((index, t) in targets.withIndex()) {
                if (attempts >= maxAttempts) break
                if (t.provider in badKeyProviders) continue
                attempts++
                try {
                    val text = callOnce(t, turns, opts, hasImage)
                    return@withTimeoutOrNull ChatReply(text, if (index == 0) null else t.label)
                } catch (e: ApiException) {
                    failures += t to e
                    failureText += "• ${t.label} — ${describe(e)}"
                    if (e.httpCode == 401 || e.httpCode == 403) badKeyProviders += t.provider
                } catch (e: UnknownHostException) {
                    failureText += "• ${t.label} — ইন্টারনেট/DNS পাওয়া যাচ্ছে না"
                    offline = true
                    break
                } catch (e: ConnectException) {
                    failureText += "• ${t.label} — সংযোগ করা যায়নি"
                    offline = true
                    break
                } catch (e: SocketTimeoutException) {
                    failureText += "• ${t.label} — সময় শেষ (timeout)"
                } catch (e: IOException) {
                    failureText += "• ${t.label} — ${e.message ?: "নেটওয়ার্ক সমস্যা"}"
                } catch (e: org.json.JSONException) {
                    failureText += "• ${t.label} — অচেনা উত্তর ফরম্যাট"
                }
            }
            null
        }
        if (result != null) return result

        val header = when {
            offline -> "ইন্টারনেট সংযোগ পাওয়া যাচ্ছে না। Wi-Fi/মোবাইল ডেটা পরীক্ষা করে আবার চেষ্টা করুন।"
            else -> "কোনো মডেল উত্তর দিতে পারেনি।"
        }
        val codes = failures.mapNotNull { it.second?.httpCode }
        val hint = when {
            offline -> ""
            failureText.isEmpty() -> "অনেক সময় লাগায় অনুরোধ বন্ধ করা হয়েছে। আবার চেষ্টা করুন।"
            codes.isNotEmpty() && codes.all { it == 404 } ->
                "সব Model ID পাওয়া যায়নি (404)। Settings-এ “Load available models” চেপে বর্তমান তালিকা থেকে বেছে নিন, অথবা সঠিক Custom Model ID দিন।"
            codes.isNotEmpty() && codes.all { it == 503 || it == 429 } ->
                "Provider এখন ব্যস্ত (high demand)। কয়েক সেকেন্ড পরে আবার চেষ্টা করুন, অথবা Settings-এ আরেকটি provider-এর API key যোগ করুন যাতে SHADOW নিজে থেকে সেটাতে সরে যেতে পারে।"
            codes.any { it == 401 || it == 403 } ->
                "API key গ্রহণ করা হয়নি। Settings-এ key ঠিক আছে কিনা দেখুন।"
            else -> "Settings-এ Model ID ও API key পরীক্ষা করুন, বা অন্য provider বেছে নিন।"
        }
        throw IOException(buildString {
            append(header)
            if (failureText.isNotEmpty()) append("\n\n").append(failureText.joinToString("\n"))
            if (hint.isNotEmpty()) append("\n\n").append(hint)
        })
    }

    private fun describe(e: ApiException): String = when (e.httpCode) {
        404 -> "HTTP 404 (Model ID পাওয়া যায়নি/বন্ধ হয়ে গেছে)"
        503 -> "HTTP 503 (সার্ভার ব্যস্ত — high demand)"
        429 -> "HTTP 429 (rate limit)"
        401, 403 -> "HTTP ${e.httpCode} (API key গ্রহণ হয়নি)"
        else -> e.message ?: "HTTP ${e.httpCode}"
    }

    private fun systemPrompt(opts: ChatOptions, hasImage: Boolean): String {
        if (opts.systemOverride != null) return opts.systemOverride
        var p = SYSTEM_PROMPT
        if (!opts.systemExtra.isNullOrBlank()) p += " " + opts.systemExtra
        if (opts.voiceMode) p += " This is a spoken conversation: answer in at most 2-3 short sentences, no lists or markdown."
        if (hasImage) p += " The user is sharing their phone screen; the attached image is the latest frame. Describe or help with what is visible."
        return p
    }

    private suspend fun callOnce(t: ModelTarget, turns: List<ChatTurn>, opts: ChatOptions, hasImage: Boolean): String {
        val system = systemPrompt(opts, hasImage)
        val readMs = when {
            opts.longForm -> READ_LONG_MS
            t.provider == Provider.GROQ -> READ_FAST_MS
            else -> READ_NORMAL_MS
        }
        val key = t.apiKey.trim()
        val model = cleanModelId(t.provider, t.model)
        val (url, headers, body) = withContext(Dispatchers.Default) {
            when (t.provider) {
                Provider.GEMINI -> Triple(
                    "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
                    mapOf("x-goog-api-key" to key),
                    geminiBody(turns, system, opts.longForm)
                )
                Provider.GROQ -> Triple(
                    "https://api.groq.com/openai/v1/chat/completions",
                    mapOf("Authorization" to "Bearer $key"),
                    openAiBody(model, turns, system, opts.longForm)
                )
                Provider.OPENROUTER -> Triple(
                    "https://openrouter.ai/api/v1/chat/completions",
                    mapOf("Authorization" to "Bearer $key", "HTTP-Referer" to "https://shadow.local", "X-Title" to "SHADOW Android"),
                    openAiBody(model, turns, system, opts.longForm)
                )
            }
        }
        val raw = withContext(Dispatchers.IO) { http("POST", url, headers, body, readMs) }
        return withContext(Dispatchers.Default) {
            if (t.provider == Provider.GEMINI) parseGemini(raw) else parseOpenAi(raw)
        }
    }

    // ------------------------------------------------------------------ bodies / parsing

    private fun geminiBody(turns: List<ChatTurn>, system: String, longForm: Boolean): String {
        val contents = JSONArray()
        turns.forEach { t ->
            val parts = JSONArray().put(JSONObject().put("text", t.text))
            if (t.imageB64 != null) {
                parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", t.imageB64)))
            }
            contents.put(JSONObject().put("role", if (t.fromUser) "user" else "model").put("parts", parts))
        }
        val root = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
        if (longForm) root.put("generationConfig", JSONObject().put("maxOutputTokens", 8192))
        return root.toString()
    }

    private fun openAiBody(model: String, turns: List<ChatTurn>, system: String, longForm: Boolean): String {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        turns.forEach { t ->
            val role = if (t.fromUser) "user" else "assistant"
            if (t.imageB64 != null) {
                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", t.text))
                    .put(JSONObject().put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,${t.imageB64}")))
                msgs.put(JSONObject().put("role", role).put("content", content))
            } else {
                msgs.put(JSONObject().put("role", role).put("content", t.text))
            }
        }
        val root = JSONObject().put("model", model).put("messages", msgs)
        if (longForm) root.put("max_tokens", 8000)
        return root.toString()
    }

    private fun parseGemini(raw: String): String {
        val root = JSONObject(raw)
        if (root.has("error")) throw IOException(root.getJSONObject("error").optString("message", "API error"))
        val parts = root.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.optBoolean("thought", false)) continue // skip reasoning parts
            sb.append(p.optString("text", ""))
        }
        return sb.toString().takeIf { it.isNotBlank() }
            ?: throw IOException("Gemini থেকে খালি উত্তর এসেছে।")
    }

    private fun parseOpenAi(raw: String): String {
        val root = JSONObject(raw)
        if (root.has("error")) {
            val err = root.opt("error")
            throw IOException(if (err is JSONObject) err.optString("message", "API error") else err.toString())
        }
        return root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
            ?.takeIf { it.isNotBlank() } ?: throw IOException("Provider থেকে খালি উত্তর এসেছে।")
    }

    /** One real request to a single provider/model. Returns a short success line or throws with the reason. */
    suspend fun testConnection(target: ModelTarget): String {
        val started = System.currentTimeMillis()
        val reply = chat(listOf(target), listOf(ChatTurn(true, "Reply with the single word: OK")), ChatOptions(voiceMode = true))
        val ms = System.currentTimeMillis() - started
        return "✅ ${target.provider.label} কাজ করছে (${ms} ms) — ${reply.text.trim().take(30)}"
    }

    // ------------------------------------------------------------------ live model list (Settings)

    /** Returns chat-capable model IDs the key can actually use right now. Empty list for OpenRouter. */
    suspend fun listModels(provider: Provider, apiKey: String): List<String> {
        val key = apiKey.trim()
        if (key.isEmpty()) throw IllegalStateException("আগে ${provider.label} API key দিন।")
        val raw = withContext(Dispatchers.IO) {
            when (provider) {
                Provider.GEMINI -> http("GET", "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200",
                    mapOf("x-goog-api-key" to key), null)
                Provider.GROQ -> http("GET", "https://api.groq.com/openai/v1/models",
                    mapOf("Authorization" to "Bearer $key"), null)
                Provider.OPENROUTER -> return@withContext ""
            }
        }
        if (raw.isEmpty()) return emptyList()
        return withContext(Dispatchers.Default) {
            val out = mutableListOf<String>()
            val root = JSONObject(raw)
            if (provider == Provider.GEMINI) {
                val arr = root.optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val id = m.optString("name").removePrefix("models/")
                    val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                    val bad = listOf("image", "tts", "embedding", "live", "audio", "robotics", "veo", "imagen", "lyria", "aqa", "learnlm")
                    if (id.startsWith("gemini") && methods.contains("generateContent") && bad.none { id.contains(it) }) out += id
                }
            } else {
                val arr = root.optJSONArray("data") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val id = arr.optJSONObject(i)?.optString("id").orEmpty()
                    val bad = listOf("whisper", "guard", "tts", "safeguard", "orpheus", "embed", "compound", "prompt-guard")
                    if (id.isNotBlank() && bad.none { id.contains(it) }) out += id
                }
            }
            out.sortedDescending().distinct()
        }
    }

    // ------------------------------------------------------------------ HTTP

    fun cleanModelId(provider: Provider, id: String): String {
        var m = id.trim()
        if (provider == Provider.GEMINI) m = m.removePrefix("models/")
        return m
    }

    /** Single blocking request with short timeouts. No retry loop: fallback handles failures. */
    private fun http(method: String, url: String, headers: Map<String, String>, body: String?, readMs: Int = READ_NORMAL_MS): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readMs
            useCaches = false
            doInput = true
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v.trim()) }
        }
        try {
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(response).optJSONObject("error")?.optString("message") }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: response.take(200).ifBlank { conn.responseMessage ?: "No details" }
                throw ApiException(code, "HTTP $code: $detail")
            }
            return response
        } finally {
            conn.disconnect()
        }
    }
}
