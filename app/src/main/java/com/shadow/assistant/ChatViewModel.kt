package com.shadow.assistant

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shadow.assistant.actions.AppState
import com.shadow.assistant.actions.CommandResult
import com.shadow.assistant.actions.CommandRouter
import com.shadow.assistant.codegen.CodeBuilder
import com.shadow.assistant.codegen.CodeProject
import com.shadow.assistant.data.ApiClient
import com.shadow.assistant.data.ChatOptions
import com.shadow.assistant.data.ChatReply
import com.shadow.assistant.data.ChatTurn
import com.shadow.assistant.data.Provider
import com.shadow.assistant.data.SettingsStore
import com.shadow.assistant.memory.MemoryStore
import com.shadow.assistant.service.ConversationBridge
import com.shadow.assistant.service.ScreenShare
import com.shadow.assistant.service.ScreenShareService
import com.shadow.assistant.service.WakeWord
import com.shadow.assistant.service.WakeWordService
import com.shadow.assistant.voice.TtsManager
import com.shadow.assistant.voice.VoiceListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ChatMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val isError: Boolean = false,
    /** Small hint under a reply, e.g. which fallback model answered. Never spoken. */
    val note: String? = null,
    /** Set when the Code Builder produced a project for this reply. */
    val project: CodeProject? = null
)

class ChatViewModel(private val app: Application) : AndroidViewModel(app) {

    val settings = SettingsStore(app)
    private val router = CommandRouter(app, settings)

    val messages = mutableStateListOf<ChatMessage>()
    var thinking by mutableStateOf(false)
        private set
    var liveActive by mutableStateOf(false)
        private set
    var liveMuted by mutableStateOf(false)
        private set
    var screenSharing by mutableStateOf(false)
        private set
    var listening by mutableStateOf(false)
        private set
    var partial by mutableStateOf("")
        private set
    var speakingId by mutableStateOf<Long?>(null)
        private set
    var provider by mutableStateOf(settings.activeProvider)
        private set
    var speechLang by mutableStateOf(settings.speechLang)
        private set
    var openedProject by mutableStateOf<CodeProject?>(null)

    private var nextId = 1L
    private var sendJob: Job? = null
    private var liveJob: Job? = null
    private var speechPending = false
    private var errorStreak = 0
    private var lastVoiceWarn = 0L

    // barge-in (interrupt by saying "Shadow…" while it talks or works)
    private var bargeOn = false
    private var bargeTriggered = false
    private var bargeDisabled = false
    private var bargeErrors = 0
    /** True while the current exchange started by voice (so replies are spoken and barge-in is allowed). */
    private var voiceExchange = false

    private val tts = TtsManager(
        app, settings,
        onCloudError = { msg ->
            val now = System.currentTimeMillis()
            if (now - lastVoiceWarn > 60_000) {
                lastVoiceWarn = now
                messages.add(ChatMessage(nextId++, false, "⚠ Custom voice কাজ করেনি ($msg) — ডিভাইসের voice ব্যবহার করছি।", isError = true))
            }
        },
        onSpeakingChanged = { id -> onSpeaking(id) }
    )

    private val listener = VoiceListener(
        context = app,
        onPartial = { partial = it },
        onFinal = { partial = ""; errorStreak = 0; send(it, fromVoice = true) },
        onEnd = { error -> onListenEnd(error) }
    )

    private val bargeListener = VoiceListener(
        context = app,
        onPartial = { onBarge(it, final = false) },
        onFinal = { onBarge(it, final = true) },
        onEnd = { error -> onBargeEnd(error) }
    )

    init {
        messages.add(
            ChatMessage(
                0L, false,
                "আমি শ্যাডো — I'm SHADOW. Ask me anything, or say things like \"call <name>\", \"WhatsApp <name> saying hi\", " +
                    "\"play <song> on YouTube\", \"open <app>\", or \"build a website for …\". Add an API key in ⚙ to wake my brain."
            )
        )
        ScreenShare.onStateChanged = { on -> screenSharing = on; if (!on && liveActive) maybeListenLive() }
        screenSharing = ScreenShare.active
        // Wake-word exchanges appear in the chat while the app is alive.
        ConversationBridge.sink = { e -> viewModelScope.launch { addBridged(e) } }
        // Exchanges that happened while the chat screen was not alive.
        ConversationBridge.drain().forEach { addBridged(it) }
    }

    private fun addBridged(e: ConversationBridge.Entry) {
        messages.add(ChatMessage(nextId++, true, e.user))
        messages.add(ChatMessage(nextId++, false, e.reply, isError = e.failed, note = "🎙 wake word"))
    }

    // ------------------------------------------------------------------ sending

