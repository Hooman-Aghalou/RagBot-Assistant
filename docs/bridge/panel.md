# The assistant panel

The Android replica uses a voice dock for requests, answers and corrections. The
[agent](agent.md) still prepares tasks through the bridge in the replica's own window. The
user's tap on the banking app's final verification control is the only way to authorize a
mock transaction.

## Android voice dock

| Control | What it does |
|---|---|
| Assistant orb | Click to open the dock and start recording. Click again to stop and send one transcribed turn. On first use, grant microphone permission and click again. |
| **میکروفون** | Click to start or stop recording from the centered dock. Capture automatically ends after 60 seconds. The microphone stays off during transcription and while the assistant waits for an answer. |
| Caption | Shows the transcript as the turn starts, then the current reply or question. The dock steps aside when the agent drives to another screen and reopens when it is done. |
| Answer choices | The current choices appear under the caption. Click one to answer the pending question. |
| **حذف ضبط** | Discards the active recording or pending transcription. A discarded or empty clip sends no turn. |
| **لغو کار** | Cancels the active task separately from the recording. A command already sent stays applied. |
| **همراه مرورگر** | Copies a link for this conversation's browser viewer. |

The support menu still opens the assistant beside the chatbot. The dock uses the app's own
window and leaves room above it for the banking controls. When a question names a field,
the app brings it into view above the dock.

## Procedure Studio

Start the demos with their existing commands.

```bash
./local/demo/start.sh web && ./local/demo/start.sh replica
```

Open the assistant in the replica, tap **همراه مرورگر**, and paste the copied link into the
desktop browser on the machine running the replica backend. The link opens the Persian
RTL Studio on the replica's port. For Android emulator audio, the existing
`DEMO_ENABLE_HOST_MIC=1` option enables the host microphone.

The Studio shows the microphone and its 60-second window, the current phase, the latest
transcript and reply, the current answer choices, and the timestamped outcomes reported by the replica bridge. The
Android link pairs the viewer to one session and conversation with a read-only token.
The token does not carry the Android session ID or grant any of the mobile API's writes.
The link and the 200 most recent events live in backend memory. A backend restart
invalidates the link. The Studio stops polling an expired link and asks you to copy a
fresh one with **همراه مرورگر**. If the connection drops temporarily, the Studio retries
with the current link.

After a successful result from the user-only final verification, the app reports the
command that opened that review. The backend marks that prepared task completed and the
Studio displays the timestamped result. Leaving the page clears that visit's association.
Declining or receiving a failed verification leaves the task uncompleted.

![Procedure Studio showing a pending card choice from the paired Android replica](procedure-studio.png)

## The calls

All three are in `contracts/openapi/assistant_mobile.json`. #159 added one optional field to the
clarification in `response.schema.json`: `fields`, the refs of the form fields the question asks.

| Call | Body or query | Answer |
|---|---|---|
| `POST /assistant/v1/messages` | `conversation_request.schema.json`: the app's conversation ID, the session and device, the synthetic user, **exactly one of** `message` or `selection` (`question_id` and the option's `ref`), and the app's current observation | A `status` response at once. The turn runs on a background thread. 409 `turn_in_progress`, `run_in_progress`, `unknown_option` or `stale_question`; 422 for a body outside the contract |
| `GET /assistant/v1/history?conversation_id=` | — | `{conversation_id, busy, messages: [{from, text}], current, steps: [{operation, screen, outcome}], agent_steps: [{thought, action, result}]}`. `agent_steps` are the agent's own steps for the request ([RA-4](react-agent.md#the-steps-in-the-panel)): the ReAct agent's Persian thought, tool and short masked result, or the workflow's nodes with the task state after each; the result is empty while the step runs. `current` is a contract response: `status` (the live task state while a turn runs), `clarification` (question ID, text, options, fields) or `null` |
| `POST /assistant/v1/sessions/{session_id}/cancel` | — | The task's `status`. 409 `nothing_to_cancel` |

The contract leaves the history's body open, so its shape is written here. The observation in a
message is checked against its schema but not stored: the bridge loop owns the device's
observation, and its version must stay the loop's own. The panel takes it from
`CommandPoller.lastObservation`.

The graph page's chat box, every panel conversation and a graph-page Run share one device, so only
one of them runs at a time (`agent_chat.Chats.busy`).

## Rehearsal

Use synthetic mock values. Bring a mock card transfer to review, then click the orb to
start and stop dictating a leading-zero code, an expiry and a correction in separate turns. Check each
transcript in the Studio before comparing the value visible in the app. A successful
form-entry event means the bridge reported success. Final verification remains in the
replica, where the user can choose whether to continue.
