# SHADOW (শ্যাডো) — Android AI Assistant (Kotlin + Jetpack Compose)

Package `com.shadow.assistant` · minSdk 26 · target/compile 34 · arm64-v8a · AGP 8.2.2 · Kotlin 1.9.22 · JDK 17.

## Layout
```
SHADOW/
├─ settings.gradle.kts, build.gradle.kts, gradle.properties, local.properties
└─ app/
   ├─ build.gradle.kts
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ res/ (values, xml/accessibility_service_config.xml, drawable-nodpi/shadow_bg.jpg)
      └─ java/com/shadow/assistant/
         ├─ MainActivity.kt, ChatViewModel.kt
         ├─ data/     SettingsStore.kt (ModelCatalog), ApiClient.kt   (Gemini / Groq / OpenRouter + fallback)
         ├─ voice/    TtsManager.kt, VoiceListener.kt  (bn-BD / en-US)
         ├─ actions/  CommandRouter.kt, AppLauncher.kt, WhatsAppAction.kt
         ├─ service/  ShadowAccessibilityService.kt, AccessibilityHelper.kt
         └─ ui/       Theme.kt, Bubbles.kt, ChatScreen.kt (GhostLiveActiveBar), SettingsDialog.kt
```

## Build in Termux
1. `pkg update && pkg upgrade`
2. `pkg install openjdk-17 gradle aapt2 unzip`
3. Install the Android SDK (cmdline-tools) for Termux using a community installer, then:
   `sdkmanager "platforms;android-34" "build-tools;34.0.0"`
4. Extract: `cd ~ && unzip /sdcard/Download/SHADOW.zip` (run `termux-setup-storage` first if needed)
5. Edit `~/SHADOW/local.properties` so `sdk.dir` points at your SDK.
6. In `~/SHADOW/gradle.properties`, **uncomment** the `android.aapt2FromMavenOverride=...` line.
7. Build (needs Gradle 8.2+; the project has no wrapper):
   ```
   cd ~/SHADOW
   gradle assembleDebug --no-daemon 2>&1 | tee build.log
   ```
8. APK: `app/build/outputs/apk/debug/app-debug.apk`
   `cp app/build/outputs/apk/debug/app-debug.apk ~/storage/downloads/SHADOW.apk`, then open it from a file manager.
   (Debug builds are auto-signed.)

## First run
- ⚙ Settings → select a provider, tap a model preset (or type a custom Model ID; "↻ Load available models" lists what your key can use) and enter the API key → Save. Add keys for more than one provider to get cross-provider fallback.
- Grant Microphone (voice) and Contacts (WhatsApp by name) when prompted.
- Accessibility (screen reading/taps): ⚙ → Accessibility → Grant opens Android's own Accessibility settings (never a website) → enable SHADOW.
  If Android says "App was denied access / Restricted setting" (sideloaded APK, Android 13+): tap **Allow restricted settings →** in the same dialog → Open App info → ⋮ → **Allow restricted settings** → then enable SHADOW.
- TTS: install Bengali / English voice data in Android Settings → Text-to-speech if SHADOW says it can't speak.

## Commands
- `open youtube` / `ইউটিউব খোলো`
- `send whatsapp to Rahim saying I'll be late` · `message Rahim on whatsapp: hi` · `রহিম কে হোয়াটসঅ্যাপে আসছি পাঠাও`
  (numbers work too; `01XXXXXXXXX` gets `88` added). SHADOW only *prepares* the message unless "Auto-tap WhatsApp Send" is on.
- `read screen` · `click Settings` · `type hello` · `scroll down` · `go back` · `go home` · `tap 540 1200` (screen reading/tapping/typing still needs Accessibility)
- `open settings` · `app info` / `app info Chrome` · `share hello world` (these use Android Intents and do not need Accessibility)
- Anything else goes to the selected AI (coding help included).

## If the build fails
Run: `gradle assembleDebug --no-daemon --stacktrace 2>&1 | tee build.log`
Then send me:
1. `grep -n "^e: \|error:\|What went wrong\|FAILED" -A6 build.log | head -80`
2. The file(s) and line numbers the error names (paste ~30 lines around each).
3. `java -version` and `gradle -v`.

## v1.1 changes
- **Speed:** every network call, JSON build/parse, command routing, TTS voice lookup and screen read runs on `Dispatchers.IO` / `Default` / a worker thread. Timeouts: 8 s connect, 15 s read, 40 s hard cap per message. No retry loops (fallback replaces them). The chat input bar owns its own state, so typing no longer recomposes the whole screen; the Accessibility service now listens only for window-state changes.
- **Models:** retired IDs (`gemini-2.0-flash`, `llama-3.3-70b-versatile`, `llama-3.1-8b-instant`, `google/gemini-2.0-flash-001`, …) are replaced automatically once on first launch. Presets live in `ModelCatalog` (SettingsStore.kt); edit that list when providers change models.
- **Fallback:** on HTTP 404 / 503 / 429 / 5xx / timeouts SHADOW tries the next model of the same provider, then other providers that have a key. A rejected key (401/403) skips that provider. If everything fails you get a per-model list of what happened plus a hint. A reply from a fallback model shows a small "⟲ fallback" note.
- **Accessibility:** Grant opens `Settings.ACTION_ACCESSIBILITY_SETTINGS`; the restricted-settings guide opens `ACTION_APPLICATION_DETAILS_SETTINGS` for SHADOW.

