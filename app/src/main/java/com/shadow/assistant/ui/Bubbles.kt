package com.shadow.assistant.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shadow.assistant.ChatMessage

/** Speaker / stop glyph shown under SHADOW's replies. */
@Composable
fun GhostMsgSpeakerIcon(isPlaying: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(Crimson.copy(alpha = if (isPlaying) 0.55f else 0.25f))
            .border(1.dp, CrimsonSoft.copy(alpha = 0.6f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(if (isPlaying) "⏹" else "🔊", fontSize = 14.sp, color = Color.White)
    }
}

@Composable
fun MessageBubble(
    msg: ChatMessage,
    isSpeaking: Boolean,
    onToggleSpeak: () -> Unit,
    onOpenProject: (com.shadow.assistant.codegen.CodeProject) -> Unit = {}
) {
    val user = msg.fromUser
    val shape = if (user) RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp)
    else RoundedCornerShape(20.dp, 20.dp, 20.dp, 4.dp)

    // Cached per bubble type so scrolling/typing doesn't rebuild gradients on every recomposition.
    val fill = remember(user) {
        if (user) Brush.verticalGradient(listOf(Indigo.copy(alpha = 0.34f), Indigo.copy(alpha = 0.16f)))
        else Brush.verticalGradient(listOf(Color(0xAA18394A), Color(0x88301B43)))
    }
    val edge = remember(user) {
        if (user) Brush.linearGradient(listOf(Color.White.copy(alpha = 0.45f), Indigo.copy(alpha = 0.25f)))
        else Brush.linearGradient(listOf(Color(0xAA8DEBFF), Crimson.copy(alpha = 0.42f), Color(0x668DEBFF)))
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (user) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .rotate(if (user) 0.35f else -0.25f)
                .clip(shape)
                .background(fill)
                .border(1.dp, edge, shape)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = msg.text,
                color = if (msg.isError) Color(0xFFFFB4C0) else Color.White,
                fontSize = 15.sp,
                lineHeight = 21.sp
            )
            if (msg.note != null) {
                Text(
                    text = msg.note,
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            msg.project?.let { proj ->
                Text(
                    text = "📂 Open project (${proj.files.size} files)",
                    color = CrimsonSoft,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, CrimsonSoft.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .clickable { onOpenProject(proj) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            if (!user && !msg.isError) {
                Box(Modifier.padding(top = 8.dp)) {
                    GhostMsgSpeakerIcon(isPlaying = isSpeaking, onClick = onToggleSpeak)
                }
            }
        }
    }
}

@Composable
fun TypingBubble() {
    val t = rememberInfiniteTransition(label = "typing")
    val a by t.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "typingAlpha"
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Box(
            Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(Color(0xAA123C50), Color(0xAA311B48))))
                .border(1.dp, CrimsonSoft.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Text("● ● ●", color = CrimsonSoft, fontSize = 13.sp, modifier = Modifier.alpha(a))
        }
    }
}
