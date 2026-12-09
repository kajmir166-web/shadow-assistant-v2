package com.shadow.assistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Full-screen live voice call: no chat history, no text bubbles. Only call status, a live orb and call controls
 * (mute, screen share, interrupt, end).
 */
@Composable
fun LiveCallScreen(
    listening: Boolean,
    thinking: Boolean,
    speaking: Boolean,
    muted: Boolean,
    sharing: Boolean,
    onToggleMute: () -> Unit,
    onToggleShare: () -> Unit,
    onInterrupt: () -> Unit,
    onEnd: () -> Unit
) {
    BackHandler(onBack = onEnd)

    val status = when {
        muted -> "Muted"
        thinking -> "Thinking…"
        speaking -> "Speaking…"
        listening -> "Listening…"
        else -> "Connecting…"
    }
    val orb = when {
        muted -> Color(0xFF777777)
        thinking -> Indigo
        speaking -> CrimsonSoft
        else -> Color(0xFF8DEBFF)
    }
    val periodMs = when {
        speaking -> 550
        thinking -> 1800
        else -> 1200
    }
    val pulse = rememberInfiniteTransition(label = "orb")
    val scale by pulse.animateFloat(
        initialValue = 0.88f, targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(periodMs), RepeatMode.Reverse), label = "orbScale"
    )

    Column(
        Modifier.fillMaxSize().background(Color(0xCC050308)).systemBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(12.dp))
        Text("SHADOW  শ্যাডো", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        CallTimer()
        if (sharing) {
            Text("● Screen sharing", color = CrimsonSoft, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(260.dp)) {
                val c = Offset(size.width / 2, size.height / 2)
                val base = size.minDimension / 2
                drawCircle(orb.copy(alpha = 0.10f), radius = base * scale)
                drawCircle(orb.copy(alpha = 0.20f), radius = base * 0.78f * scale)
                drawCircle(
                    Brush.radialGradient(listOf(orb.copy(alpha = 0.95f), orb.copy(alpha = 0.25f)), center = c, radius = base * 0.55f),
                    radius = base * 0.55f, center = c
                )
            }
        }

        Text(status, color = Color.White, fontSize = 18.sp, modifier = Modifier.padding(bottom = 28.dp))

        Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            CallButton(if (muted) "🔇" else "🎙", if (muted) "Unmute" else "Mute", active = muted, onClick = onToggleMute)
            CallButton("🖥", if (sharing) "Stop share" else "Share screen", active = sharing, onClick = onToggleShare)
            CallButton("✋", "Interrupt", active = false, onClick = onInterrupt)
            CallButton("📞", "End", active = true, danger = true, onClick = onEnd)
        }
    }
}

@Composable
private fun CallTimer() {
    var seconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) { delay(1000); seconds++ }
    }
    Text(
        "%02d:%02d".format(seconds / 60, seconds % 60),
        color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun CallButton(icon: String, label: String, active: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    val tint = when {
        danger -> Color(0xFFD7263D)
        active -> Crimson.copy(alpha = 0.65f)
        else -> Color.White.copy(alpha = 0.14f)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(62.dp).clip(CircleShape).background(tint)
                .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape).clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) { Text(icon, fontSize = 24.sp) }
        Text(label, color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}
