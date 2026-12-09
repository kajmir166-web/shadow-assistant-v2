package com.shadow.assistant.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.shadow.assistant.ChatViewModel
import com.shadow.assistant.R
import kotlinx.coroutines.delay

@Composable
fun ChatScreen(vm: ChatViewModel) {
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var pendingLive by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    fun hasMic() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (pendingLive) vm.setLive(true) else vm.startListening()
        } else {
            toast("Voice-এর জন্য Microphone permission লাগবে।")
        }
        pendingLive = false
    }

    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) vm.startScreenShare(r.resultCode, data)
        else toast("Screen share বাতিল করা হয়েছে।")
    }

    fun startMic() {
        if (vm.listening) return
        if (!vm.speechAvailable()) { toast("এই ফোনে speech recognition নেই।"); return }
        if (!hasMic()) { pendingLive = false; micPermission.launch(Manifest.permission.RECORD_AUDIO); return }
        vm.startListening()
    }

    fun enterLive() {
        if (!vm.speechAvailable()) { toast("এই ফোনে speech recognition নেই।"); return }
        if (!hasMic()) { pendingLive = true; micPermission.launch(Manifest.permission.RECORD_AUDIO); return }
        vm.setLive(true)
    }

    fun toggleShare() {
        if (vm.screenSharing) {
            vm.stopScreenShare()
        } else {
            try {
                val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
            } catch (e: Exception) {
                toast("Screen share এই ফোনে চালু করা যায়নি: ${e.message}")
            }
        }
    }

    // Keep the newest message in view.
    LaunchedEffect(vm.messages.size, vm.thinking) {
        val count = vm.messages.size + if (vm.thinking) 1 else 0
        if (count > 0) listState.scrollToItem(count - 1)
    }

    Box(Modifier.fillMaxSize().background(InkBlack)) {
        // Character artwork: prominent, anchored to the top so the face stays visible.
        Image(
            painter = painterResource(R.drawable.shadow_bg),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter
        )
        // Vignette: clear on the character, darker toward the chat area for readability.
        Box(Modifier.fillMaxSize().background(VignetteBrush))

        if (vm.liveActive) {
            LiveCallScreen(
                listening = vm.listening,
                thinking = vm.thinking,
                speaking = vm.speakingId != null,
                muted = vm.liveMuted,
                sharing = vm.screenSharing,
                onToggleMute = { vm.toggleMute() },
                onToggleShare = { toggleShare() },
                onInterrupt = { vm.interrupt() },
                onEnd = { vm.setLive(false) }
            )
        } else Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            // Header
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("SHADOW", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("  শ্যাডো", color = CrimsonSoft, fontSize = 18.sp)
                Spacer(Modifier.weight(1f))
                GlassChip("🎧 Live", active = false) { enterLive() }
                Spacer(Modifier.width(8.dp))
                GlassChip("⚙", active = false) { showSettings = true }
            }

            // Messages (anchored to the bottom so the character stays visible when chat is short)
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom)
            ) {
                items(vm.messages, key = { it.id }) { msg ->
                    MessageBubble(
                        msg = msg,
                        isSpeaking = vm.speakingId == msg.id,
                        onToggleSpeak = { vm.toggleSpeak(msg) },
                        onOpenProject = { vm.openedProject = it }
                    )
                }
                if (vm.thinking) {
                    item(key = "typing") { TypingBubble() }
                }
            }

            // Input bar (owns its own text state so typing doesn't recompose the whole chat screen)
            InputBar(
                langLabel = if (vm.speechLang == "bn-BD") "বাং" else "EN",
                listening = vm.listening,
                partial = vm.partial,
                onToggleLang = { vm.toggleLang() },
                onMic = { if (vm.listening) vm.stopListening() else startMic() },
                onSend = { vm.send(it) }
            )
        }

        if (showSettings) {
            SettingsDialog(vm = vm, onDismiss = { showSettings = false })
        }
        vm.openedProject?.let { p -> ProjectDialog(project = p, onDismiss = { vm.openedProject = null }) }
    }
}

private val VignetteBrush = Brush.verticalGradient(
    0.0f to Color(0x55000000),
    0.30f to Color.Transparent,
    0.55f to Color(0x66050308),
    1.0f to Color(0xDD050308)
)
private val InputBarBrush = Brush.linearGradient(listOf(Color(0xAA102E42), Color(0x99351B48), Color(0xAA102E42)))

@Composable
private fun InputBar(
    langLabel: String,
    listening: Boolean,
    partial: String,
    onToggleLang: () -> Unit,
    onMic: () -> Unit,
    onSend: (String) -> Unit
) {
    var input by remember { mutableStateOf("") }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(InputBarBrush)
            .border(1.dp, Color(0xAA8DEBFF), RoundedCornerShape(26.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlassChip(langLabel, active = false, onClick = onToggleLang)
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.weight(1f),
            placeholder = {
                Text(
                    if (listening && partial.isNotBlank()) partial else "Ask SHADOW… / বলো…",
                    color = Color.White.copy(alpha = 0.55f), fontSize = 14.sp, maxLines = 1
                )
            },
            maxLines = 4,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                cursorColor = CrimsonSoft,
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent
            )
        )
        RoundButton(if (listening) "🛑" else "🎙", Crimson.copy(alpha = if (listening) 0.8f else 0.4f), onMic)
        Spacer(Modifier.width(6.dp))
        RoundButton("➤", Indigo.copy(alpha = 0.5f)) {
            val text = input
            input = ""
            onSend(text)
        }
    }
}

/** Live session status strip. Top-level composable: it only uses the parameters it is given. */
@Composable
fun GhostLiveActiveBar(
    listening: Boolean,
    thinking: Boolean,
    speaking: Boolean,
    partial: String,
    onStop: () -> Unit
) {
    val status = when {
        thinking -> "SHADOW is thinking…"
        speaking -> "SHADOW is speaking…"
        listening && partial.isNotBlank() -> partial
        listening -> "Listening… বলো"
        else -> "Live session on"
    }
    val pulse = rememberInfiniteTransition(label = "live")
    val a by pulse.animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "liveAlpha"
    )
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(shape)
            .background(Brush.horizontalGradient(listOf(Crimson.copy(alpha = 0.40f), Color.Black.copy(alpha = 0.45f))))
            .border(1.dp, CrimsonSoft.copy(alpha = 0.55f), shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(10.dp).alpha(a).clip(CircleShape).background(CrimsonSoft))
        Spacer(Modifier.width(10.dp))
        Text(status, color = Color.White, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
        Text(
            "END", color = CrimsonSoft, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clickable(onClick = onStop).padding(4.dp)
        )
    }
}

@Composable
private fun GlassChip(label: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .clip(shape)
            .background(if (active) Crimson.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.40f))
            .border(1.dp, if (active) CrimsonSoft else Color.White.copy(alpha = 0.25f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 14.sp)
    }
}

@Composable
private fun RoundButton(label: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(tint)
            .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 17.sp)
    }
}
