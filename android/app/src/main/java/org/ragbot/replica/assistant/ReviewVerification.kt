package org.ragbot.replica.assistant

import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Associates a visible review with the bridge command that prepared this visit to the page. */
internal object ReviewVerification {
    private var screen: String? = null
    private var command: String? = null
    private val pending = ConcurrentLinkedQueue<String>()
    private val reports = MutableStateFlow(0)
    val delivered = reports.asStateFlow()

    @Synchronized
    fun pageChanged(next: String) {
        if (screen == next) return
        screen = next
        command = null
    }

    @Synchronized
    fun reviewShown(review: String, commandId: String) {
        if (screen == review) command = commandId
    }

    /** Called only after the existing user action returned a successful mock result. */
    @Synchronized
    fun succeeded(page: String) {
        if (screen != page) return
        command?.let { pending.add(it) }
        command = null
    }

    /** Sends evidence from the existing background poller. A settling review can be retried. */
    fun reportPending() {
        val review = pending.peek() ?: return
        if (AssistantClient.reportVerification(review)) {
            pending.remove()
            reports.value += 1
        }
    }
}
