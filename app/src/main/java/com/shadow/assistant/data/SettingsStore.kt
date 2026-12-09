package com.shadow.assistant.data

import android.content.Context

enum class Provider(val label: String) {
    GEMINI("Gemini"),
    GROQ("Groq"),
    OPENROUTER("OpenRouter")
}

/**
 * Current model presets (checked against provider docs in Dec 2026) and the retired IDs that must never
 * be sent again. Model catalogs change often, so Settings also lets you type any custom ID and
 * "Load available models" asks the provider which IDs your key can use right now.
 */
object ModelCatalog {
    val presets: Map<Provider, List<String>> = mapOf(
        Provider.GEMINI to listOf("gemini-3.6-flash", "gemini-3.7-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite"),
        Provider.GROQ to listOf("openai/gpt-oss-20b", "openai/gpt-oss-120b", "qwen/qwen3.6-27b"),
        Provider.OPENROUTER to listOf("openrouter/free", "google/gemini-3.6-flash", "openai/gpt-oss-120b")
    )

    fun default(p: Provider): String = presets.getValue(p).first()

    /** Deprecated / shut-down IDs from older SHADOW versions. Saved values matching these are replaced once. */
    private val retired = setOf(
        "gemini-2.0-flash", "gemini-2.0-flash-001", "gemini-2.0-flash-lite", "gemini-2.0-flash-lite-001",
        "gemini-1.5-flash", "gemini-1.5-pro",
        "llama-3.1-8b-instant", "llama-3.3-70b-versatile", "qwen/qwen3-32b",
        "meta-llama/llama-4-scout-17b-16e-instruct",
        "google/gemini-2.0-flash-001", "google/gemini-2.0-flash-exp:free"
    )

    fun isRetired(id: String): Boolean = id.trim().removePrefix("models/") in retired
}

/** Settings for the optional cloud voice (ElevenLabs-compatible text-to-speech API). */
data class CustomVoiceConfig(val apiKey: String, val voiceId: String, val model: String)

