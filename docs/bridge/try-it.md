# Try it

This page starts the backend, opens the graph page and the viewer, and runs a task by clicking a
node. Run everything on the server, from `/root/projects/assistant`, unless it says
otherwise.

On a mock card-transfer review, dictate the field name along with the value. For example, say
«سی وی وی صفر یک دو», then «تاریخ انقضا را وارد کن، ماه هشت، سال هزار و چهارصد و هفت».
Send each transcript from the existing draft. For a correction, say «سی وی وی را عوض کن، صفر یک نه».
The review stays open for the user to verify and submit by touch.

For manual group transfer, name one displayed row number with its field, such as
«مبلغ ردیف دوم را پنجاه هزار ریال وارد کن». Open the row's optional fields before dictating
them. When the assistant is waiting on a required field, you can name a different visible optional
field, such as «شناسه برداشت ۰۱۲۳ را وارد کن». The original question and choices stay available.
You can also answer the question in that turn by naming the pending field, for example
«حساب مبدا را حساب نمونه انتخاب کن و شناسه برداشت ۰۱۲۳ را وارد کن».
If a message names several fields, provide every value in that message before the form is updated.

## 1. Start the emulator

Skip this if it is already running. Check with `adb devices`.

```bash
source android/env.sh
nohup $ANDROID_HOME/emulator/emulator -avd ragbot_investigation -no-window \
  -gpu swiftshader_indirect -no-snapshot -no-boot-anim -no-metrics \
  -wifi-user-mode-options restrict=on -network-user-mode-options restrict=on \
  > local/scratch/emulator.log 2>&1 < /dev/null &
adb -s emulator-5554 wait-for-device
until [ "$(adb -s emulator-5554 shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done
```

## 2. Start the backend

Use a second terminal, and keep it open. Ctrl-C stops the backend.

```bash
cd /root/projects/assistant
conda activate assistant
set -a; source .env; set +a
python -m assistant
```

It listens on `127.0.0.1:8100`, not port 8000, which another service uses. `.env` gives the chat
box the addresses of the Gemma model and the TEI embeddings (`.env.example` lists them); without
it, the graph and its Run still work, and a chat turn says the model could not be reached.

## 3. Turn on the app's loop

```bash
source android/env.sh
./android/gradlew -p android --no-daemon :app:installDebug
adb -s emulator-5554 shell am start -n org.ragbot.replica/.MainActivity
adb -s emulator-5554 reverse tcp:8100 tcp:8100
adb -s emulator-5554 shell touch /sdcard/Android/data/org.ragbot.replica/files/bridge.enabled
adb -s emulator-5554 shell am force-stop org.ragbot.replica
adb -s emulator-5554 shell am start -n org.ragbot.replica/.MainActivity
```

The first launch creates the folder for the flag file, so the app starts twice. The `adb reverse`
link ends when the emulator stops, so repeat that line after a reboot.

## 4. Start the viewer

```bash
local/toolchain/replica-viewer/start.sh
cat local/scratch/replica-viewer/password.txt
```

## 5. Forward two ports

Both pages listen on the server only. On your own machine, forward them.

- **VS Code Remote SSH:** in the Ports tab, forward `8100` and `6080`, and keep both private.
- **Windows PowerShell:** keep this window open.

```powershell
ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:8100:127.0.0.1:8100 -L 127.0.0.1:6080:127.0.0.1:6080 YOUR_SSH_HOST
```

## 6. Open the two pages side by side

- The graph: <http://127.0.0.1:8100/graph>
- The replica: <http://127.0.0.1:6080/vnc.html?autoconnect=1&resize=scale&path=websockify>

The viewer asks for the password from step 4. If VS Code picks other local ports, use those.

## 7. Click a node

On the graph, green is built, grey is not, amber is where the replica is now, and a blue outline
marks the route of your last click. Drag to pan, use the wheel to zoom, and type in the box to find
a screen.

1. **Card to card to رضا.** Find `S-174` and click it. The panel shows the route from where the
   replica is, and three questions. Press **Fill with demo values**, put `رضا` and `250000` in if you
   like, and press **Run**. The amber node follows the replica, and each command and observation
   appears in the panel. It stops on `S-176`, the review, and says so. Only the user confirms.
2. **A bill payment.** Click `S-209`, press **Fill with demo values**, then **Run**. It stops on the
   review, `S-207`.
3. **A screen with a selection.** Click `S-284`. The first question is which charity, a selection
   on the way there rather than a field. Fill and run. The choice travels as `navigate`'s argument.
4. **A node with no questions.** Click `S-085`. The replica just moves there.
5. **A receipt.** Click `S-093`. The panel says only the user's own step leads there, and nothing
   is sent.
6. **A grey node.** The panel says it is not built, and nothing is sent.

