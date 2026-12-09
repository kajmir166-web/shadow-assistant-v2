package com.shadow.assistant.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.shadow.assistant.ChatViewModel
import com.shadow.assistant.data.ApiClient
import com.shadow.assistant.data.ModelCatalog
import com.shadow.assistant.data.Provider
import com.shadow.assistant.service.AccessibilityHelper
import com.shadow.assistant.service.ShadowAccessibilityService
import com.shadow.assistant.service.WakeWordService
import com.shadow.assistant.data.ModelTarget
import kotlinx.coroutines.launch

@Composable
fun SettingsDialog(vm: ChatViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keys = remember {
        mutableStateMapOf<Provider, String>().apply {
            Provider.values().forEach { put(it, vm.settings.getKey(it)) }
        }
    }
    val models = remember {
        mutableStateMapOf<Provider, String>().apply {
            Provider.values().forEach { put(it, vm.settings.getModel(it)) }
        }
    }
    // Live model lists fetched from the provider ("Load available models") and a status line per provider.
    val liveModels = remember { mutableStateMapOf<Provider, List<String>>() }
    val loadStatus = remember { mutableStateMapOf<Provider, String>() }

    var selected by remember { mutableStateOf(vm.provider) }
    var autoSend by remember { mutableStateOf(vm.settings.autoSend) }
    var autoFallback by remember { mutableStateOf(vm.settings.autoFallback) }
    var preferFast by remember { mutableStateOf(vm.settings.preferFast) }
    var autoSpeak by remember { mutableStateOf(vm.settings.autoSpeakVoice) }
    var voiceOn by remember { mutableStateOf(vm.settings.voiceEnabled) }
    var voiceKey by remember { mutableStateOf(vm.settings.voiceKey) }
    var voiceId by remember { mutableStateOf(vm.settings.voiceId) }
    var voiceModel by remember { mutableStateOf(vm.settings.voiceModel) }
    var wakeOn by remember { mutableStateOf(vm.settings.wakeWordEnabled) }
    var pendingWake by remember { mutableStateOf(false) }
    var assistantName by remember { mutableStateOf(vm.settings.assistantName) }
    var personality by remember { mutableStateOf(vm.settings.personality) }
    var memoryOn by remember { mutableStateOf(vm.settings.memoryEnabled) }
    var ttsRate by remember { mutableStateOf(vm.settings.ttsRate) }
    var ttsPitch by remember { mutableStateOf(vm.settings.ttsPitch) }
    var showMemory by remember { mutableStateOf(false) }
    var showRestrictedGuide by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val contactsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val callLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val wakeMicLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        tick++
        if (pendingWake && granted) {
            vm.settings.wakeWordEnabled = true
            wakeOn = true
            try { WakeWordService.start(context) } catch (e: Exception) {
                Toast.makeText(context, "Wake word শুরু করা যায়নি: ${e.message}", Toast.LENGTH_LONG).show()
            }
        } else if (pendingWake) {
            Toast.makeText(context, "Wake word-এর জন্য Microphone permission লাগবে।", Toast.LENGTH_LONG).show()
        }
        pendingWake = false
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (pendingWake) wakeMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    val micOk = remember(tick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    val contactsOk = remember(tick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
    }
    val a11yOk = remember(tick) {
        ShadowAccessibilityService.isConnected() || AccessibilityHelper.isEnabledInSettings(context)
    }
    val restrictedLikely = remember(tick) { AccessibilityHelper.mayBeRestricted(context) }
    val callOk = remember(tick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
    }
    val writeOk = remember(tick) { Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(context) }
    val overlayOk = remember(tick) { Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("SHADOW settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("AI provider, model & API keys", fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                Provider.values().forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected == p, onClick = { selected = p })
                        Text(if (p == Provider.GEMINI) "${p.label} (default)" else p.label)
                    }

                    // Preset list: tap to choose. Live list (if loaded) replaces the built-in presets.
                    val choices = (liveModels[p] ?: ModelCatalog.presets.getValue(p)).take(8)
                    choices.forEach { id ->
                        val on = models[p]?.trim() == id
                        Text(
                            text = (if (on) "●  " else "○  ") + id,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { models[p] = id }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    if (p != Provider.OPENROUTER) {
                        TextButton(onClick = {
                            val key = keys[p].orEmpty()
                            loadStatus[p] = "Loading…"
                            scope.launch {
                                loadStatus[p] = try {
                                    val list = ApiClient.listModels(p, key)
                                    if (list.isEmpty()) "কোনো model পাওয়া যায়নি।"
                                    else {
                                        liveModels[p] = list
                                        "${list.size} টি model পাওয়া গেছে।"
                                    }
                                } catch (e: Exception) {
                                    "Load করা যায়নি: ${e.message ?: "অজানা সমস্যা"}"
                                }
                            }
                        }) { Text("↻ Load available models", fontSize = 12.sp) }
                        loadStatus[p]?.let { Text(it, fontSize = 11.sp) }
                    }

                    TextButton(onClick = {
                        val key = keys[p].orEmpty().trim()
                        loadStatus[p] = "Testing…"
                        scope.launch {
                            loadStatus[p] = try {
                                if (key.isEmpty()) "আগে ${p.label} API key দিন।"
                                else ApiClient.testConnection(ModelTarget(p, key, models[p].orEmpty().trim().ifEmpty { ModelCatalog.default(p) }))
                            } catch (e: Exception) {
                                "❌ ${e.message ?: "অজানা সমস্যা"}"
                            }
                        }
                    }) { Text("✔ Test connection", fontSize = 12.sp) }
                    if (p == Provider.OPENROUTER) loadStatus[p]?.let { Text(it, fontSize = 11.sp) }
                    OutlinedTextField(
                        value = models[p] ?: "",
                        onValueChange = { models[p] = it },
                        label = { Text("${p.label} Model ID (custom)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = keys[p] ?: "",
                        onValueChange = { keys[p] = it },
                        label = { Text("${p.label} API key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Auto-fallback on 404 / 503", Modifier.weight(1f), fontSize = 13.sp)
                    Switch(checked = autoFallback, onCheckedChange = { autoFallback = it })
                }
                Text(
                    "একটি model বা provider ব্যস্ত/বন্ধ থাকলে SHADOW নিজে থেকে পরের model বা অন্য provider (যার key আছে) চেষ্টা করবে।",
                    fontSize = 11.sp
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Fast replies (Groq first)", Modifier.weight(1f), fontSize = 13.sp)
                    Switch(checked = preferFast, onCheckedChange = { preferFast = it })
                }
                Text(
                    "Groq key থাকলে সবার আগে Groq (৮ সেকেন্ড টাইমআউট), ধীর/ব্যস্ত হলে Gemini → OpenRouter।",
                    fontSize = 11.sp
                )

                Spacer(Modifier.height(10.dp))
                Text("Custom voice (ElevenLabs-compatible API)", fontSize = 14.sp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Use custom voice (else device TTS)", Modifier.weight(1f), fontSize = 13.sp)
                    Switch(checked = voiceOn, onCheckedChange = { voiceOn = it })
                }
                OutlinedTextField(
                    value = voiceKey, onValueChange = { voiceKey = it },
                    label = { Text("Voice API Key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = voiceId, onValueChange = { voiceId = it },
                    label = { Text("Voice ID / Voice Code") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = voiceModel, onValueChange = { voiceModel = it },
                    label = { Text("Voice model (optional, default eleven_multilingual_v2)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = {
                    vm.settings.voiceEnabled = voiceOn
                    vm.settings.voiceKey = voiceKey
                    vm.settings.voiceId = voiceId
                    vm.settings.voiceModel = voiceModel
                    vm.testVoice()
                }) { Text("▶ Test voice", fontSize = 12.sp) }
                Text(
                    "Key বা ID ফাঁকা থাকলে, বা custom voice ব্যর্থ হলে, নিজে থেকে ফোনের built-in voice ব্যবহার হবে।",
                    fontSize = 11.sp
                )

                Spacer(Modifier.height(10.dp))
                Text("Background wake word", fontSize = 14.sp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Listen for “Shadow / শ্যাডো”", Modifier.weight(1f), fontSize = 13.sp)
                    Switch(checked = wakeOn, onCheckedChange = { on ->
                        if (!on) {
                            wakeOn = false
                            vm.settings.wakeWordEnabled = false
                            WakeWordService.stop(context)
                        } else {
                            pendingWake = true
                            if (Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else wakeMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    })
                }
                Text(
                    "ফোরগ্রাউন্ড সার্ভিস + নোটিফিকেশন (Stop বাটনসহ)। SHADOW খোলা বা Live চললে নিজে থেকে থেমে থাকে। " +
                        "মাইক্রোফোন সবসময় চালু থাকায় ব্যাটারি খরচ হয়; Google speech সার্ভিস অফলাইন ভাষা-প্যাক থাকলে কম খরচ হয়।",
                    fontSize = 11.sp
                )

                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Auto-speak replies to voice input", Modifier.weight(1f), fontSize = 13.sp)
                    Switch(checked = autoSpeak, onCheckedChange = { autoSpeak = it })
                }
                Text("মাইক/Live/ওয়েক-ওয়ার্ডে বললে রিপ্লাই নিজে থেকে পড়ে শোনাবে। “শ্যাডো থামো” বললে থামবে।", fontSize = 11.sp)

                Spacer(Modifier.height(10.dp))
                Text("Voice tuning (device voice)", fontSize = 14.sp)
                Text("Speed: %.2f".format(ttsRate), fontSize = 12.sp)
                Slider(value = ttsRate, onValueChange = { ttsRate = it }, valueRange = 0.5f..1.5f)
                Text("Pitch: %.2f".format(ttsPitch), fontSize = 12.sp)
                Slider(value = ttsPitch, onValueChange = { ttsPitch = it }, valueRange = 0.5f..1.5f)

                Spacer(Modifier.height(10.dp))
                Text("Personalization & memory", fontSize = 14.sp)
                OutlinedTextField(
                    value = assistantName, onValueChange = { assistantName = it },
                    label = { Text("What should I be called? (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = personality, onValueChange = { personality = it },
                    label = { Text("Personality / how I should talk (optional)") }, modifier = Modifier.fillMaxWidth()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Long-term memory", Modifier.weight(1f), fontSize = 13.sp)
                    Switch(checked = memoryOn, onCheckedChange = { memoryOn = it })
                }
                TextButton(onClick = { showMemory = true }) { Text("Manage memory (view / edit / delete)", fontSize = 12.sp) }

                Spacer(Modifier.height(10.dp))
                Text("Phone control", fontSize = 14.sp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Auto-tap WhatsApp Send", Modifier.weight(1f), fontSize = 13.sp)
                    Switch(checked = autoSend, onCheckedChange = { autoSend = it })
                }
                Text(
                    "Off = SHADOW only prepares the message and you tap Send. On needs Accessibility.",
                    fontSize = 11.sp
                )

                Spacer(Modifier.height(10.dp))
                PermissionRow("Microphone", micOk) { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                PermissionRow("Contacts (for names)", contactsOk) {
                    contactsLauncher.launch(Manifest.permission.READ_CONTACTS)
                }
                PermissionRow("Phone calls (direct dial)", callOk) { callLauncher.launch(Manifest.permission.CALL_PHONE) }
                PermissionRow("Display over other apps (open apps from background)", overlayOk) {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) {
                        Toast.makeText(context, "Overlay settings খোলা যায়নি।", Toast.LENGTH_LONG).show()
                    }
                }
                PermissionRow("Modify system settings (brightness)", writeOk) {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) {
                        Toast.makeText(context, "Settings খোলা যায়নি।", Toast.LENGTH_LONG).show()
                    }
                }
                PermissionRow("Accessibility service (optional)", a11yOk) {
                    // Opens Android's own Accessibility settings. Never a website.
                    if (!AccessibilityHelper.openAccessibilitySettings(context)) {
                        Toast.makeText(context, "Accessibility settings খোলা যায়নি।", Toast.LENGTH_LONG).show()
                    }
                }
                if (!a11yOk && restrictedLikely) {
                    TextButton(onClick = { showRestrictedGuide = true }) {
                        Text("“App was denied access”? Allow restricted settings →", fontSize = 12.sp)
                    }
                }
                Text(
                    "Accessibility ছাড়া app launch, share, app info ও Android settings-এর supported actions কাজ করবে। Screen read/tap/type-এর জন্য Accessibility প্রয়োজন।",
                    fontSize = 11.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                keys.forEach { (p, k) -> vm.settings.setKey(p, k.trim()) }
                models.forEach { (p, model) -> vm.settings.setModel(p, model.trim()) }
                vm.updateProvider(selected)
                vm.settings.autoSend = autoSend
                vm.settings.autoFallback = autoFallback
                vm.settings.preferFast = preferFast
                vm.settings.autoSpeakVoice = autoSpeak
                vm.settings.assistantName = assistantName
                vm.settings.personality = personality
                vm.settings.memoryEnabled = memoryOn
                vm.settings.ttsRate = ttsRate
                vm.settings.ttsPitch = ttsPitch
                vm.settings.voiceEnabled = voiceOn
                vm.settings.voiceKey = voiceKey
                vm.settings.voiceId = voiceId
                vm.settings.voiceModel = voiceModel
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    if (showMemory) MemoryDialog(onDismiss = { showMemory = false })

    if (showRestrictedGuide) {
        AlertDialog(
            onDismissRequest = { showRestrictedGuide = false },
            title = { Text("Allow restricted settings") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Play Store-এর বাইরে থেকে install করা app-কে Android 13+ প্রথমে Accessibility ব্যবহার করতে দেয় না " +
                            "(“App was denied access / Restricted setting”)। এটি ঠিক করতে:",
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("1. নিচের “Open App info” চাপুন।", fontSize = 13.sp)
                    Text("2. উপরের ডান কোণে ⋮ (তিন-ডট) মেনু চাপুন।", fontSize = 13.sp)
                    Text("3. “Allow restricted settings” বেছে নিন এবং PIN/আঙুলের ছাপ দিয়ে নিশ্চিত করুন।", fontSize = 13.sp)
                    Text("4. ফিরে এসে “Open Accessibility” চেপে SHADOW চালু করুন।", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "⋮ মেনু না দেখলে: একবার Accessibility-তে SHADOW চালু করার চেষ্টা করুন (denied বার্তা আসবে), তারপর App info-তে ফিরে আবার দেখুন।",
                        fontSize = 11.sp
                    )
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            if (!AccessibilityHelper.openAppInfo(context)) {
                                Toast.makeText(context, "App info খোলা যায়নি।", Toast.LENGTH_LONG).show()
                            }
                        }) { Text("Open App info", fontSize = 12.sp) }
                        OutlinedButton(onClick = {
                            AccessibilityHelper.openAccessibilitySettings(context)
                        }) { Text("Open Accessibility", fontSize = 12.sp) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showRestrictedGuide = false }) { Text("Done") } }
        )
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(if (granted) "✅ $label" else "⬜ $label", fontSize = 13.sp, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onClick, enabled = !granted || label.startsWith("Accessibility")) {
            Text(if (granted) "Manage" else "Grant", fontSize = 12.sp)
        }
    }
}
