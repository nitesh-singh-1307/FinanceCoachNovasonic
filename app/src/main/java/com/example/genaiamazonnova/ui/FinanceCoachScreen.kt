// ui/FinanceCoachScreen.kt
package com.example.genaiamazonnova.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.example.genaiamazonnova.viewmodel.ChatMessage
import com.example.genaiamazonnova.viewmodel.FinanceViewModel

// ── Colour tokens ─────────────────────────────────────────────────────────────
private val GreenDark   = Color(0xFF1B5E20)
private val GreenMid    = Color(0xFF388E3C)
private val GreenLight  = Color(0xFFA5D6A7)
private val UserBubble  = Color(0xFF1565C0)
private val BotBubble   = Color(0xFF263238)
private val BgGradient  = Brush.verticalGradient(listOf(Color(0xFF0D1B0E), Color(0xFF1C2B1D)))

// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun FinanceCoachScreen(viewModel: FinanceViewModel) {
    val state by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()

    // Auto-scroll to latest message
    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty())
            listState.animateScrollToItem(state.messages.lastIndex)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgGradient)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {

            // ── Header ───────────────────────────────────────────────────
            Header()

            // ── Chat list ────────────────────────────────────────────────
            LazyColumn(
                state   = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                items(state.messages, key = { it.id }) { msg ->
                    ChatBubble(message = msg)
                }
            }

            // ── Waveform + status ────────────────────────────────────────
            WaveformBar(
                amplitude  = state.amplitude,
                isListening = state.isListening,
                isSpeaking  = state.isSpeaking,
                statusText  = state.statusText
            )

            // ── Mic button ───────────────────────────────────────────────
            MicButton(
                isListening  = state.isListening,
                micEnabled   = state.micEnabled,
                onClick      = viewModel::toggleListening
            )

            Spacer(Modifier.height(24.dp))
        }
    }
}

// ── Header ────────────────────────────────────────────────────────────────────
@Composable
private fun Header() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("💰", fontSize = 28.sp)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                "Finance Coach",
                color      = Color.White,
                fontSize   = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Powered by Amazon Nova",
                color    = GreenLight,
                fontSize = 12.sp
            )
        }
        Spacer(Modifier.weight(1f))
        // AWS badge
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF232F3E)
        ) {
            Text(
                "  AWS ⚡  ",
                color    = Color(0xFFFF9900),
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
    }
    HorizontalDivider(color = GreenDark, thickness = 0.5.dp)
}

// ── Chat bubble ───────────────────────────────────────────────────────────────
@Composable
private fun ChatBubble(message: ChatMessage) {
    val isSystem = !message.isUser && message.text.startsWith("📅") || message.text.startsWith("✅")

    Row(
        modifier  = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start
    ) {
        if (!message.isUser) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(GreenMid),
                contentAlignment = Alignment.Center
            ) { Text("🤖", fontSize = 16.sp) }
            Spacer(Modifier.width(6.dp))
        }

        Surface(
            shape = RoundedCornerShape(
                topStart    = if (message.isUser) 16.dp else 4.dp,
                topEnd      = 16.dp,
                bottomStart = 16.dp,
                bottomEnd   = if (message.isUser) 4.dp else 16.dp
            ),
            color = when {
                isSystem       -> Color(0xFF1A3A1A)
                message.isUser -> UserBubble
                else           -> BotBubble
            },
            modifier = Modifier.widthIn(max = 280.dp)
        ) {
            if (message.isLoading) {
                LoadingDots()
            } else {
                Text(
                    text     = message.text,
                    color    = if (isSystem) GreenLight else Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

// ── Animated waveform ─────────────────────────────────────────────────────────
@Composable
private fun WaveformBar(
    amplitude: Float,
    isListening: Boolean,
    isSpeaking: Boolean,
    statusText: String
) {
    val barCount = 20
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(barCount) { index ->
                val animBase = if (isListening || isSpeaking) {
                    val phase = (index.toFloat() / barCount * Math.PI * 2).toFloat()
                    val wave  = (Math.sin((phase + System.currentTimeMillis() / 200.0))).toFloat()
                    (0.15f + amplitude * 0.8f + wave * amplitude * 0.4f).coerceIn(0.05f, 1f)
                } else 0.1f

                val height by animateFloatAsState(
                    targetValue  = animBase * 40f,
                    animationSpec = tween(80)
                )
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(height.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            when {
                                isSpeaking  -> Color(0xFFFF9900)
                                isListening -> GreenLight
                                else        -> Color(0xFF37474F)
                            }
                        )
                )
            }
        }
        Text(statusText, color = Color.Gray, fontSize = 12.sp)
    }
}

// ── Mic button ────────────────────────────────────────────────────────────────
@Composable
private fun MicButton(
    isListening: Boolean,
    micEnabled: Boolean,
    onClick: () -> Unit
) {
    val scale by animateFloatAsState(
        if (isListening) 1.12f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy)
    )

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Button(
            onClick  = onClick,
            enabled  = micEnabled,
            shape    = CircleShape,
            colors   = ButtonDefaults.buttonColors(
                containerColor = if (isListening) Color(0xFFB71C1C) else GreenMid
            ),
            modifier = Modifier
                .size((72 * scale).dp)
        ) {
            Text(
                if (isListening) "⏹" else "🎙",
                fontSize = 24.sp
            )
        }
    }
}

// ── Typing indicator ─────────────────────────────────────────────────────────
@Composable
private fun LoadingDots() {
    val dots = listOf(0, 150, 300)
    Row(
        modifier = Modifier.padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        dots.forEach { delay ->
            val anim = rememberInfiniteTransition()
            val y by anim.animateFloat(
                initialValue = 0f, targetValue = -6f,
                animationSpec = infiniteRepeatable(
                    tween(400, delayMillis = delay, easing = FastOutSlowInEasing),
                    RepeatMode.Reverse
                )
            )
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .offset(y = y.dp)
                    .clip(CircleShape)
                    .background(GreenLight)
            )
        }
    }
}
