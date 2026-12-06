package org.ragbot.replica.bridge

import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ragbot.replica.MainActivity
import org.ragbot.replica.assistant.AssistantOverlay
import org.ragbot.replica.assistant.AssistantPanelState
import org.ragbot.replica.assistant.PanelHistory
import org.ragbot.replica.assistant.SpeechClient
import org.ragbot.replica.assistant.speechOrigin

@RunWith(AndroidJUnit4::class)
class AssistantDictationTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test
    fun readinessRecoversAndStartsWithTheMicrophoneOff() = withPanel { stub, _ ->
        ui.onNodeWithTag("assistant-mic").assertIsNotEnabled()
        stub.healthy = true
        waitForMic(true, 35_000)
        ui.onNodeWithTag("assistant-state").assertTextContains("میکروفون خاموش")
        assertEquals(0, stub.uploads.get())
    }

    @Test
    fun mouseClicksStartAndStopAndDiscardSendsNoTurn() = withPanel { stub, app ->
        ready(stub, app)
        val mic = ui.onNodeWithTag("assistant-mic")
        mic.performMouseInput { click() }
        waitForRecording()
        Thread.sleep(800)
        mic.performMouseInput { click() }
        waitForMicOff()
        assertFalse(AssistantPanelState.sending)
        assertEquals(null, AssistantPanelState.pendingTranscript)

        val uploads = stub.uploads.get()
        val orb = ui.onNodeWithTag("assistant-bubble")
        orb.performMouseInput { click() }
        waitForRecording()
        ui.onNodeWithTag("assistant-voice-discard").performMouseInput { click() }
        waitForMicOff()
        assertEquals(uploads, stub.uploads.get())
        assertFalse(AssistantPanelState.sending)
        assertEquals(null, AssistantPanelState.pendingTranscript)
    }

    @Test
    fun theOrbStopsAtOneMinuteWithoutASecondClick() = withPanel { stub, app ->
        ready(stub, app)
        val orb = ui.onNodeWithTag("assistant-bubble")
        orb.performMouseInput { click() }
        waitForRecording()
        val started = SystemClock.elapsedRealtime()
        ui.onNodeWithTag("assistant-timer").assertTextContains("۰۱:۰۰", substring = true)
        Thread.sleep(13_000)
        ui.onNodeWithTag("assistant-state").assertTextContains("میکروفون روشن")
        waitForMicOff(timeout = 55_000)
        val duration = SystemClock.elapsedRealtime() - started
        assertTrue("expected a one-minute capture, got ${duration}ms", duration in 57_000..66_000)
        assertFalse(AssistantPanelState.sending)
    }

    private fun ready(stub: SpeechStub, app: ActivityScenario<MainActivity>) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            instrumentation.targetContext.packageName,
            Manifest.permission.RECORD_AUDIO,
        )
        stub.healthy = true
        app.moveToState(Lifecycle.State.CREATED).moveToState(Lifecycle.State.RESUMED)
        waitForMic(true)
    }

    private fun waitForRecording() = waitForState("میکروفون روشن")
    private fun waitForMicOff(timeout: Long = 5_000) = waitForState("میکروفون خاموش", timeout)

    private fun waitForState(text: String, timeout: Long = 5_000) {
        ui.waitUntil(timeout) {
            ui.onAllNodes(hasTestTag("assistant-state") and androidx.compose.ui.test.hasText(text, substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithTag("assistant-state").assertIsDisplayed()
    }

    private fun waitForMic(enabled: Boolean, timeout: Long = 5_000) =
        ui.waitUntil(timeout) {
            ui.onAllNodes(hasTestTag("assistant-mic") and isEnabled())
                .fetchSemanticsNodes()
                .isNotEmpty() == enabled
        }

    private fun withPanel(check: (SpeechStub, ActivityScenario<MainActivity>) -> Unit) {
        SpeechStub().use { stub ->
            ActivityScenario.launch(MainActivity::class.java).use { app ->
                val speech = SpeechClient(checkNotNull(speechOrigin("127.0.0.1:${stub.port}")))
                app.onActivity { activity ->
                    AssistantPanelState.available = true
                    AssistantPanelState.open = true
                    AssistantPanelState.history = PanelHistory()
                    AssistantPanelState.pendingTranscript = null
                    activity.setContent {
                        CompositionLocalProvider(
                            LocalLayoutDirection provides LayoutDirection.Rtl
                        ) {
                            AssistantOverlay(speech)
                        }
                    }
                }
                try {
                    check(stub, app)
                } finally {
                    app.onActivity {
                        AssistantPanelState.open = false
                        AssistantPanelState.pendingTranscript = null
                    }
                }
            }
        }
    }
}

/** Device-local provider. No audio leaves the emulator, and replies ignore the recorded signal. */
private class SpeechStub : Closeable {
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val port = server.localPort
    val uploads = AtomicInteger()
    @Volatile var healthy = false

    private val worker =
        thread(name = "speech-test-stub") {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val input = socket.getInputStream().buffered()
                        val route = input.line()
                        val headers =
                            generateSequence { input.line().takeIf(String::isNotEmpty) }.toList()
                        val upload = route.startsWith("POST /api/transcribe ")
                        if (upload) {
                            val size =
                                headers
                                    .single { it.startsWith("Content-Length:", ignoreCase = true) }
                                    .substringAfter(':')
                                    .trim()
                                    .toInt()
                            java.io.DataInputStream(input).readFully(ByteArray(size))
                            uploads.incrementAndGet()
                        }
                        val reply =
                            if (upload) """{"text":""}"""
                            else """{"status":"ok","model_loaded":$healthy}"""
                        val bytes = reply.toByteArray()
                        socket.getOutputStream().apply {
                            write(
                                "HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: ${bytes.size}\r\n\r\n"
                                    .toByteArray()
                            )
                            write(bytes)
                            flush()
                        }
                    }
                } catch (_: IOException) {
                    // Discarding a clip can close the client's socket before the response.
                }
            }
        }

    private fun BufferedInputStream.line(): String = buildString {
        while (true) {
            val next = read()
            if (next == -1 || next == 10) break
            if (next != 13) append(next.toChar())
        }
    }

    override fun close() {
        server.close()
        worker.join(6_000)
    }
}
