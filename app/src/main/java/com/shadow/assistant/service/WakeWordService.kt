package com.shadow.assistant.service

import android.Manifest
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.shadow.assistant.MainActivity
import com.shadow.assistant.actions.AppState
import com.shadow.assistant.actions.CommandResult
import com.shadow.assistant.actions.CommandRouter
import com.shadow.assistant.data.ApiClient
import com.shadow.assistant.data.ChatOptions
import com.shadow.assistant.data.ChatTurn
import com.shadow.assistant.data.SettingsStore
import com.shadow.assistant.voice.TtsManager
import com.shadow.assistant.voice.VoiceListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Wake-word matching for "Shadow" / "শ্যাডো" (including common speech-recognizer spellings). */
object WakeWord {
    private val en = Regex("""\b(?:hey\s+|ok\s+|okay\s+)?(?:shadow|shado|shaddow|shadou|shadoh|sadow|shaddo)\b[\s,.:!?\-]*""", RegexOption.IGNORE_CASE)
    private val bn = Regex("""(?:শ্যাডো|স্যাডো|শেডো|সেডো|শাডো|শ্যাডও|শ্যাডু)[\s,.:!?\-]*""")

    private val stopWords = Regex(
        "^(?:stop|cancel|quiet|enough|be quiet|shut up|never mind|থামো|থামুন|থাম|থামাও|চুপ|চুপ করো|বন্ধ করো|থাক|থাক না)$",
        RegexOption.IGNORE_CASE
    )

    /** "Shadow, stop" / "শ্যাডো থামো": interrupt without a new command. */
    fun isStop(cmd: String): Boolean = stopWords.matches(cmd.trim().trim('.', '!', '?', '।', ','))

    /** null = no wake word at the start of the utterance; "" = wake word only; otherwise the command that follows. */
    fun extractCommand(text: String): String? {
        val t = text.trim()
        val a = en.find(t)
        val b = bn.find(t)
        val m = listOfNotNull(a, b).minByOrNull { it.range.first } ?: return null
        if (m.range.first > 10) return null // only at the start; avoids triggering on ordinary conversation
        return t.substring(m.range.last + 1).trim().trim('.', '!', '?', '।', ',')
    }
}

/**
 * Optional foreground service that listens for the wake word while the app is minimized, then takes one command,
 * runs it (device action or AI reply), speaks the answer and goes back to listening.
 *
 * Battery/safety design: it pauses itself whenever SHADOW is on screen or Live mode owns the mic, prefers offline
 * recognition, backs off exponentially on errors, and shows a persistent notification with a Stop button.
 */
class WakeWordService : Service() {

