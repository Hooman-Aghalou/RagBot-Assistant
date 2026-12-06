package org.ragbot.replica.assistant

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class VoicePhase {
    Starting,
    Recording,
    Transcribing,
}

internal const val RECORDING_LIMIT_MS = 12_000L

internal class Dictation(
    private val context: Context,
    private val speech: SpeechClient?,
    private val scope: CoroutineScope,
    private val report: (String, String, Long) -> Unit,
) {
    var ready by mutableStateOf(false)
        private set

    var phase by mutableStateOf<VoicePhase?>(null)
        private set

    var status by mutableStateOf<String?>(null)
        private set

    var coolingDown by mutableStateOf(false)
        private set
    var startedAt by mutableStateOf(0L)
        private set

    private var operation: Job? = null
    private var stop: CompletableDeferred<Unit>? = null
    @OptIn(ExperimentalCoroutinesApi::class)
    private val recorderThread = Dispatchers.IO.limitedParallelism(1)

    suspend fun watchReadiness() {
        if (speech == null) return
        try {
            while (true) {
                ready = speech.ready()
                delay(30_000)
            }
        } finally {
            ready = false
        }
    }

    fun start(isCurrent: () -> Boolean, submit: (String) -> Unit) {
        if (!ready || coolingDown || operation != null) return
        status = null
        val provider = checkNotNull(speech)
        val finish = CompletableDeferred<Unit>()
        stop = finish
        phase = VoicePhase.Starting
        operation =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                var clip: File? = null
                var recorder: MediaRecorder? = null
                try {
                    startedAt = withContext(recorderThread) {
                        val file = File.createTempFile("dictation-", ".m4a", context.cacheDir)
                        clip = file
                        val capture = newRecorder()
                        recorder = capture
                        capture.apply {
                            setOnErrorListener { _, _, _ ->
                                scope.launch {
                                    if (stop === finish)
                                        discard("ضبط صدا انجام نشد. دوباره تلاش کنید.")
                                }
                            }
                            setAudioSource(MediaRecorder.AudioSource.MIC)
                            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                            setAudioChannels(1)
                            setAudioSamplingRate(16_000)
                            setAudioEncodingBitRate(48_000)
                            setOutputFile(file.absolutePath)
                            prepare()
                            start()
                            maxAmplitude // Start measuring the input delivered to this recording.
                        }
                        SystemClock.elapsedRealtime()
                    }
                    phase = VoicePhase.Recording
                    report("recording", "", 0)
                    val hasSignal = withContext(recorderThread) {
                        val capture = checkNotNull(recorder)
                        var signal = false
                        val remaining = RECORDING_LIMIT_MS - (SystemClock.elapsedRealtime() - startedAt)
                        withTimeoutOrNull(remaining) {
                            while (!signal && !finish.isCompleted) {
                                withTimeoutOrNull(300) { finish.await() }
                                signal = capture.maxAmplitude > 0
                            }
                            finish.await()
                        }
                        signal = signal || capture.maxAmplitude > 0
                        capture.stop()
                        capture.release()
                        recorder = null
                        signal
                    }
                    if (!hasSignal) {
                        status = "صدایی به برنامه نرسید. ورودی میکروفون را بررسی کنید."
                        report("empty", "", 0)
                        return@launch
                    }
                    phase = VoicePhase.Transcribing
                    report("transcribing", "", (SystemClock.elapsedRealtime() - startedAt).coerceAtMost(RECORDING_LIMIT_MS))
                    val file = checkNotNull(clip)
                    val result = provider.transcribe(file)
                    if (stop !== finish) return@launch
                    if (!isCurrent()) {
                        report("discarded", "", 0)
                        return@launch
                    }
                    if (result is SpeechResult.Transcript) {
                        report("transcript", result.text, 0)
                        submit(result.text)
                        return@launch
                    }
                    report(if (result == SpeechResult.Empty) "empty" else "error", "", 0)
                    status =
                        when (result) {
                            is SpeechResult.Transcript -> null
                            is SpeechResult.Busy -> {
                                if (result.retryAfterMillis > 0) {
                                    coolingDown = true
                                    scope.launch {
                                        delay(result.retryAfterMillis)
                                        coolingDown = false
                                    }
                                }
                                "سرویس گفتار شلوغ است. کمی بعد دوباره ضبط کنید."
                            }
                            SpeechResult.Empty -> "گفتاری پیدا نشد. دوباره ضبط کنید."
                            SpeechResult.Timeout -> "زمان تبدیل صدا تمام شد. دوباره ضبط کنید."
                            SpeechResult.Unavailable ->
                                "تبدیل صدا انجام نشد. اتصال را بررسی کنید و دوباره ضبط کنید."
                        }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) {
                    recordError()
                } catch (_: RuntimeException) {
                    recordError()
                } finally {
                    try {
                        withContext(NonCancellable + recorderThread) {
                            try {
                                recorder?.release()
                            } finally {
                                clip?.delete()
                            }
                        }
                    } finally {
                        stop = null
                        phase = null
                        operation = null
                    }
                }
            }
    }

    fun stopRecording() {
        when (phase) {
            VoicePhase.Starting -> discard()
            VoicePhase.Recording -> stop?.complete(Unit)
            else -> Unit
        }
    }

    fun discard(message: String? = null) {
        if (stop != null) report("discarded", "", 0)
        stop = null
        status = message
        operation?.cancel()
    }

    private fun recordError() {
        if (stop == null) return
        status = "ضبط صدا انجام نشد. دوباره تلاش کنید."
        report("error", "", 0)
    }

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
}