Notes: API keys and per-provider Model IDs are stored in app-private SharedPreferences (unencrypted). Accessibility remains optional for Intent-based actions, but screen reading, coordinate taps, typing and auto-tapping WhatsApp Send still require the Android Accessibility service.

## v1.2 changes
- **Command engine (dynamic):** `actions/CommandParser.kt` turns Bengali/English sentences into typed actions (`OpenApp`, `SearchYoutube`, `MakeCall`, `SendMessage`, `OpenChat`, `BuildCode`). No names or apps are hardcoded: contacts are looked up through `ContactsContract` with fuzzy matching (`Fuzzy.kt`, `ContactResolver.kt`), apps through `PackageManager` labels (`AppLauncher.kt`).
  - Call: "call <name>", "<name>কে ফোন দাও", "video call <name> on WhatsApp" (needs Contacts; direct dial needs Phone permission, otherwise the dialer opens pre-filled).
  - Message: "message <name> saying …", "WhatsApp <name>: …", "<name>কে বলো …", SMS or WhatsApp. "him / her / ওকে / তাকে / হেরে" use the last person you acted on; otherwise SHADOW asks who you mean. Several matches → numbered choice.
  - YouTube: "play <query> on YouTube", "ইউটিউবে <query> চালাও" opens the search; with Accessibility on it taps the first video (best-effort).
  - Every launch goes through `ActivityStarter` (handles ActivityNotFound / SecurityException / background-launch blocks).
- **Code Builder:** "build a website / make an app / ওয়েবসাইট বানাও" → `codegen/CodeBuilder.kt` returns a multi-file project; tap **📂 Open project** to view, copy, preview HTML, save a ZIP to Downloads/SHADOW, or share it.
- **Fast replies:** Groq-first ordering with 8 s timeout, automatic fallback to Gemini/OpenRouter on timeout / 404 / 429 / 503; voice and Live answers are kept short.
- **Custom voice:** Settings → Voice API Key + Voice ID (ElevenLabs-compatible). Falls back to Android TTS on any failure.
- **Wake word:** Settings → "Listen for Shadow / শ্যাডো" starts `WakeWordService` (microphone foreground service).
- **Live mode:** full-screen call view (mute, screen share, interrupt, end). Screen share uses `ScreenShareService` (MediaProjection); the latest frame is attached to your next question for Gemini/OpenRouter.

Not included in 1.2: OkHttp / token streaming, DataStore migration, floating overlay bubble, and the full multi-section Settings redesign.

## v1.3 changes (step 1 of the 30-feature upgrade)
- API keys (and the voice key) are encrypted with an Android Keystore AES-256-GCM key (`data/SecureStore.kt`); old plain-text keys are migrated automatically. Nothing is hardcoded.
- Settings → **Test connection** per provider (real request, shows latency or the exact error).
- Device control commands: flashlight, volume (media/ring/alarm), brightness (needs "Modify system settings"), battery / storage / network status.
- Accessibility actions: notification shade, Quick Settings, Recents, lock screen (supported global action, Android 9+), swipe up/down/left/right.
- Voice speed and pitch sliders; assistant name and personality; local long-term memory ("remember …", "what do you remember about me") with a view/edit/delete screen.
- Your `ContactResolver.kt` fix and the Termux `gradle.properties` override were kept as uploaded.

## v1.4 changes
- **Compound / dialect Bengali commands:** "হোয়াটসঅ্যাপে ঢুইকা আসিফকে কল দাও", "হোয়াটসঅ্যাপ খুলে ৪৯ ৫৯ নাম্বারে ফোন কর", "YouTube এ ঢুইকা হানি সিং / আরএসএলের গান চালাও বা খোলো". The parser splits *app + connector (ঢুইকা / ঢুকে / খুলে / খোলা …) + action*; inside WhatsApp every call/message/chat uses WhatsApp, inside YouTube the rest becomes the search/play query. Number words (নাম্বারে) are removed before the name is read.
- **Partial numbers:** "৪৯ ৫৯" is matched against the end of saved numbers; several matches → numbered choice. Full numbers are dialled directly.
- **Contacts not found:** WhatsApp's own contact rows are searched too, and the error now says how many contacts SHADOW can actually see.
- **Barge-in:** while SHADOW speaks or works, saying "Shadow / শ্যাডো …" (or "শ্যাডো থামো") stops speech and cancels the running command, then listens. Works in the app (mic/Live) and in the wake-word service.
- **Auto-speak:** replies to voice input are read aloud automatically (Settings toggle).
- **State sync:** chat and wake-word service share one conversation bridge (with backlog), one "last contact / pending choice" state, and the service stops when the app opens.