/** Plain private SharedPreferences (not encrypted). Keys never leave the device except to the chosen API. */
class SettingsStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("shadow_prefs", Context.MODE_PRIVATE)

    init {
        // One-time cleanup: replace saved model IDs that no longer exist (the cause of HTTP 404).
        if (!prefs.getBoolean("models_migrated_v2", false)) {
            val edit = prefs.edit()
            Provider.values().forEach { p ->
                val saved = prefs.getString("model_${p.name}", null)
                if (saved != null && ModelCatalog.isRetired(saved)) edit.putString("model_${p.name}", ModelCatalog.default(p))
            }
            edit.putBoolean("models_migrated_v2", true).apply()
        }
        // One-time: encrypt API keys that older versions stored as plain text.
        if (!prefs.getBoolean("keys_encrypted_v1", false)) {
            val edit = prefs.edit()
            (Provider.values().map { "key_${it.name}" } + "voice_key").forEach { k ->
                val v = prefs.getString(k, "") ?: ""
                if (v.isNotEmpty() && !SecureStore.isEncrypted(v)) edit.putString(k, SecureStore.encrypt(v))
            }
            edit.putBoolean("keys_encrypted_v1", true).apply()
        }
    }

    /** API keys are stored encrypted with a Keystore-backed AES key (see [SecureStore]). */
    fun getKey(provider: Provider): String =
        SecureStore.decrypt(prefs.getString("key_${provider.name}", "") ?: "")

    fun setKey(provider: Provider, value: String) {
        prefs.edit().putString("key_${provider.name}", SecureStore.encrypt(value.trim())).apply()
    }

    fun getModel(provider: Provider): String =
        prefs.getString("model_${provider.name}", null)?.trim().orEmpty()
            .ifBlank { ModelCatalog.default(provider) }

    fun setModel(provider: Provider, value: String) {
        val clean = value.trim().let { if (provider == Provider.GEMINI) it.removePrefix("models/") else it }
        if (clean.isNotEmpty()) prefs.edit().putString("model_${provider.name}", clean).apply()
    }

    var activeProvider: Provider
        get() = runCatching { Provider.valueOf(prefs.getString("provider", "GEMINI") ?: "GEMINI") }
            .getOrDefault(Provider.GEMINI)
        set(value) { prefs.edit().putString("provider", value.name).apply() }

    /** Try the next model/provider automatically on HTTP 404 / 503 / 429 / timeouts. */
    var autoFallback: Boolean
        get() = prefs.getBoolean("auto_fallback", true)
        set(value) { prefs.edit().putBoolean("auto_fallback", value).apply() }

    /** If true, SHADOW taps WhatsApp's Send button via Accessibility. Default: only prepare the message. */
    var autoSend: Boolean
        get() = prefs.getBoolean("auto_send", false)
        set(value) { prefs.edit().putBoolean("auto_send", value).apply() }

    /** "bn-BD" or "en-US" */
    var speechLang: String
        get() = prefs.getString("speech_lang", "bn-BD") ?: "bn-BD"
        set(value) { prefs.edit().putString("speech_lang", value).apply() }

    /** Read replies aloud automatically when the question came in by voice (mic / Live / wake word). */
    var autoSpeakVoice: Boolean
        get() = prefs.getBoolean("auto_speak_voice", true)
        set(value) { prefs.edit().putBoolean("auto_speak_voice", value).apply() }

    // ----- personalization / voice tuning / memory -----
    var assistantName: String
        get() = prefs.getString("assistant_name", "") ?: ""
        set(value) { prefs.edit().putString("assistant_name", value.trim().take(30)).apply() }
    var personality: String
        get() = prefs.getString("personality", "") ?: ""
        set(value) { prefs.edit().putString("personality", value.trim().take(400)).apply() }
    var memoryEnabled: Boolean
        get() = prefs.getBoolean("memory_enabled", true)
        set(value) { prefs.edit().putBoolean("memory_enabled", value).apply() }
    /** Device TTS speed (0.5 - 1.5) and pitch (0.5 - 1.5). */
    var ttsRate: Float
        get() = prefs.getFloat("tts_rate", 0.95f)
        set(value) { prefs.edit().putFloat("tts_rate", value.coerceIn(0.5f, 1.5f)).apply() }
    var ttsPitch: Float
        get() = prefs.getFloat("tts_pitch", 0.9f)
        set(value) { prefs.edit().putFloat("tts_pitch", value.coerceIn(0.5f, 1.5f)).apply() }

    /** Prefer Groq (fastest) first when it has a key; other providers stay as fallbacks. */
    var preferFast: Boolean
        get() = prefs.getBoolean("prefer_fast", true)
        set(value) { prefs.edit().putBoolean("prefer_fast", value).apply() }

    // ----- custom voice -----
    var voiceEnabled: Boolean
        get() = prefs.getBoolean("voice_enabled", false)
        set(value) { prefs.edit().putBoolean("voice_enabled", value).apply() }
    var voiceKey: String
        get() = SecureStore.decrypt(prefs.getString("voice_key", "") ?: "")
        set(value) { prefs.edit().putString("voice_key", SecureStore.encrypt(value.trim())).apply() }
    var voiceId: String
        get() = prefs.getString("voice_id", "") ?: ""
        set(value) { prefs.edit().putString("voice_id", value.trim()).apply() }
    var voiceModel: String
        get() = prefs.getString("voice_model", "") ?: ""
        set(value) { prefs.edit().putString("voice_model", value.trim()).apply() }

    /** Null (= use the device voice) unless the custom voice is switched on AND both key and ID are filled in. */
    fun customVoice(): CustomVoiceConfig? =
        if (voiceEnabled && voiceKey.isNotBlank() && voiceId.isNotBlank())
            CustomVoiceConfig(voiceKey, voiceId, voiceModel.ifBlank { "eleven_multilingual_v2" })
        else null

    /** Background "Shadow / শ্যাডো" wake-word listening (foreground service). */
    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean("wake_word", false)
        set(value) { prefs.edit().putBoolean("wake_word", value).apply() }

    /**
     * Ordered list to try. With "fast" on and a Groq key, Groq goes first (short timeouts) and Gemini/OpenRouter
     * follow; otherwise the selected provider leads. Only providers that have a key are included.
     */
    fun buildTargets(): List<ModelTarget> {
        val active = activeProvider
        val base = listOf(active) + Provider.values().filter { it != active }
        val order = if (autoFallback && preferFast && getKey(Provider.GROQ).isNotBlank())
            listOf(Provider.GROQ) + base.filter { it != Provider.GROQ } else base
        val lead = order.first()
        val out = mutableListOf<ModelTarget>()
        for (p in order) {
            val key = getKey(p).trim()
            if (key.isEmpty()) continue
            val chosen = getModel(p)
            val models = if (!autoFallback) {
                if (p == active) listOf(chosen) else emptyList()
            } else {
                val extra = ModelCatalog.presets.getValue(p).filter { it != chosen }
                listOf(chosen) + extra.take(if (p == lead && p != Provider.GROQ) 2 else 1)
            }
            models.distinct().forEach { out += ModelTarget(p, key, it) }
        }
        return out
    }
}
