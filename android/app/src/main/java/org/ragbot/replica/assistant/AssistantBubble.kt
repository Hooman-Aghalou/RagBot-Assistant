package org.ragbot.replica.assistant

import android.os.SystemClock
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val DockGreen = Color(0xFF103C29)
internal val Mint = Color(0xFF8EE6BD)
internal val Amber = Color(0xFFFCD34D)

@Composable
internal fun VoiceOrb(
    voice: Dictation,
    waiting: Boolean,
    enabled: Boolean,
    start: () -> Unit,
    toggle: () -> Unit,
) {
    val recording = voice.phase == VoicePhase.Recording
    var fraction by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(recording) {
        while (recording) {
            fraction = ((SystemClock.elapsedRealtime() - voice.startedAt) / RECORDING_LIMIT_MS.toFloat())
                .coerceIn(0f, 1f)
            delay(60)
        }
        fraction = 0f
    }
    val pulse by rememberInfiniteTransition(label = "orb").animateFloat(
        initialValue = .45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (recording) 620 else 1500), RepeatMode.Reverse),
        label = "halo",
    )
    Canvas(
        Modifier.size(60.dp).voiceTarget("assistant-bubble", "دستیار صوتی", enabled, voice, start, toggle)
    ) {
        val rim = if (waiting && !recording) Amber else Mint
        val radius = size.minDimension * .39f
        val ring = size.minDimension * .47f
        drawCircle(rim.copy(alpha = .32f * pulse), ring, style = Stroke(2.dp.toPx()))
        drawCircle(Brush.linearGradient(listOf(Color(0xFF26B975), DockGreen)), radius)
        drawCircle(rim, radius, style = Stroke(1.7.dp.toPx()))
        if (recording) {
            val color = if (fraction < .83f) Mint else Amber
            drawArc(
                color, -90f, 360f * (1f - fraction), false,
                topLeft = center - Offset(ring, ring),
                size = Size(ring * 2, ring * 2),
                style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        val face = Size(radius * 1.24f, radius * .95f)
        drawRoundRect(
            Color(0xFF124935), center - Offset(face.width / 2, face.height / 2),
            face, CornerRadius(radius * .35f),
        )
        for (x in listOf(-.24f, .24f)) {
            drawOval(
                Color.White,
                center + Offset((x - .077f) * radius, -radius * .22f),
                Size(radius * .154f, radius * .39f * if (pulse < .47f) .35f else 1f),
            )
        }
    }
}

@Composable
internal fun VoiceMic(voice: Dictation, enabled: Boolean, start: () -> Unit) {
    val listening = voice.phase == VoicePhase.Recording
    Canvas(
        Modifier.size(40.dp).voiceTarget(
            "assistant-mic", "میکروفون", enabled, voice, start, accessibleTap = {
                if (listening) voice.stopRecording() else start()
            }, tap = {},
        )
    ) {
        val color = if (listening) Amber else if (enabled) Mint else Color(0xFF90A59A)
        val u = size.width / 40
        fun point(x: Int, y: Int) = Offset(x * u, y * u)
        drawRoundRect(color, point(17, 10), Size(6 * u, 12 * u), CornerRadius(3 * u))
        drawArc(color, 0f, 180f, false, point(13, 14), Size(14 * u, 12 * u), style = Stroke(2 * u))
        drawLine(color, point(20, 26), point(20, 31), 2 * u, StrokeCap.Round)
        drawLine(color, point(17, 31), point(23, 31), 2 * u, StrokeCap.Round)
    }
}

@Composable
private fun Modifier.voiceTarget(
    tag: String,
    label: String,
    enabled: Boolean,
    voice: Dictation,
    start: () -> Unit,
    tap: () -> Unit,
    accessibleTap: () -> Unit = tap,
): Modifier {
    val currentStart by rememberUpdatedState(start)
    val currentTap by rememberUpdatedState(tap)
    return testTag(tag)
        .semantics {
            role = Role.Button
            contentDescription = label
            if (tag == "assistant-mic" && !enabled && voice.phase != VoicePhase.Recording) disabled()
            onClick {
                accessibleTap()
                true
            }
        }
        .pointerInput(voice) {
            detectTapGestures(onPress = {
                coroutineScope {
                    var held = false
                    val hold = launch {
                        delay(150)
                        held = true
                        currentStart()
                    }
                    val released = tryAwaitRelease()
                    hold.cancel()
                    if (held) {
                        if (released) voice.stopRecording() else voice.discard()
                    } else if (released) {
                        currentTap()
                    }
                }
            })
        }
}

@Composable
internal fun DockButton(label: String, tag: String, action: () -> Unit, description: String = label) {
    Box(
        Modifier.defaultMinSize(minHeight = 32.dp, minWidth = 34.dp)
            .testTag(tag).clickable(role = Role.Button, onClick = action)
            .semantics { contentDescription = description }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Mint)
    }
}

/** Moves the dock out of the way while the agent is driving and restores it afterwards. */
internal fun stepAside(state: AssistantPanelState) {
    val moved = AssistantClient.lastObservation()?.screen.let { it != null && it != state.startScreen }
    if (state.history.busy && moved && state.open) {
        state.open = false
        state.autoClosed = true
    } else if (!state.history.busy && state.autoClosed) {
        state.open = true
        state.autoClosed = false
    }
}