    companion object {
        const val ACTION_STOP = "com.shadow.assistant.WAKE_STOP"
        private const val CHANNEL = "shadow_wake"
        private const val NOTIF_ID = 4101

        @Volatile var instance: WakeWordService? = null

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, WakeWordService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, WakeWordService::class.java))
        }

        /** Called from MainActivity: restart the service if the user left it enabled. Safe to call repeatedly. */
        fun ensureRunning(ctx: Context, settings: SettingsStore) {
            if (!settings.wakeWordEnabled || instance != null) return
            val mic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (!mic) return
            try { start(ctx) } catch (e: Exception) { /* e.g. background start restrictions: the user can toggle it again */ }
        }

        /** Re-evaluate pause/resume after the app's visibility or Live state changed. */
        fun kick() {
            val s = instance ?: return
            s.main.post { s.evaluate() }
        }
    }

    private enum class Mode { IDLE, WAKE, COMMAND, BARGE }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var settings: SettingsStore
    private lateinit var router: CommandRouter
    private lateinit var tts: TtsManager
    private lateinit var voice: VoiceListener

    private var mode = Mode.IDLE
    private var detected = false
    private var busy = false
    private var speechStarted = false
    private var useOffline = true
    private var errorStreak = 0
    private var alive = false
    private var lastText = ""
    private var work: Job? = null
    private var bargeErrors = 0

    private val wakeTimer = Runnable { onWakeOnly() }
    private val busyGuard = Runnable { finishBusy() }

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = SettingsStore(this)
        router = CommandRouter(applicationContext, settings)
        tts = TtsManager(applicationContext, settings) { id ->
            if (id != null) speechStarted = true
            else if (speechStarted) { speechStarted = false; finishBusy() }
        }
        voice = VoiceListener(
            context = applicationContext,
            onPartial = { onPartial(it) },
            onFinal = { onFinal(it) },
            onEnd = { onEnd(it) }
        )
        alive = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            settings.wakeWordEnabled = false
            stopSelf()
            return START_NOT_STICKY
        }
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!mic || !voice.isAvailable()) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, notification("Listening for “Shadow / শ্যাডো”…"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } catch (e: Exception) {
            // Android refused a microphone foreground service right now (e.g. started from the background).
            stopSelf()
            return START_NOT_STICKY
        }
        evaluate()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        alive = false
        instance = null
        main.removeCallbacksAndMessages(null)
        runCatching { voice.stop() }
        runCatching { tts.shutdown() }
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ state machine (main thread)

    private fun shouldPause() = AppState.foreground || AppState.micBusy

    fun evaluate() {
        if (!alive) return
        if (shouldPause()) {
            if (busy) interruptWork() // the app took over: stop talking/working here
            if (mode != Mode.IDLE) { voice.stop(); mode = Mode.IDLE }
            main.removeCallbacks(wakeTimer)
            updateNotification("Paused while SHADOW is open")
            return
        }
        if (mode == Mode.IDLE && !busy) startWake()
    }

    private fun startWake() {
        detected = false
        lastText = ""
        mode = Mode.WAKE
        updateNotification("Listening for “Shadow / শ্যাডো”…")
        voice.start(settings.speechLang, preferOffline = useOffline)
    }

    private fun startCommand() {
        detected = false
        mode = Mode.COMMAND
        updateNotification("Yes? Say your command…")
        runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70).startTone(ToneGenerator.TONE_PROP_BEEP, 120) }
        main.postDelayed({
            if (alive && mode == Mode.COMMAND && !shouldPause()) voice.start(settings.speechLang, preferOffline = false)
        }, 300)
    }

    private fun onPartial(text: String) {
        if (mode == Mode.BARGE) {
            if (!detected && WakeWord.extractCommand(text) != null) {
                detected = true
                interruptWork() // heard "Shadow…": stop talking / working right now, keep listening to the rest
            }
            return
        }
        if (mode != Mode.WAKE || detected) return
        lastText = text
        val cmd = WakeWord.extractCommand(text) ?: return
        main.removeCallbacks(wakeTimer)
        // "Shadow" alone: wait briefly in case the rest of the sentence is still coming.
        if (cmd.isEmpty()) main.postDelayed(wakeTimer, 700)
    }

    private fun onWakeOnly() {
        if (mode != Mode.WAKE || detected) return
        detected = true
        voice.stop()
        startCommand()
    }

    private fun onFinal(text: String) {
        errorStreak = 0
        when (mode) {
            Mode.BARGE -> {
                val cmd = WakeWord.extractCommand(text) ?: return
                if (!detected) interruptWork()
                detected = true
                bargeErrors = 0
                voice.stop()
                mode = Mode.IDLE
                when {
                    cmd.isEmpty() -> startCommand()
                    WakeWord.isStop(cmd) -> { updateNotification("Stopped"); main.postDelayed({ evaluate() }, 500) }
                    else -> process(cmd)
                }
            }
            Mode.WAKE -> {
                if (detected) return
                val cmd = WakeWord.extractCommand(text) ?: return
                main.removeCallbacks(wakeTimer)
                detected = true
                voice.stop()
                if (cmd.isEmpty()) startCommand() else process(cmd)
            }
            Mode.COMMAND -> {
                detected = true
                voice.stop()
                process(text.trim())
            }
            Mode.IDLE -> Unit
        }
    }

    private fun onEnd(error: Int?) {
        if (mode == Mode.BARGE) {
            if (detected) { mode = Mode.IDLE; startCommand(); return } // woke us but no final text: take the command now
            if (error == 9) { stopSelf(); return }
            if (error == 12 || error == 13) useOffline = !useOffline
            val ms = when (error) { null, 6, 7 -> 300L; else -> { bargeErrors++; minOf(800L * (1L shl minOf(bargeErrors, 3)), 8_000L) } }
            main.postDelayed({ if (busy && alive && mode == Mode.BARGE) startBarge() }, ms)
            return
        }
        if (detected || mode == Mode.IDLE) return
        val wasCommand = mode == Mode.COMMAND
        mode = Mode.IDLE
        main.removeCallbacks(wakeTimer)
        if (error == 12 || error == 13) useOffline = !useOffline // offline model missing: toggle and retry
        // Normal silence (no match / timeout) is cheap; real errors back off up to ~15 s to save battery.
        val delayMs = when (error) {
            null, 6, 7 -> if (wasCommand) 400L else 600L
            else -> { errorStreak++; minOf(1_000L * (1L shl minOf(errorStreak, 4)), 15_000L) }
        }
        if (error == 9) { stopSelf(); return } // microphone permission revoked
        main.postDelayed({ evaluate() }, delayMs)
    }

    // ------------------------------------------------------------------ run the command

    private fun process(command: String) {
        if (command.isBlank()) { mode = Mode.IDLE; main.postDelayed({ evaluate() }, 400); return }
        busy = true
        mode = Mode.IDLE
        updateNotification("Working on: $command")
        main.postDelayed(busyGuard, 45_000) // safety net if speech never reports back
        main.postDelayed({ if (busy && alive && mode == Mode.IDLE) startBarge() }, 400) // allow "Shadow…" to interrupt
        work = scope.launch {
            var failed = false
            val reply = try {
                when (val r = router.tryHandle(command)) {
                    is CommandResult.Handled -> r.reply
                    is CommandResult.BuildCode ->
                        "প্রজেক্ট বানাতে SHADOW অ্যাপটা খুলে লিখে বলুন — ওখানে আমি ফাইলগুলো দেখাতে ও সেভ করতে পারি।"
                    CommandResult.NotACommand -> ApiClient.chat(
                        settings.buildTargets(), listOf(ChatTurn(true, command)), ChatOptions(voiceMode = true)
                    ).text
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                "⚠ ${e.message ?: "কিছু ভুল হয়েছে"}"
            }
            ConversationBridge.publish(command, reply, failed)
            withContext(Dispatchers.Main) {
                updateNotification(reply.take(120))
                if (failed) { finishBusy(); return@withContext }
                speechStarted = false
                tts.speak(-2L, reply) { finishBusy() }
            }
        }
    }

    private fun startBarge() {
        if (!alive || shouldPause()) return
        detected = false
        mode = Mode.BARGE
        voice.start(settings.speechLang, preferOffline = useOffline)
    }

    /** Stops speech and cancels the running command/AI call. Safe to call at any time. */
    private fun interruptWork() {
        work?.cancel()
        work = null
        main.removeCallbacks(busyGuard)
        speechStarted = false // set first so the TTS "stopped" callback does not look like a normal finish
        tts.stop()
        busy = false
    }

    private fun finishBusy() {
        main.removeCallbacks(busyGuard)
        busy = false
        speechStarted = false
        if (mode == Mode.BARGE) { voice.stop(); mode = Mode.IDLE }
        main.postDelayed({ evaluate() }, 800)
    }

    // ------------------------------------------------------------------ notification

    private fun notification(text: String) : android.app.Notification {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName("SHADOW wake word").build()
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("SHADOW • শ্যাডো")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(text: String) {
        try {
            NotificationManagerCompat.from(this).notify(NOTIF_ID, notification(text))
        } catch (e: SecurityException) { /* notification permission denied: service keeps running */ }
    }
}
