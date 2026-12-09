package com.shadow.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.shadow.assistant.data.SettingsStore
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Speaks replies. Uses the custom cloud voice (Voice API Key + Voice ID) when enabled and configured, and falls
 * back automatically to the built-in Android TTS (female-leaning persona) if that call fails or is empty.
 * Reports which message id is speaking. All blocking work runs on background threads.
 */
class TtsManager(
    private val context: Context,
    private val settings: SettingsStore,
    private val onCloudError: (String) -> Unit = {},
    private val onSpeakingChanged: (Long?) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private val pool = Executors.newCachedThreadPool()
    private val lock = Any()
    private var lastVoiceLang: String? = null

    /** Bumped by every speak()/stop(); stale background work compares and drops itself. */
    private val generation = AtomicInteger(0)
    @Volatile private var player: MediaPlayer? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            val engine = tts
            if (ready && engine != null) {
                engine.setPitch(0.9f)
                engine.setSpeechRate(0.95f)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = notify(utteranceId?.toLongOrNull())
                    override fun onDone(utteranceId: String?) = notify(null)
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) = notify(null)
                    override fun onStop(utteranceId: String?, interrupted: Boolean) = notify(null)
                })
            }
        }
    }

    /** True from the first audio until the utterance ends or is stopped (any engine). */
    @Volatile var isSpeaking = false
        private set

    private fun notify(id: Long?) {
        isSpeaking = id != null
        main.post { onSpeakingChanged(id) }
    }

    /** Starts speech in the background; [onFailed] runs on the main thread if nothing could be spoken. */
    fun speak(id: Long, rawText: String, onFailed: () -> Unit) {
        val g = generation.incrementAndGet()
        releasePlayer()
        pool.execute {
            val text = clean(rawText)
            if (text.isBlank()) { main.post(onFailed); return@execute }
            if (g != generation.get()) return@execute

            val cfg = settings.customVoice()
            if (cfg != null) {
                val ok = try {
                    speakCloud(id, text, cfg, g)
                } catch (e: Exception) {
                    main.post { onCloudError(e.message ?: "Custom voice failed") }
                    false
                }
                if (ok) return@execute
                if (g != generation.get()) return@execute
            }
            if (!speakDevice(id, text, g)) main.post(onFailed)
        }
    }

    private fun speakCloud(id: Long, text: String, cfg: com.shadow.assistant.data.CustomVoiceConfig, g: Int): Boolean {
        val bytes = CustomVoice.synthesize(cfg, text)
        if (g != generation.get()) return true // superseded: nothing more to do
        val file = File(context.cacheDir, "shadow_voice_${id}_$g.mp3")
        file.writeBytes(bytes)
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA).build()
            )
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener { m ->
                runCatching { m.release() }
                if (player === m) player = null
                file.delete()
                notify(null)
            }
            mp.setOnErrorListener { m, _, _ ->
                runCatching { m.release() }
                if (player === m) player = null
                file.delete()
                notify(null)
                true
            }
            mp.prepare()
            if (g != generation.get()) { mp.release(); file.delete(); return true }
            player = mp
            mp.start()
            notify(id)
            return true
        } catch (e: Exception) {
            runCatching { mp.release() }
            file.delete()
            throw e
        }
    }

    private fun speakDevice(id: Long, text: String, g: Int): Boolean = synchronized(lock) {
        val engine = tts ?: return false
        if (!ready || g != generation.get()) return ready
        val bengali = text.any { it in '\u0980'..'\u09FF' }
        val locale = if (bengali) Locale("bn", "BD") else Locale.US
        val r = engine.setLanguage(locale)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) return false
        if (lastVoiceLang != locale.language) {
            pickFemaleVoice(engine, locale)
            lastVoiceLang = locale.language
        }
        engine.setSpeechRate(settings.ttsRate)
        engine.setPitch(settings.ttsPitch)
        return engine.speak(text.take(3500), TextToSpeech.QUEUE_FLUSH, null, id.toString()) == TextToSpeech.SUCCESS
    }

    private fun releasePlayer() {
        val p = player
        player = null
        if (p != null) runCatching { p.stop() }.also { runCatching { p.release() } }
    }

    fun stop() {
        generation.incrementAndGet()
        releasePlayer()
        tts?.stop()
        notify(null)
    }

    fun shutdown() {
        generation.incrementAndGet()
        releasePlayer()
        pool.shutdownNow()
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    private fun pickFemaleVoice(engine: TextToSpeech, locale: Locale) {
        runCatching {
            val candidates = engine.voices?.filter {
                it.locale.language == locale.language && it.features?.contains("notInstalled") != true
            }.orEmpty()
            val female = candidates.firstOrNull { it.name.contains("female", ignoreCase = true) }
            if (female != null) engine.voice = female
        }
    }

    private fun clean(s: String): String =
        s.replace(Regex("```[\\s\\S]*?```"), " code block. ")
            .replace(Regex("[*#_`>]"), "")
            .trim()
}