    fun send(raw: String, fromVoice: Boolean = false) {
        val text = raw.trim()
        if (text.isEmpty() || thinking) return
        tts.stop()
        if (!fromVoice) stopListening()
        messages.add(ChatMessage(nextId++, true, text))
        thinking = true
        // Voice in -> voice out (no button press needed); Live mode always speaks.
        val spoken = (fromVoice && settings.autoSpeakVoice) || liveActive
        voiceExchange = spoken
        updateBarge()

        sendJob = viewModelScope.launch {
            var failed = false
            var note: String? = null
            var project: CodeProject? = null
            val reply: String = try {
                when (val r = withContext(Dispatchers.Default) { router.tryHandle(text) }) {
                    is CommandResult.Handled -> r.reply
                    is CommandResult.BuildCode -> {
                        val p = CodeBuilder.build(settings.buildTargets(), r.request, nextId)
                        project = p
                        note = p.files.joinToString(" · ") { it.path }.take(160)
                        "✅ \"${p.name}\" প্রজেক্ট তৈরি — ${p.files.size}টি ফাইল। নিচের বাটনে খুলে Preview / Save / Share করুন।"
                    }
                    CommandResult.NotACommand -> {
                        val answer = askModel(voice = fromVoice || liveActive)
                        note = answer.via?.let { "⟲ fallback: $it" }
                        answer.text
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                "⚠ ${e.message ?: "Something went wrong."}"
            }
            thinking = false
            val msg = ChatMessage(nextId++, false, reply, isError = failed, note = note, project = project)
            messages.add(msg)
            if (spoken && !failed) speak(msg) else { updateBarge(); maybeListenLive() }
        }
    }

    private suspend fun askModel(voice: Boolean): ChatReply {
        val history = messages.filter { it.id != 0L && !it.isError }.takeLast(10).map { ChatTurn(it.fromUser, it.text) }
        val withImage = if (screenSharing && history.isNotEmpty()) {
            val frame = withContext(Dispatchers.Default) { ScreenShare.captureJpegBase64() }
            if (frame != null) history.dropLast(1) + history.last().copy(imageB64 = frame) else history
        } else history
        return ApiClient.chat(settings.buildTargets(), withImage, ChatOptions(voiceMode = voice, systemExtra = persona()))
    }

    /** Assistant name, personality and remembered facts: all stored locally and only sent to the chosen AI provider. */
    private fun persona(): String {
        val sb = StringBuilder()
        settings.assistantName.takeIf { it.isNotBlank() }?.let { sb.append("The user calls you \"$it\". ") }
        settings.personality.takeIf { it.isNotBlank() }?.let { sb.append("Personality/style: $it. ") }
        if (settings.memoryEnabled) {
            val facts = MemoryStore(app).promptBlock()
            if (facts.isNotBlank()) sb.append("Facts the user asked you to remember:\n$facts\n")
        }
        return sb.toString().trim()
    }

    // ------------------------------------------------------------------ speech output

    fun speak(msg: ChatMessage) {
        speechPending = true
        tts.speak(msg.id, msg.text) {
            speechPending = false
            messages.add(
                ChatMessage(
                    nextId++, false,
                    "⚠ এই উত্তরটা পড়ে শোনাতে পারিনি — ফোনের text-to-speech-এ ভয়েস নেই। " +
                        "Android Settings → Text-to-speech-এ বাংলা/ইংরেজি ভয়েস ডেটা ইনস্টল করুন।",
                    isError = true
                )
            )
            updateBarge()
            maybeListenLive()
        }
    }

    private fun onSpeaking(id: Long?) {
        speakingId = id
        if (id != null) speechPending = false
        updateBarge()
        if (id == null && !speechPending) maybeListenLive()
    }

    fun toggleSpeak(msg: ChatMessage) {
        if (speakingId == msg.id) tts.stop() else speak(msg)
    }

    fun stopSpeaking() = tts.stop()

    fun testVoice() {
        speechPending = false
        tts.speak(-1L, "আমি শ্যাডো। I am SHADOW. Voice check complete.") {
            messages.add(ChatMessage(nextId++, false, "⚠ Voice test চালানো যায়নি।", isError = true))
        }
    }

    // ------------------------------------------------------------------ microphone

    fun speechAvailable(): Boolean = listener.isAvailable()

    private fun hasMic() =
        ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun startListening() {
        if (listening || !hasMic()) return
        bargeTriggered = false
        stopBarge()
        if (speakingId != null) tts.stop()
        listening = true
        partial = ""
        listener.start(speechLang)
    }

    fun stopListening() {
        listener.stop()
        listening = false
        partial = ""
    }

    private fun onListenEnd(error: Int?) {
        listening = false
        partial = ""
        // 9 = no permission, 12/13 = language not supported/unavailable: retrying would loop forever.
        if (error == 9 || error == 12 || error == 13) {
            if (liveActive) {
                messages.add(ChatMessage(nextId++, false, "⚠ Speech recognition চালু করা যায়নি (error $error)। Live বন্ধ করছি।", isError = true))
                setLive(false)
            }
            return
        }
        if (error != null && error != 6 && error != 7) errorStreak++ // 6/7 = plain silence, not a fault
        maybeListenLive()
    }

    // ------------------------------------------------------------------ live mode

    fun setLive(active: Boolean) {
        if (active == liveActive) return
        liveActive = active
        AppState.micBusy = active
        if (active) {
            liveMuted = false
            errorStreak = 0
            tts.stop()
            WakeWordService.kick()
            maybeListenLive()
        } else {
            liveJob?.cancel()
            sendJob?.cancel()
            thinking = false
            stopListening()
            tts.stop()
            stopScreenShare()
            WakeWordService.kick()
        }
    }

    fun toggleMute() {
        liveMuted = !liveMuted
        if (liveMuted) stopListening() else maybeListenLive()
    }

    /** Stops speech and cancels the running command / AI request immediately. */
    private fun interruptNow() {
        sendJob?.cancel()
        sendJob = null
        thinking = false
        speechPending = false
        tts.stop()
    }

    /** Interrupt button: stop everything; in Live mode go straight back to listening. */
    fun interrupt() {
        bargeTriggered = false
        interruptNow()
        voiceExchange = false
        stopBarge()
        maybeListenLive()
    }

    // ------------------------------------------------------------------ barge-in

    private fun updateBarge() {
        val busy = speakingId != null || thinking || speechPending
        if (!busy) voiceExchange = false
        if (busy && voiceExchange) startBarge() else if (!bargeTriggered) stopBarge()
    }

    private fun startBarge() {
        if (bargeOn || bargeDisabled || listening || !voiceExchange) return
        if (!hasMic() || !(AppState.foreground || screenSharing) || !bargeListener.isAvailable()) return
        bargeOn = true
        bargeListener.start(speechLang, preferOffline = true)
    }

    private fun stopBarge() {
        if (!bargeOn) return
        bargeOn = false
        bargeListener.stop()
    }

    /** Only the wake word ("Shadow"/"শ্যাডো") counts: SHADOW's own voice leaking into the mic cannot interrupt it. */
    private fun onBarge(text: String, final: Boolean) {
        val cmd = WakeWord.extractCommand(text) ?: return
        if (!bargeTriggered) { bargeTriggered = true; interruptNow() }
        if (!final) return
        bargeTriggered = false
        bargeErrors = 0
        stopBarge()
        when {
            cmd.isEmpty() -> startListening()
            WakeWord.isStop(cmd) -> { voiceExchange = false; maybeListenLive() }
            else -> send(cmd, fromVoice = true)
        }
    }

    private fun onBargeEnd(error: Int?) {
        bargeOn = false
        if (bargeTriggered) { bargeTriggered = false; startListening(); return } // heard the call, no words yet: listen
        if (error == 9 || error == 12 || error == 13) { bargeDisabled = true; return }
        if (error != null && error != 6 && error != 7) bargeErrors++
        viewModelScope.launch {
            delay(300L + minOf(bargeErrors * 600L, 4_000L))
            if (speakingId != null || thinking || speechPending) startBarge()
        }
    }

    private fun maybeListenLive() {
        if (!liveActive) return
        liveJob?.cancel()
        liveJob = viewModelScope.launch {
            delay(500L + minOf(errorStreak * 700L, 5_000L))
            val canListen = hasMic() && (AppState.foreground || screenSharing)
            if (liveActive && !liveMuted && !thinking && speakingId == null && !speechPending && !listening && !bargeOn && canListen) {
                if (!listener.isAvailable()) {
                    messages.add(ChatMessage(nextId++, false, "⚠ এই ফোনে speech recognition নেই।", isError = true))
                    setLive(false)
                } else startListening()
            }
        }
    }

    fun onAppVisibility(visible: Boolean) {
        if (!visible && listening && !(liveActive && screenSharing)) stopListening()
        if (liveActive) maybeListenLive()
    }

    // ------------------------------------------------------------------ screen share

    fun startScreenShare(resultCode: Int, data: Intent) {
        try {
            ScreenShareService.start(app, resultCode, data)
        } catch (e: Exception) {
            messages.add(ChatMessage(nextId++, false, "⚠ Screen share শুরু করা যায়নি: ${e.message}", isError = true))
        }
    }

    fun stopScreenShare() {
        ScreenShareService.stop(app)
        screenSharing = false
    }

    // ------------------------------------------------------------------ settings

    fun toggleLang() {
        speechLang = if (speechLang == "bn-BD") "en-US" else "bn-BD"
        settings.speechLang = speechLang
    }

    fun updateProvider(p: Provider) {
        provider = p
        settings.activeProvider = p
    }

    override fun onCleared() {
        ScreenShare.onStateChanged = null
        ConversationBridge.sink = null
        AppState.micBusy = false
        liveJob?.cancel()
        sendJob?.cancel()
        listener.stop()
        bargeListener.stop()
        tts.shutdown()
        super.onCleared()
    }
}