The words in the steps are explained in
[every way it can stop](command-lifecycle.md#every-way-it-can-stop).

## 8. Talk to the agent

Type a request in **Chat with the agent**, for example «۲۵۰ هزار تومان از کارت 3566 به رضا کارت به
کارت کن». It stops on the review. Then try the task's life
([the agent](agent.md#the-tasks-life-around-the-review)):

- **A correction:** «نه، مبلغ رو ۳۰۰ هزار تومن کن». A fresh review opens with the new amount.
- **Cancel:** press **لغو**, at a question, at the review, or while the replica is still moving.
- **A pause:** close the replica app, restart the backend, then send a request: the task pauses.
  Open the app and write «ادامه».

## 9. Talk to the agent from inside the app

On the replica, open the support menu and tap **دستیار**, beside **چت بات**. The same agent answers
in the panel ([the panel](panel.md)): pick an option, tap **کوچک کردن** while the replica moves and
reopen it from the **دستیار** bubble, write a correction, or tap **لغو کار**. The panel needs the
bridge loop (step 3); without it the entry is not shown.

## Check it from the command line

With the backend running and the loop on, this runs card to card to رضا through the same API and
checks the review:

```bash
source android/env.sh
python tools/bridge_e2e.py
```

To run every feature with its demo values and see how each ended, add `--features`. It takes about
15 minutes and restarts the app between features.

## Verify the replica against standalone

Start the read-only provider on port 8110 as shown in the
[standalone runbook](../runbook/standalone-assistant.md). Use the pinned emulator from step 1.
In the `assistant` conda environment, create the local session ID and install the debug replica
with the standalone address.

```bash
mkdir -p local/scratch/demo-4
(umask 077; python -c 'from uuid import uuid4; print(uuid4().hex)' > local/scratch/demo-4/session-id)
replica_session=$(cat local/scratch/demo-4/session-id)
source android/env.sh
./android/gradlew -p android --no-daemon -PreplicaBackend=http://127.0.0.1:8101 \
  -PreplicaSession="$replica_session" :app:installDebug
adb -s emulator-5554 reverse tcp:8101 tcp:8101
```

In the backend terminal, load the model settings and start the standalone API with the one-shot
observe probe for device QA.

```bash
set -a
source .env
set +a
replica_session=$(cat local/scratch/demo-4/session-id)
ASSISTANT_AGENT=workflow python -m tools.bridge_e2e --serve-standalone "$replica_session" \
  --graph app_profiles/replica.profile.json --services mock_services/service-bindings.example.json
```

Launch the installed standalone build and enable the loop.

```bash
adb -s emulator-5554 shell am start -n org.ragbot.replica/.MainActivity
adb -s emulator-5554 shell touch /sdcard/Android/data/org.ragbot.replica/files/bridge.enabled
adb -s emulator-5554 shell am force-stop org.ragbot.replica
adb -s emulator-5554 shell am start -n org.ragbot.replica/.MainActivity
```

The probe uses the first bridge observation to queue an `observe` command in memory. Its success
appears in the backend terminal. The original card-transfer smoke uses `/graph/state`, `/graph/run`,
and the development command harness. The standalone smoke uses the mobile API and verifies the
review in the replica. Enter Home before running it.

```bash
source android/env.sh
python tools/bridge_e2e.py --standalone "$(cat local/scratch/demo-4/session-id)"
```

The smoke expects recipient `****7800` with the standard fixture provider. For the alternate
provider in the Demo 4/8 evidence, pass `--recipient-ending 5821`. For the live panel replay, start
at Home, open **دستیار**, and send «۳۰۰ هزار تومن از سپرده پس‌انداز به حساب رضا انتقال داخلی بزن
بابت اجاره». Verify the source account ending `0579`, the configured recipient, and 3,000,000
IRR on S-173. Send «نه، مبلغ رو ۳۲۰ هزار تومن کن» and verify that the review shows 3,200,000
IRR with the same accounts.

To reproduce the alternate provider, copy `accounts.json` and `contacts.json` from the synthetic
fixtures into `local/scratch/demo-4/provider/`. Set the last four digits of the contact with ID
`reza`'s account to `5821` in the copy. Start the provider with that directory.

```bash
python -c 'from pathlib import Path; import uvicorn
from mock_services.app import create_app
uvicorn.run(create_app(Path("local/scratch/demo-4/provider")), host="127.0.0.1", port=8110)'
```

After the standalone checks, stop the two loopback services and remove the emulator's port 8101
reverse. Reinstall the default debug build from step 3 to return to the development viewer.

## Stop it

```bash
source android/env.sh
adb -s emulator-5554 shell rm /sdcard/Android/data/org.ragbot.replica/files/bridge.enabled
adb -s emulator-5554 reverse --remove tcp:8100
local/toolchain/replica-viewer/stop.sh
```

Then press Ctrl-C in the backend's terminal. To stop the emulator as well, run
`adb -s emulator-5554 emu kill`.

To follow a run line by line under a debugger, or with numbered prints, see [debugging](../runbook/debugging.md).
