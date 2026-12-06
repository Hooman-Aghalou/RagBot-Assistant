package org.ragbot.replica.assistant

import java.io.IOException
import java.util.UUID
import org.ragbot.replica.BuildConfig
import org.ragbot.replica.Json
import org.ragbot.replica.MockDataError
import org.ragbot.replica.bridge.BridgeConfig
import org.ragbot.replica.bridge.ContractJson
import org.ragbot.replica.bridge.Observation

/*
 * The assistant panel's three calls of contracts/openapi/assistant_mobile.json: a message (or an
 * option), the conversation's history, and cancel. Called by AssistantPanel, off the main thread.
 * The address is the build's development address. It carries no credentials, and nothing it sends
 * can confirm, submit or pay: the backend only prepares, and the user confirms on the app's review.
 */
internal data class PanelLine(val fromUser: Boolean, val text: String)

internal data class PanelOption(val ref: String, val label: String)

/** The lines and the current question or task, as needed by the voice dock. */
internal data class PanelHistory(
    val busy: Boolean = false,
    val lines: List<PanelLine> = emptyList(),
    val questionId: String? = null,
    val options: List<PanelOption> = emptyList(),
    val fields: List<String> = emptyList(), // the form fields the question asks, on the screen behind
    val taskState: String? = null,
) {
    /** The state to show: a pending question means the task waits for the user. */
    val shownState
        get() = if (questionId != null) "clarifying" else taskState

    val canCancel
        get() = busy || questionId != null || taskState == "ready_for_user" || taskState == "paused"
}

internal object AssistantClient {
    fun procedureLink(conversationId: String): String {
        val result = call("POST", "/procedure/pair", "{}", conversationId)
        val token = Json.parse("pair", result).str("token")
        return "${BuildConfig.BRIDGE_BACKEND.trimEnd('/')}/procedure/#pair=$token"
    }

    fun reportVoice(conversationId: String, phase: String, text: String, elapsed: Long) {
        val body = """{"phase":"$phase","text":${ContractJson.quote(text)},"elapsed_ms":$elapsed}"""
        call("POST", "/procedure/voice", body, conversationId)
    }

    fun reportVerification(command: String): Boolean {
        val body = """{"review_command_id":${ContractJson.quote(command)}}"""
        return try {
            call("POST", "/procedure/verified", body, timeout = 900)
            true
        } catch (error: HttpFailure) {
            when (error.status) {
                404 -> true // This review is no longer an open assistant task.
                409 -> false // Command result arrived while the graph was finishing the review.
                else -> throw error
            }
        }
    }

    /** POST /assistant/v1/messages with the user's words, or the option the user picked. */
    fun send(conversationId: String, message: String?, option: PanelOption?, questionId: String?) {
        val seen = checkNotNull(lastObservation()) { "The bridge loop has not observed the app yet" }
        call("POST", "/assistant/v1/messages", requestBody(conversationId, message, option, questionId, seen))
    }

    /** GET /assistant/v1/history for the conversation. */
    fun history(conversationId: String): PanelHistory =
        parseHistory(call("GET", "/assistant/v1/history?conversation_id=$conversationId", null))

    /** POST /assistant/v1/sessions/{session_id}/cancel. */
    fun cancel() {
        try {
            call("POST", "/assistant/v1/sessions/${BridgeConfig.SESSION_ID}/cancel", null)
        } catch (error: HttpFailure) {
            // The task may finish between the last history poll and the tap.
            if (!alreadyIdle(error.status, error.body)) throw error
        }
    }

    internal fun alreadyIdle(status: Int, body: String): Boolean =
        status == 409 && try {
            Json.parse("cancel", body).str("detail") == "nothing_to_cancel"
        } catch (_: MockDataError) {
            false
        }

    private class HttpFailure(val status: Int, val body: String) : IOException("HTTP $status $body")

    /** The loop's latest observation, or null before the loop has reported. */
    fun lastObservation(): Observation? = org.ragbot.replica.bridge.CommandPoller.lastObservation

    /** A conversation request as the contract writes it: exactly one of message or selection. */
    fun requestBody(
        conversationId: String,
        message: String?,
        option: PanelOption?,
        questionId: String?,
        observation: Observation,
    ): String {
        val q = ContractJson::quote
        val said =
            if (option != null) "\"selection\":{\"question_id\":${q(questionId.orEmpty())},\"ref\":${q(option.ref)}}"
            else "\"message\":${q(checkNotNull(message))}"
        return listOf(
                "\"request_id\":${q(UUID.randomUUID().toString())}",
                "\"conversation_id\":${q(conversationId)}",
                "\"session_id\":${q(BridgeConfig.SESSION_ID)}",
                "\"device_id\":${q(BridgeConfig.DEVICE_ID)}",
                "\"user_context\":{\"user_ref\":\"synthetic-user\",\"locale\":\"fa-IR\"}",
                said,
                "\"observation\":${ContractJson.write(observation)}",
            )
            .joinToString(",", "{", "}")
    }

    /** Reads the history reply for the caption, including any question and its options. */
    fun parseHistory(reply: String): PanelHistory {
        val root = Json.parse("history", reply)
        val current = root["current"]
        val question = !current.isNull && current.str("kind") == "clarification"
        return PanelHistory(
            busy = root.bool("busy"),
            lines = root.list("messages") { PanelLine(it.str("from") == "user", it.str("text")) },
            questionId = if (question) current.str("question_id") else null,
            options =
                if (question) current.list("options") { PanelOption(it.str("ref"), it.str("label")) }
                else emptyList(),
            fields = if (question && current.has("fields")) current.strings("fields") else emptyList(),
            taskState = if (!current.isNull && current.has("task_state")) current.str("task_state") else null,
        )
    }

    private fun call(
        method: String,
        path: String,
        body: String?,
        conversation: String? = null,
        timeout: Int = if (conversation == null) TIMEOUT_MS else 900,
    ): String {
        val connection = BridgeConfig.connection(path)
        try {
            connection.requestMethod = method
            connection.connectTimeout = timeout
            connection.readTimeout = timeout
            if (conversation != null) connection.setRequestProperty("X-Procedure-Conversation", conversation)
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            if (connection.responseCode == 204) return ""
            if (connection.responseCode != 200) {
                val reason = connection.errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
                throw HttpFailure(connection.responseCode, reason)
            }
            return connection.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private const val TIMEOUT_MS = 10_000
}
