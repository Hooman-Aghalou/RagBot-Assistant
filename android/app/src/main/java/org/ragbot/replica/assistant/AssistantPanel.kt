package org.ragbot.replica.assistant

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ragbot.replica.BuildConfig

private data class VoiceUpdate(val conversation: String, val phase: String, val text: String, val elapsed: Long)

/** A voice dock on the replica's own window. The bank's confirmation still belongs to that window. */
@Composable
internal fun AssistantOverlay(
    speech: SpeechClient? = remember { speechOrigin(BuildConfig.ASR_URL)?.let { SpeechClient(it) } },
) {
    val state = AssistantPanelState
    if (!state.available) return
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val updates = remember { Channel<VoiceUpdate>(Channel.UNLIMITED) }
    val voice = remember(speech) {
        Dictation(context.applicationContext, speech, scope) { phase, text, elapsed ->
            updates.trySend(VoiceUpdate(state.conversationId, phase, text, elapsed))
        }
    }
    LaunchedEffect(updates) {
        withContext(Dispatchers.IO) {
            for ((conversation, phase, text, elapsed) in updates) {
                try {
                    AssistantClient.reportVoice(conversation, phase, text, elapsed)
                } catch (_: IOException) {
                    // Recording and sending the turn can work even if the viewer is unavailable.
                }
            }
        }
    }
    LaunchedEffect(lifecycle, voice) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { voice.watchReadiness() }
    }
    DisposableEffect(lifecycle, voice) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) voice.discard()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            voice.discard()
        }
    }

    var permissionPending by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionPending = false
        voice.discard(
            if (granted) "برای ضبط، روی دستیار بزنید."
            else "برای ضبط، دسترسی به میکروفون را فعال کنید."
        )
    }

    val history = state.history
    val verifications by ReviewVerification.delivered.collectAsState()
    LaunchedEffect(state.open, verifications) { if (state.open || verifications > 0) refresh(state) }
    LaunchedEffect(history.busy, state.sending) {
        while (state.history.busy || state.sending) {
            delay(POLL_MS)
            refresh(state)
            stepAside(state)
        }
        stepAside(state)
    }
    val view = LocalView.current
    LaunchedEffect(history.questionId, state.open) {
        if (state.open && history.fields.isNotEmpty()) {
            delay(SETTLE_MS)
            bringIntoView(view, history.fields)
        }
    }

    val canRecord = voice.ready && !voice.coolingDown && !permissionPending && !history.busy && !state.sending
    val startRecording = {
        val current = state.history
        val conversation = state.conversationId
        if (canRecord && voice.phase == null && !state.sending) {
            state.open = true
            state.autoClosed = false
            state.error = null
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                voice.start(
                    isCurrent = {
                        lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                            state.open && state.conversationId == conversation && !state.sending &&
                            !state.history.busy && state.history.questionId == current.questionId
                    },
                    submit = { text ->
                        state.pendingTranscript = text
                        act(state, scope, call = { send(state, text, null) })
                    },
                )
            } else {
                permissionPending = true
                permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
    val toggle = {
        voice.discard()
        state.open = !state.open
        state.autoClosed = false
    }

    val recording = voice.phase == VoicePhase.Recording
    val canStop = recording || voice.phase == VoicePhase.Starting
    val canStart = canRecord && voice.phase == null
    val clickMic = { if (canStop) voice.stopRecording() else startRecording() }
    val clickOrb = {
        if (canStop || canStart) clickMic()
        else if (!state.open) toggle()
    }
    var elapsedMs by remember { mutableLongStateOf(0) }
    LaunchedEffect(voice.phase) {
        while (voice.phase == VoicePhase.Recording) {
            elapsedMs = (SystemClock.elapsedRealtime() - voice.startedAt).coerceIn(0, RECORDING_LIMIT_MS)
            delay(100)
        }
        if (voice.phase != VoicePhase.Transcribing) elapsedMs = 0
    }

    val density = LocalDensity.current
    val bottom = 10.dp + with(density) { state.homeBarHeight.toDp() }
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = bottom)
                .widthIn(max = 480.dp)
                .then(if (state.open) Modifier.fillMaxWidth() else Modifier)
                .testTag("assistant-dock")
                .onGloballyPositioned {
                    if (state.open) {
                        state.covered = it.findRootCoordinates().size.height - it.boundsInRoot().top.toInt()
                        state.dockHeight = it.size.height + with(density) { 20.dp.roundToPx() }
                    }
                },
            shape = RoundedCornerShape(22.dp),
            color = if (state.open) DockGreen else Color.Transparent,
            contentColor = Color(0xFFECFDF5),
            shadowElevation = if (state.open) 8.dp else 0.dp,
        ) {
            Row(
                Modifier.padding(if (state.open) 6.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VoiceOrb(voice, history.questionId != null, elapsedMs, clickOrb)
                if (state.open) {
                    VoiceCaption(
                        state, voice, elapsedMs, canStart || canStop, clickMic, toggle,
                        pair = {
                            val conversation = state.conversationId
                            scope.launch {
                                try {
                                    val link = withContext(Dispatchers.IO) { AssistantClient.procedureLink(conversation) }
                                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
                                        ClipData.newPlainText("همراه مرورگر", link)
                                    )
                                    Toast.makeText(context, "پیوند همراه کپی شد.", Toast.LENGTH_SHORT).show()
                                } catch (_: IOException) {
                                    state.error = "پیوند همراه در دسترس نیست."
                                }
                            }
                        },
                        cancel = { act(state, scope, call = AssistantClient::cancel) },
                        select = { option -> act(state, scope, call = { send(state, null, option) }) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceCaption(
    state: AssistantPanelState,
    voice: Dictation,
    elapsedMs: Long,
    micEnabled: Boolean,
    clickMic: () -> Unit,
    minimize: () -> Unit,
    pair: () -> Unit,
    cancel: () -> Unit,
    select: (PanelOption) -> Unit,
    modifier: Modifier,
) {
    val history = state.history
    val phase = voice.phase
    val idle = phase == null && !history.busy && !state.sending
    val message = state.pendingTranscript ?: history.lines.lastOrNull()?.text
    val feedback = state.error ?: voice.status
    val status = when (phase) {
        VoicePhase.Starting -> "در حال آماده‌کردن میکروفون"
        VoicePhase.Recording -> "میکروفون روشن"
        VoicePhase.Transcribing -> "در حال تبدیل صدا به متن"
        null -> when {
            history.busy || state.sending -> "در حال آماده‌سازی"
            history.questionId != null -> "میکروفون خاموش · منتظر پاسخ شما"
            else -> STATE_WORDS[history.shownState]?.let { "میکروفون خاموش · $it" } ?: "میکروفون خاموش"
        }
    }
    Column(modifier.padding(end = 4.dp).testTag("assistant-panel")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                status,
                Modifier.weight(1f).testTag("assistant-state"),
                color = if (history.questionId != null && idle) Amber else Mint,
                style = MaterialTheme.typography.labelSmall,
            )
            DockButton("همراه مرورگر", "assistant-pair", pair)
            DockButton("×", "assistant-minimize", minimize, description = "بستن دستیار")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                message ?: feedback
                    ?: if (voice.ready) "برای شروع و پایان ضبط، روی دستیار بزنید." else "سرویس گفتار در دسترس نیست.",
                Modifier.weight(1f).testTag("assistant-caption").semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${recordingTime(elapsedMs)} / ${recordingTime(RECORDING_LIMIT_MS)}",
                Modifier.testTag("assistant-timer"),
                style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
                color = Mint,
            )
            VoiceMic(voice, micEnabled, clickMic)
        }
        if (message != null && feedback != null) {
            Text(
                feedback,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = Mint,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        if (phase != null) {
            DockButton("حذف ضبط", "assistant-voice-discard", { voice.discard("ضبط حذف شد.") })
        } else if (history.canCancel && (history.busy ||
                (!state.sending && history.options.none { it.ref == "cancel" }))
        ) {
            DockButton("لغو کار", "assistant-cancel", cancel)
        }
        if (history.options.isNotEmpty() && !history.busy) {
            FlowRow(
                Modifier.heightIn(max = 104.dp).verticalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                history.options.forEachIndexed { index, option ->
                    OutlinedButton(
                        { select(option) }, Modifier.testTag("assistant-option-$index"), enabled = idle,
                        border = BorderStroke(1.dp, Mint.copy(alpha = .4f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Mint),
                    ) {
                        Text(
                            option.label,
                            style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.ContentOrLtr),
                        )
                    }
                }
            }
        }
    }
}

private fun recordingTime(millis: Long): String {
    val seconds = millis / 1000
    val timestamp = (seconds / 60).toString().padStart(2, '0') + ":" +
        (seconds % 60).toString().padStart(2, '0')
    return timestamp.map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")
}

/** Sends the user's words, or an option of the pending question, noting where the app was. */
private fun send(state: AssistantPanelState, text: String?, option: PanelOption?) {
    state.startScreen = AssistantClient.lastObservation()?.screen
    AssistantClient.send(state.conversationId, text, option, state.history.questionId)
}

/**
 * Runs one call off the main thread, then reloads the conversation; a failure is shown, not thrown.
 */
private fun act(
    state: AssistantPanelState,
    scope: CoroutineScope,
    call: () -> Unit,
    onSuccess: () -> Unit = {},
) {
    state.pendingCalls++
    state.error = null
    scope.launch {
        try {
            withContext(Dispatchers.IO) { call() }
            onSuccess()
        } catch (error: IOException) {
            state.error = "انجام نشد: ${error.message}"
        } catch (error: IllegalStateException) {
            state.error = "اتصال برنامه به دستیار هنوز برقرار نشده است."
        } finally {
            try {
                refresh(state)
            } finally {
                state.pendingCalls--
            }
        }
    }
}

/** Reloads the conversation from the backend; a failure leaves what is shown. */
private suspend fun refresh(state: AssistantPanelState) {
    try {
        val history = withContext(Dispatchers.IO) { AssistantClient.history(state.conversationId) }
        val lastUser = history.lines.indexOfLast { it.fromUser }
        if (!history.busy && lastUser >= 0 && lastUser < history.lines.lastIndex &&
            history.lines[lastUser].text == state.pendingTranscript
        ) state.pendingTranscript = null
        state.history = history
    } catch (error: IOException) {
        state.error = "دستیار در دسترس نیست."
    }
}

/**
 * Scrolls the page behind the box so the first asked field it shows sits at the top of the part
 * above the box. The fields come with the question; a page without one of them is left as it is.
 */
private fun bringIntoView(view: View, fields: List<String>) {
    val root = (view as? RootForTest)?.semanticsOwner?.rootSemanticsNode ?: return
    val nodes =
        generateSequence(listOf(root)) { level -> level.flatMap { it.children }.ifEmpty { null } }
            .flatten()
    val field =
        fields.firstNotNullOfOrNull { ref ->
            nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == ref }
        } ?: return
    val page =
        generateSequence(field.parent) { it.parent }
            .firstOrNull { SemanticsActions.ScrollBy in it.config }
    // The field's own place, not its shown part: a field out of view shows nothing.
    val by =
        field.positionInRoot.y -
            (page ?: return).boundsInRoot.top -
            MARGIN_DP * view.resources.displayMetrics.density
    page.config[SemanticsActions.ScrollBy].action?.invoke(0f, by)
}

private const val POLL_MS = 700L
private const val SETTLE_MS = 300L
private const val MARGIN_DP = 16
