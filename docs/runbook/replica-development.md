# Android replica development

Issues #40 (foundation), #42 (populated Home), #44 (FR-02 accounts), #46 (FR-03 cards), #48 (FR-04a card requests), #50 (FR-04b card blocking/PIN), #52 (FR-04c wallet cards), #54 (FR-05 profile/settings), #56 (FR-06 notifications/support), #58 (FR-07 saved destinations/shortcuts), #60 (FR-08 individual transfers), #62 (FR-09 group transfers), #64 (FR-10 recurring/continuous transfers), #66 (FR-11 bill/insurance payments), #68 (FR-12 mobile top-up/charity), #70 (FR-13 wallet overview), #73 (FR-35 loans), #74 (FR-23 identifier conversion), #75 (FR-14 wallet operations), #76 (FR-15 funding), #77 (FR-19 cheques), #78 (FR-20 digital cheques), #79 (FR-16 vehicles) and #80 (FR-17 road tolls), D-020 and D-021. One Kotlin/Compose app: `org.ragbot.replica` (launcher
`.MainActivity`, label **RagBot Replica**). Tap **ورود به خانه** to open Home.
The base replica uses packaged mock data. The debug variant adds the development bridge and the
assistant panel when the bridge flag is present.

Data comes from the JSON files in `mock_services/fixtures/`, and every service runs against the
local mock bank. See the [mock data runbook](mock-data.md).

## Pinned build inputs

| Input | Version / reason |
|---|---|
| Gradle | 9.4.1, official wrapper and distribution SHA-256 pinned |
| Android Gradle Plugin | 9.2.0, stable support for API 37.0 |
| Kotlin / Compose compiler plugin | 2.2.10, matching AGP's built-in Kotlin; no separate Android Kotlin plugin |
| Compose | BOM 2025.08.00 (UI/runtime/foundation 1.9.0; Material3 1.3.2) |
| Activity Compose | 1.10.1 |
| JDK | Existing project Temurin 21.0.13+9; Java bytecode target 17 |
| SDK platform | Android 37.0, revision 2; compile/target 37, min 24 |
| Build tools | 36.0.0 |
| SDK command-line tools | 22.0 (archive 15859902), also pinned in CI; no retired `tools` package |
| Device | Existing `ragbot_investigation`, API 35; see [profile](emulator-profile.md) |
| Tests | JUnit 4.13.2; AndroidX runner 1.6.2, ext JUnit 1.2.1; Compose UI test via BOM |

The recovered min 24 / target 37 settings are preserved. A target API does not
require a matching device API. The older pinned Compose/Activity releases provide
everything this frame needs; no need to import the original dependency list.
Compatibility was checked against the official [AGP 9.2 release notes](https://developer.android.com/build/releases/agp-9-2-0-release-notes)
and [Compose compiler setup](https://developer.android.com/develop/ui/compose/compiler).

## Server environment and build

From `/root/projects/assistant`, inside `conda activate assistant`:

```bash
source android/env.sh
./android/gradlew -p android --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:connectedDebugAndroidTest
adb -s emulator-5554 install -r android/app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 shell am force-stop org.ragbot.replica
adb -s emulator-5554 shell am start -n org.ragbot.replica/.MainActivity
```

The source revision appears on the demo entry. It is generated from the checkout
HEAD at build time; rebuild after switching commits. APKs remain ignored build
outputs. Unsaved source edits are not represented by that revision: the acceptance
record also identifies the tested tree, and final installation uses merged source.

`env.sh` selects the existing local SDK/JDK, Gradle user cache under
`local/toolchain/gradle-home`, Android user files under
`local/toolchain/replica-android-user`, and temporary files under
`local/scratch/replica-foundation`. The debug signing key is generated at
`local/toolchain/replica-debug.keystore` by `env.sh` on first use (standard public
Android debug alias/password; never a release signing key). CI creates its own
ephemeral key at that same project-local path. It never changes `HOME` or `CODEX_HOME`.
Build outputs stay in ignored `android/**/build/`. No global install is needed.
CI also installs its SDK and keeps its Gradle/Android user caches and temporary
files under the checkout's `local/`, using its pre-provided JDK through setup-java.

If the existing emulator is stopped, use section 5 of the emulator profile with
both `restrict=on` options. Keep its existing AVD path; do not recreate it or
change locale, density, font scale, guest network or snapshots for this task.
Only install/launch `org.ragbot.replica` and its instrumentation package.

## Persian dictation in the assistant panel

Choose **دستیار** with the development bridge enabled. Tap the microphone, allow audio permission,
and speak. **توقف ضبط** converts the clip to text and adds it to the current draft. **حذف صدا**
discards the clip or its pending result. Edit the draft, then press Enter or the keyboard’s Send
action, or tap **ارسال**. While recording, the microphone becomes **توقف ضبط**. It stays
in the same place. **در انتظار صدای میکروفون…** means Android is still waiting for input.
**در حال ضبط صدا** means the recorder measured an audio signal. After stopping, leave the
panel open for the transcript. A queued upload can take up to six minutes and can be discarded
while waiting. The separate **لغو کار** control appears for a cancellable assistant task.

Gradle reads the optional `ASR_URL` from the exported environment first, then from the checkout's
ignored `.env`. An explicitly empty environment value disables dictation for that build. Use an
HTTP(S) origin or a bare `host:port` for an HTTP upstream. The value is compiled into the APK.
Rebuild and reinstall after changing it. Blank or invalid configuration keeps the mic disabled and
typed chat available. Each panel opening or foreground return checks provider health independently
of bridge traffic. Health checks repeat every 30 seconds while the panel is visible.

On the isolated development emulator, use the existing debug cleartext exception for
`127.0.0.1`. Forward that port to the service as seen from the emulator host. The commands below
use a service reachable on the host's loopback port 9081.

```bash
source android/env.sh
adb -s emulator-5554 reverse tcp:9081 tcp:9081
ASR_URL=127.0.0.1:9081 ./android/gradlew -p android --no-daemon :app:installDebug
adb -s emulator-5554 shell am force-stop org.ragbot.replica
adb -s emulator-5554 shell am start -n org.ragbot.replica/.MainActivity
```

For a remote HTTP upstream, use a host-local tunnel with the same debug loopback setup, or serve
the provider through an HTTPS gateway. Point a network-enabled hosted demo build at the HTTPS
origin and configure its gateway to serve only `GET /api/health` and `POST /api/transcribe`.
Keep private origins out of Git and use an origin suitable for distribution when sharing an APK.
The standalone test procedure and results are in the [standalone runbook](standalone-assistant.md#android-dictation-227).

## Download provenance and blocked official routes

Gradle was downloaded from `services.gradle.org` and matched its published
SHA-256: `2ab2958f2a1e51120c326cad6f385153bb11ee93b3c216c5fccebfdfbb7ec6cb`.
The wrapper was generated with that verified distribution, rather than a
third-party wrapper binary.

Official Android SDK and Google Maven downloads returned HTTP 404 from this
server. The existing owner-approved mirror policy applies. SDK zips came from
`https://mirrors.cloud.tencent.com/AndroidSDK/` and matched both its publisher
index and the independent nixpkgs index already pinned by P1a-02:

| File | Bytes | Publisher SHA-1 |
|---|---:|---|
| `platform-37.0_r02.zip` | 67281901 | `ed8ebf7f8822a4de5686d427f237d2fa30ff7410` |
| `build-tools_r36_linux.zip` | 63737259 | `b0b6376977657e8ad9b969bacf4093601da2c6fb` |

Downloaded indexes/zips and installation log remain under task-local scratch
and evidence. Installation used the existing sdkmanager with
`SDK_TEST_BASE_URL=file://$PWD/local/scratch/replica-foundation/`, whose
`repository2-4.xml` and verified zips form a local SDK repository, then:

```bash
local/toolchain/android-sdk/cmdline-tools/latest/bin/sdkmanager \
  --sdk_root="$ANDROID_HOME" 'platforms;android-37.0' 'build-tools;36.0.0'
```

Maven Central artifacts come from the official `repo.maven.apache.org` and
match its published SHA-1 before use. Google Maven artifacts come from Aliyun's
Google repository; each file matches an independent Huawei copy's publisher
SHA-1, byte size and SHA-256 before being served to Gradle. For the two large
lint compiler jars, curl-prefetched bytes additionally matched Huawei's
independent published checksum/size headers (both SHA-1 and SHA-256); those
headers and receipts are retained locally. The build-only
helper uses the system CA bundle and retains TLS verification. It listens only
on `127.0.0.1:8766`; it has no connection to the emulator or app.
The local Gradle user properties set a 300000 ms read timeout for this
verify-before-serve bootstrap; app behavior and CI do not depend on it.

To rebuild a lost server Maven cache, start this helper in another activated
shell, then bootstrap Gradle in the first shell:

```bash
python android/tools/verified_maven.py > local/evidence/replica-foundation/maven-proxy.log 2>&1
# In the first shell, with android/env.sh sourced:
REPLICA_MAVEN_CACHE=http://127.0.0.1:8766 \
  ./android/gradlew -p android --no-daemon -I "$PWD/android/mirror.init.gradle" \
  :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:connectedDebugAndroidTest
```

Per-artifact origin, size and SHA-256 receipts are in
`local/scratch/replica-foundation/maven-provenance.jsonl`. The verified files
form a regular Maven repository at `local/scratch/replica-foundation/maven`.
After bootstrap, stop only this helper (Ctrl-C) and use the file cache:

```bash
export REPLICA_MAVEN_CACHE="file://$PWD/local/scratch/replica-foundation/maven"
mkdir -p "$GRADLE_USER_HOME/init.d"
cp android/mirror.init.gradle "$GRADLE_USER_HOME/init.d/replica-mirror.gradle"
```

On later shells, `env.sh` detects that local init script and selects the file
cache. The normal acceptance command then works without a build proxy process.
Public builds and CI use official repositories; this server init script is
opt-in and lives only in the local cache. Do not disable TLS or run with an
unverified binary fallback. A checksum/size discrepancy stops dependency use.

## Private visual inputs

Public builds show an explicit font/icon fidelity notice before Home. Their
system font and text-symbol icons are functional development substitutes.
They do not establish original-app visual fidelity.

The Home build used 51 reviewed private inputs (HC-ASSETS) and FR-02 64
(AI-ASSETS), then FR-03 used 76 (CI-ASSETS). FR-06 reuses that verified chain
and adds four recovered rating vectors: 80 neutral resource keys (NS-ASSETS).
FR-07 adds four caller-backed shortcut vectors, for 84 keys (SD-ASSETS).
The current full manifest is
`local/evidence/saved-destinations/prepared-asset-manifest.json`. It records
the APK baseline, exact sources, transformations and SHA-256 for every input/output.
Nothing is bulk-copied or committed.

```bash
python local/evidence/saved-destinations/prepare_assets.py
python - <<'PYSETUP'
import os
from pathlib import Path
settings = Path(os.environ["GRADLE_USER_HOME"]) / "gradle.properties"
previous = settings.read_text().splitlines() if settings.exists() else []
kept = [line for line in previous if not line.startswith("replicaPrivateResources=")]
kept.append(f"replicaPrivateResources={Path.cwd()}/local/evidence/saved-destinations/resources")
settings.write_text("\n".join(kept) + "\n")
PYSETUP
```

This private preparation script/mapping is a required local comparison-build
input, kept with the evidence. It verifies the baseline APK and source/output
hashes before copying the reviewed subset. A clean public checkout can build
without it. If requested private resources are missing, the build/runtime fails
explicitly; it does not silently claim an equivalent replacement.

## Tests and device evidence

Unit tests check the registry against the committed semantic graph and reject
unimplemented destinations. Instrumentation checks demo entry, Persian text,
RTL placement, selected Home, unavailable controls, Back, recreation, empty
account data and lack of network permission. JUnit/Compose tests require no DI,
mocking library, database, Robolectric or screenshot-golden framework.

Private QA artifacts are under `local/evidence/replica-foundation/`. Capture
screenshots and UI hierarchy only for the replica. Select tap coordinates from
the hierarchy, not from screenshots. Keep logs scoped to the replica PID and
check its crash records. Device tests run on this server; CI runs build, unit
tests and lint. Original-app fidelity remains unscored until the owner compares
matching states; our own screenshots are not goldens proving equivalence.

CVV2 and the second password on S-119/S-120 must not survive a killed process. An
instrumented test cannot kill its own process, so with the debug APK installed run
`python android/tools/check_secret_state.py` from the host. `CardsTest` covers the same
rule through activity recreation in the normal device suite.

## Populated Home and the next batches

Issue #42 completes the configured Home from the two owner references. On demo
entry, all account/history values are explicitly synthetic. Tap **ورود به خانه**,
scroll the white content panel, and use **ویرایش چیدمان** to open the recovered
service-order editor. Drag services, then **اعمال تغییرات**; **انصراف** or Back
leaves the current order unchanged. Accessibility move-before/move-after actions
are an explicitly designed preview alternative. Applied order is local saved UI
state, not a banking save. Fixed and quick groups are unaffected. Unimplemented
controls show a notice while retaining Home state and scroll position.

The banner has one evidenced slide only. The private illustration is extracted
from the owner's visual reference; its original server asset is not recovered.
The rest of the banner, its text and indicators are Compose. Public fallback
builds disclose substituted fonts/icons/banner/heading on the demo entry.
The 51-input private preparation manifest pins every source/output hash and the
reference-art crop. Keep that manifest/script/resources local; never commit them.

Home acceptance adds menu membership/group/RTL ordering, lower-service/history
reachability above the bottom bar, real drag Apply/Cancel, editor tile notices,
scroll/header restoration and recreation. The Home requirements are in
[the batch matrix](../reports/home-requirements.md); results and fidelity limits
are in [Home completion](../reports/home-completion.md).
The only remaining frontend tracker is
[frontend replication steps](../plan/frontend-replication-steps.md). Under D-021 the
core journeys are built and the other batches are deferred until the owner picks them.

After device tests (which may uninstall the tested package), explicitly install
the comparison APK and launch it using the commands above. Capture top, lower
services, recent history, unavailable notices and editor states to the private
batch evidence folder. Use current UI-tree coordinates for taps. Keep PID-scoped
logs and crash evidence. Forwarding the optional local viewer on port 6080 does
not affect app state, emulator profile or guest networking.


## FR-02 accounts, statement and legacy review entries

Open **ورود به خانه → حساب** for the embedded account tab. **لیست و تغییر حساب**
opens the separate picker; **مدیریت حساب** opens management, then
**فراخوانی حساب های جدید** opens the local candidate fixture. Apply affects
only local visibility; Cancel/Back discards the draft. No banking account is
created, changed or activated. **صورتحساب** opens recovered bank-statement
list `S-016`; tapping a line opens `S-014`. Use the Persian date inputs/calendar,
apply, scroll and show-more/refresh to inspect the finite local fixture.

The demo entry separately offers **سوابق قدیمی** (`S-091` → `S-090`) and
**درخواست صورتحساب** (`S-086`). These explicit review entries are Designed for
mock; they do not claim current Home routes. Home history remains unavailable
because its actual hub is outside this batch. Export requests, downloads,
receipts, authenticated mutations and external sharing remain honest notices.
Scenario chips on the demo entry select populated/empty/loading/error fixture
states; they stay outside replicated content.

FR-02 assets are prepared with the command above. AI-ASSETS verifies the prior
51 resources and 13 newly reviewed inputs, including the export-file control;
`local/evidence/accounts-inspection/prepared-asset-manifest.json` records all
64 source/output hashes. Public builds need none of these files and disclose
substitutes. Run the full Android command from the environment section; server
device tests cover accounts, date validation, statement/history list/detail,
selection, draft cancellation, unavailable controls and Home state retention.
The [FR-02 report](../reports/accounts-inspection.md) and
[requirements](../reports/accounts-requirements.md) separate behavior from
unscored visual fidelity.

## FR-03 cards tab and review entries

Open **ورود به خانه → کارت** for the hosted card tab. Swipe cards, switch the
group chips and tap **مشاهده موجودی** on a debit card (hidden, shown, zero and
missing balances are separate). Rows open card information `S-012`, the
legacy list `S-125`, credit detail `S-131`, file-loan summary `S-134`, the
bon-balance form `S-119` and, for credit cards, legacy history `S-091`. Issue,
block and PIN rows open the FR-04 pages below, and pay opens FR-11's repayment.
Share and file-detail controls explain that they are unavailable. Card
management (`S-126` → `S-068`) and card display (`S-130`) now open from the
Profile tab (FR-05). The demo entry's **موجودی بدون ورود** (`S-120`) stays a
Designed-for-mock review entry. Secure balance forms validate only; no PIN is
processed and no balance is returned.

CI-ASSETS verifies the previous 64 resources plus 12 card inputs (76) and keeps
private bitmaps in their source density folder. Public builds show a plain
colour behind the card face. The [FR-03 report](../reports/cards-inspection.md)
and [requirements](../reports/cards-requirements.md) separate behavior from
unscored visual fidelity.

## FR-04a card operation requests

On the card tab's debit group, **درخواست کارت** opens issue `S-124`;
**تمدید کارت**, **المثنی کارت** and **تغییر رنگ کارت** open modify `S-127`.
In-person delivery goes to colour `S-123`; postal goes to address `S-129`
first. Confirm `S-128` ends in a labelled Designed-for-mock result: nothing is
issued, changed or charged. Cancel returns to the card tab; Back keeps the
draft. **افزودن آدرس** opens `S-463` (FR-05). No new private assets.
See the [FR-04a report](../reports/card-requests-inspection.md).

## FR-04b card blocking and PIN

On the card tab, **مسدودسازی کارت** (every group) opens block `S-121` for the
current group's cards; **رمز کارت** opens PIN `S-135`; **فعال‌سازی رمز پویا**
opens activation `S-136`. The demo entry's **مسدودی بدون ورود** and
**مسدودی بدون ورود ۲** open the pre-login block forms `S-118`/`S-122`. The OTP
is the fixed local code `12345`; every valid confirm ends in a labelled
Designed-for-mock result and nothing is changed. PIN, OTP, CVV2 and second
password values are never kept in saved state. See the
[FR-04b report](../reports/card-security-inspection.md).

## FR-04c wallet-linked cards

The card tab's **کیف کارت** group shows the wallet card with its own balance.
**اولین کیف کارت** opens send type `S-140` → address `S-137` → confirm `S-139`
(hosted by container `S-138`) and ends in a labelled result; **دریافت و تغییر
رمز** opens wallet PIN `S-141` (OTP `12345`). See the
[FR-04c report](../reports/wallet-card-inspection.md).

## FR-05 profile, settings and addresses

**ورود به خانه → پروفایل** opens the hosted Profile tab. Its rows open edit
profile `S-065` (credential changes use OTP `12345` and a labelled result),
additional information `S-064`, account management `S-063`, card management
`S-126`, saved addresses `S-464` → add `S-463`, the settings menu `S-025`
(biometric `S-070`, services `S-072`, storefront `S-073`, card display
`S-130`, notification settings `S-071`), invitation `S-069` and changelog
`S-074`. Profile, address and
toggle changes stay in the app's saved UI state only. The card-request and
wallet address steps now open add address `S-463`. See the
[FR-05 report](../reports/profile-inspection.md).

## FR-06 notifications and support

From Home, the notification header button opens **اعلان‌ها** (`S-075`):
type filters, item detail/copy, selection and read/delete controls affect only
synthetic preview state. Deleting asks first; dismissing cancels. Both the
support/message header button opens authenticated FAQ (`S-077`). The **پشتیبانی**
tile opens the owner-traced support menu `D-001`. Expand each FAQ item
to inspect its synthetic answer.

The demo page's explicitly independent entries open chatbot question `S-076`,
FAQ without login `S-078`, suggestion `S-079`, ticket list `S-080` and the
no-ticket new-message variant of `S-082`. The ticket list opens the selected
ticket in `S-082`; **پیام جدید بدون تیکت** instead opens an empty composer.
In `S-078`, **ارسال/مشاهده پیام** uses a labelled local phone/OTP gate
(code `12345`, never saved) before `S-081` with compose/history tabs.
Suggestions show a local result; sending/editing/closing and chatbot answers
show unavailable notices. No message, SMS or answer request leaves the app.

Scenario controls remain on the demo page. The unanswered/answered/closed
fixture tickets exercise editing, a long thread with continuation controls,
and read-only closed state. No server support-menu snapshot, ticket delivery,
attachment control, session-expiry service or real authentication is claimed.
See the [inspection](../reports/notifications-support-inspection.md)
and [requirements](../reports/notifications-support-requirements.md). FR-07 was
subsequently approved in #58; later batches still require owner approval.

## Desktop viewer and stopping the simulation

The optional viewer is loopback-only. In VS Code Remote SSH, forward **6080**
privately, then open `http://127.0.0.1:6080/vnc.html?autoconnect=1&resize=scale&path=websockify`
(using the local port VS Code assigns). The private operational README is
`local/toolchain/replica-viewer/README.md`; the password stays in
`local/scratch/replica-viewer/password.txt`.

From the SSH terminal, start/stop the already-installed viewer with:

```bash
local/toolchain/replica-viewer/start.sh
local/toolchain/replica-viewer/stop.sh
```

**Typing and speed (14 Nov 2026, #144).** The viewer acts as a physical keyboard
(`scrcpy --keyboard=uhid`), so the phone turns each key into a character with its own layout:
the replica's debug build adds a full Persian layout («فارسی (استاندارد، با گ)»: Android's own has
no «گ»), and x11vnc's remap sends each Persian character the browser types to the key that layout
puts it on. So Persian typed with your own keyboard works in every field, digits too (they arrive
as Persian digits); keys typed on an English layout give the Persian letter on that key. After a
fresh install of the replica (a device-test run removes it), select the layout again with
`local/toolchain/replica-viewer/keyboard_layout.sh`, which also turns off the on-screen keyboard.
The remap is made from the layout file by `make_persian_remap.py` beside it.

**If «گ» types `'` (21 Nov 2026, #205),** the layout choice for the viewer's keyboard was lost:
Android has gone back to «خودکار: فارسی», its own Persian layout, which has no «گ» at all. With
the viewer running, run `local/toolchain/replica-viewer/keyboard_layout.sh` once; Settings then
shows «انتخاب کاربر: فارسی (استاندارد، با گ)». Never use `adb root` or `adb unroot` while
the viewer runs: they restart the emulator's adb daemon, which stops the viewer and drops
`adb reverse tcp:8100`. Restart the viewer with `start.sh` and set the reverse again (or run
`up.sh`). For a root command, use `adb shell su 0 …`, which restarts nothing.

For speed: the viewer captures at 1200 px (`--max-size=1200`); x11vnc runs with `-nonap -wait 5
-defer 5 -threads` (about 16 screen updates a second while the app scrolls, from 8); and the
emulator's display is overridden for the viewer with `adb -s emulator-5554 shell wm size 720x1600`
and `wm density 280` (the same 411 dp layout, less than half the pixels to draw in software).
Before any visual-fidelity screenshot, return to the pinned profile with `wm size reset` and
`wm density reset`.

Stopping the viewer leaves the emulator running. To stop only the replica, or
then shut down this project's emulator when finished reviewing:

```bash
source android/env.sh
adb -s emulator-5554 shell am force-stop org.ragbot.replica
adb -s emulator-5554 emu kill
```

To restart the emulator, use the pinned profile's boot command with both
`restrict=on` flags in [emulator profile §5](emulator-profile.md#5-commands),
then install/launch with the commands above and start the viewer. There is no
permanent service or public ADB listener. Do not use these commands against any
other device, original banking app or shared infrastructure.

## Saved destinations and shortcuts (FR-07)

Home's **جستجو** header opens service search and local pins (S-084); its bookmark
is the separate repetitive-transactions entry (S-200 since FR-10). On the demo
page, scroll below Home entry to independent **مقصدهای ذخیره‌شده قدیمی** (S-066),
**مدیریت مقصد تسهیلات** (S-197) and **انتخاب مقصد تسهیلات — بازبینی مستقل**
(S-198). The last entry returns to a labelled local review form; it is not a
transfer route. Swipe a destination row to reveal controls. Legacy **ویرایش ترتیب**
enables long-press vertical drag with local Apply/Cancel.

All edits/pins/results are local preview state. Service inquiry and synthetic
shortcut launches are unavailable. See the [inspection report](../reports/saved-destinations-inspection.md)
and [requirements](../reports/saved-destinations-requirements.md). Private captures,
raw evidence and acceptance logs are under `local/evidence/saved-destinations/`.

## Individual transfer previews (FR-08)

Scroll the demo page past saved destinations to **بازبینی مستقل انتقال‌ها**.
The two card entries open S-174/S-175; local review opens S-176. The independent
transfer-menu entry opens S-193, then S-192 internal or S-191 interbank;
Continue opens S-173 local review. Separate receipt entries open S-093/S-098/S-097.
Use source card `6104339896671083`, destination `6104339896671084`, or internal
account destination `0212355097104`; synthetic checksum-valid IBAN is
`IR320120470240363429009957`. Amounts are positive integers in rial (IRR).
Choose a synthetic reason for account forms. None of these identifies a bank
account, performs an inquiry or submits money. Attachments, remote favorites and
sharing remain unavailable. Card secrets reset on recreation.

Home fixed transfer quick tiles stay unavailable: the recovered all-services
menu caller is separate and its current UI is absent. S-194/S-195 remain
unresolved. See [inspection](../reports/individual-transfers-inspection.md) and
[requirements](../reports/individual-transfers-requirements.md). Captures,
failed baseline and acceptance output, caller ledgers and merged installation
verification remain in `local/evidence/individual-transfers/`. No new assets:
the existing 84-resource private overlay and public substitutes are reused.
FR-09 was subsequently approved in #62; later batches still require owner approval.

### Interbank transfer methods

On the ordinary S-191 interbank form, enter a valid synthetic IBAN, positive rial
amount and transfer reason. Choose **پایا**, **ساتنا** or **پل** before opening
S-173. The assistant uses a method named in the request or asks once the other
details are ready. The choice appears in S-173 and in S-097 after user verification.
Method selection is Designed for mock. The three methods share the existing mock
transfer behavior. Scheduled transfers retain their existing account form.
A saved repeat with a recorded method opens its review with that method.

## Group transfer previews (FR-09)

Open the demo page's **منوی انتقال — نمونهٔ مستقل** (S-193) and choose
**انتقال وجه گروهی** (S-187). Pick a source, enter a total in rial and choose
manual entry (S-184, up to 30 rows) or file entry (S-186). File entry offers only
built-in synthetic sheets; no device or desktop file is read. Applying a valid
sheet opens S-182. Accept checks rows, needs more than one destination and offers
the row total when it differs from the entered total. S-190 waiting then opens
S-188 validation; **به‌روزرسانی** is a deterministic local exit, not a status
check. The **نمونه-رد-ثبت-ساختگی** sheet routes through S-185 errors. The second
waiting step opens S-189 local verify, where OTP and confirmation are unavailable.
Back on waiting/validation/errors asks to cancel; **ابطال** returns to S-187 with
its inputs kept. Valid synthetic destination IBANs (without IR) include
`310120078094788868405633` and `950120755237739603015817`.

Separate demo entries open group history S-089 (→ destinations S-087 → detail
S-088) and an independent labelled receipt S-096. S-183 is a wage-advance receipt
and is not registered. See [inspection](../reports/group-transfers-inspection.md)
and [requirements](../reports/group-transfers-requirements.md). Recovery ledger,
captures, acceptance output and merged installation verification remain in
`local/evidence/group-transfers/`. No new assets. FR-10 was subsequently
approved in #64; later batches still require owner approval.

## Recurring and continuous transfers (FR-10)

The demo page's **منوی انتقال — نمونهٔ مستقل** (S-193) has a fourth child,
**انتقال وجه خودکار** (S-180). It opens a new request (S-181) or history (S-178).
Enter a title, Jalali dates such as `1405/09/01` and `1405/12/01`, and a
frequency (weekly and monthly ask for a day; days 30/31 show the month-end
warning). Continue asks for internal or interbank, then S-177 summarizes the
request (execution dates are not computed) and opens FR-08's S-192/S-191 form in
continuous mode, marked by a banner. Confirmation stays unavailable; nothing is
scheduled. History rows open S-179, which offers cancel, delete or back according
to the recovered rule; changes are local only.

Home's bookmark opens saved repetitive transactions (S-200; S-199 is only its
host). **تکرار تراکنش** opens FR-08's S-176 or S-173 review prefilled without
pre-validation; charge repeat opens S-212 since FR-12. See
[inspection](../reports/recurring-transfers-inspection.md) and
[requirements](../reports/recurring-transfers-requirements.md). Recovery ledger,
captures, acceptance output and merged installation verification remain in
`local/evidence/recurring-transfers/`. No new assets. FR-11 was subsequently
approved in #66; later batches still require owner approval.

## Bill, insurance and credit repayment (FR-11)

Demo entries open the three bill source modes: **پرداخت قبض با حساب** (S-209),
**پرداخت قبض با کارت** (S-210) and **پرداخت قبض بدون ورود** (S-208, typed
16-digit card). Bill and payment IDs need 6–13 digits. Bill ID `2058601103691`
with payment ID `1250001` opens S-207; `7154889187604`/`430002` is a paid fixture
bill. From S-207, account payment is unavailable and card modes open S-205/S-206,
whose card fields are never kept. **منوی بیمه — نمونهٔ مستقل** opens S-403 →
S-402 → S-401; only due or postponed installments can be chosen, then a source
account opens S-404. Credit repayment starts at Home → card tab → credit card →
**جزئیات و بازپرداخت** → **پرداخت** (amount, then source → S-132). Separate
entries open independent receipts S-092, S-405 and S-133. Nothing is inquired,
paid or sent. See [inspection](../reports/bill-payments-inspection.md) and
[requirements](../reports/bill-payments-requirements.md). Recovery ledger,
captures, acceptance output and merged installation verification remain in
`local/evidence/bill-payments/`. No new assets. FR-12 was subsequently
approved in #68; later batches still require owner approval.

## Mobile top-up and charity (FR-12)

Demo entries open the three top-up source modes: **خرید شارژ با حساب** (S-211),
**خرید شارژ با کارت** (S-213) and **خرید شارژ بدون ورود** (S-214, typed card).
Mobile numbers need 11 digits starting with `09`; synthetic prefixes select the
operator (`0900` همراه اول, `0901` ایرانسل, `0902` رایتل). Amounts follow each
operator's synthetic minimum, maximum and multiplier, or a listed default. S-212
confirms; account purchase is unavailable and card modes open S-215/S-216 card
info, whose fields are never kept. **کمک به خیریه** opens the S-283 picker →
S-284 (amount 10,000–100,000,000 IRR) → S-282. Separate entries open receipts
S-094 and S-095. Nothing is bought or donated. See
[inspection](../reports/mobile-charity-inspection.md) and
[requirements](../reports/mobile-charity-requirements.md). Recovery ledger,
captures, acceptance output and merged installation verification remain in
`local/evidence/mobile-charity/`. No new assets. FR-13 was subsequently
approved in #70; later batches still require owner approval.

## Wallet overview, QR and history (FR-13)

Home → **کیف پول** (or the demo entry) opens S-111 with three synthetic wallets;
**مشاهده موجودی** shows a balance. **صورتحساب کیف** opens S-115 (active-wallet
picker, date range, pages of 10) and a row opens S-114. **سوابق تراکنش‌ها** opens
S-110, whose items open the S-091 list. **دریافت با بارکد** opens S-112, which
shows the recovered QR payload as local text and can add an amount or copy the
wallet ID. A separate entry opens the S-113 receipt. Wallet operations are in FR-14
below; share and export are unavailable. See [inspection](../reports/wallet-inspection.md) and
[requirements](../reports/wallet-requirements.md). Recovery ledger, captures,
acceptance output and merged installation verification remain in
`local/evidence/wallet/`. No new assets. Stop before FR-14.

## Loans and repayment review (FR-35)

Scroll the demo page to **منوی تسهیلات — نمونهٔ مستقل** (S-324), then choose
**تسهیلات در جریان و پرداخت** (S-338), or use its independent entry. Individual
and corporate tabs show synthetic loans. A row opens S-306. Choose unpaid
installments in due-date order; overdue debt has priority, and deselection starts
at the last chosen installment. **پرداخت — بازبینی محلی** opens the source-account
dialog with individual/shared categories and optional withdrawal ID. Select a
source, then **تایید** opens S-331; full-debt selection shows the supplied early
settlement discount. **اصلاح انتخاب اقساط و مبدا** returns with the draft retained.
Final payment is unavailable; no OTP or payment handler is installed.

The menu's **گروه‌های تسهیلات — فقط مشاهده** (or its independent entry) opens
S-307. The active eligible group opens read-only S-309 options; inactive,
account-age and credit-inquiry examples stop at their local gate. Calculation and
all application steps remain unavailable. S-288 is only the host, and S-330 was
recovered as a destination picker, not another repayment review; neither is
registered. The fixed Home loan tile stays unavailable because its caller is
unproved. Server eligibility, validation outcomes and exact E/M joins remain
Unknown. Recovery IDs and limits are in the [tracker](../plan/frontend-replication-steps.md#fr-35--loan-overview-details-and-repayment-preview);
private ledgers, captures and acceptance logs are in `local/evidence/loans/`.
No new assets. Stop before FR-23.

## FR-23 identifier conversion (#74, D-021)

From the demo screen, open **تبدیل شناسه با ورود — نمونه** (S-201) or **تبدیل شناسه بدون ورود — نمونه** (S-202). Expand a direction and enter the synthetic account/card/IBAN printed above the sections; account→IBAN also requires **بانک ملت**. Calculate opens the shared result S-011, with copy and Back; IBAN→card shows two distinct card groups. Each direction keeps its own non-secret draft. The other-bank fixture opens an unavailable notice; it cannot start payment.

The two **استعلام کارمزدی … نمونهٔ مستقل** demo entries preview S-203/S-204 with picker or typed source. OTP/final payment remain unavailable, and credentials reset on recreation/Back. Scenario controls cover loading, empty and error/retry. Real fees/eligibility, original menu configuration, ownership/conversion algorithms and exact E/M joins remain Unknown. Clipboard feedback and formatted-input normalization are local mock choices; original fidelity remains unscored. Only S-201–S-204/S-011 are registered. Private IDENTIFIER-RECOVERY evidence and QA: `local/evidence/identifier-conversion/`. Acceptance: 73 JVM / 96 device tests, 0 skipped; lint 0 errors / 117 warnings, unchanged from clean-main baseline 66 / 90 tests. Stop before FR-14.

## FR-14 wallet operations (#75, D-021)

Home → **کیف پول** (S-111). **انتقال کیف به کیف** opens S-116 and **برداشت از کیف** S-106; **شارژ کیف** opens the payment-type sheet, where **واریز از حساب** opens S-104 (the gateway option is FR-15). The menu opens **خرید با کیف** (S-100), **پرداخت قبض با کیف** (S-109) and **خرید شارژ با کیف** (S-102). Synthetic destinations: wallet `5041124072452997`, merchant `5041757551253168`; bill `2058601103691` / `1250001` (unpaid) and `7154889187604` / `430002` (paid). An amount above the source's synthetic balance is refused locally. Continue opens the matching confirmation (S-117, S-101, S-107, S-105, S-103, S-099). **بازگشت و ویرایش** keeps the draft and **انصراف** leaves the operation. The final step (signature or OTP) only shows a notice.

S-100 needs a scanned payment. From the menu its Continue shows a notice; the demo entry **خرید با کیف با بارکد نمونه — نمونهٔ مستقل** stands in for a scan with a fixed synthetic destination. The QR scanner S-108, camera, bill-barcode scan and the familiar-destination picker are not built. Private WO-RECOVERY evidence and QA: `local/evidence/wallet-operations/`. Acceptance: 79 JVM / 101 device tests, 0 skipped; lint 0 errors / 117 warnings, identical diagnostics to baseline; baseline 73 / 96. Stop before FR-15.

## FR-15 account and wallet funding (#76, D-021)

Home → **افزایش موجودی** opens the standalone account top-up (S-222). Wallet main → **شارژ کیف** → **واریز از درگاه پرداخت** opens the standalone wallet top-up (S-231). The demo entries **افزایش موجودی حساب/کیف درون جریان — نمونهٔ مستقل** open the in-flow graphs (S-221, S-230), whose destination is fixed. Pick a proposed amount, step it, or type it. Synthetic limits are 10,000–500,000,000 IRR, with a proposed range of 50,000–200,000,000. **افزایش موجودی** opens the gateway stand-in, which loads nothing. Choose a synthetic return, or **خطای بارگذاری درگاه نمونه** to go back with the connection message. On the waiting page, **دریافت نتیجهٔ نمونه** resolves the result; the delayed return needs a second request. Receipts show success, failed or unknown. The standalone wallet result opens S-113 with the top-up status. **بازگشت**, **بستن**, **انصراف** and **ادامه فرایند** leave the top-up and forget its draft.

No WebView, URL, payment app or gateway is opened. Legacy S-219/S-218 and S-236/S-237 are not built. Private FN-RECOVERY evidence and QA: `local/evidence/funding/`. Acceptance: 83 JVM / 105 device tests, 0 skipped; lint 0 errors / 117 warnings, identical diagnostics to baseline; baseline 79 / 101. Stop before FR-19.

## FR-19 cheques and chequebook requests (#77, D-021)

Home → **چک** opens the cheque menu (S-147). The rows open:
- **دسته چک‌ها** (S-142): pick an account (account 3 has no books), then open a book (S-146) for its cheques, the **خلاصه وضعیت دسته چک** sheet and the number search.
- **پیگیری چک‌های من / واگذار شده** (S-149/S-150): enter a cheque number, for example `534002` on account 1.
- **درخواست دسته چک کاغذی/دیجیتال** (S-143): pick an account and a page count; continue to S-144 (fee 150,000 IRR). A shared account shows the card-board note. **تایید تراکنش** only shows a notice and no OTP field exists.
- **پیگیری درخواست دسته چک** (S-145).

**گزارش چک‌های واگذار شده** (other banks) and **… داخلی** (internal) open the report filter (S-148). Choose a status; other-bank reports outside **در جریان** also take a date range of at most 30 days. **مشاهده نتیجه** opens the list (S-153). Home → **کارتابل** (S-154) has waiting/track/done tabs. The paper-cheque task opens S-155 and the chequebook-request task opens S-156; approve and reject only show notices. Private CQ-RECOVERY evidence and QA: `local/evidence/cheques/`. Acceptance: 88 JVM / 110 device tests, 0 skipped; lint 0 errors / 117 warnings, identical diagnostics to baseline; baseline 83 / 105. Stop before FR-20.

## FR-20 digital cheques (#78, D-021)

From the cheque menu (Home → **چک**):
- **فعالسازی چکاد** opens S-157 in the inactive state. **درخواست فعالسازی** shows the description and Hamun warning, then a notice; the Hamun app is never opened. The demo entry **امضای چکاد فعال — نمونهٔ مستقل** shows the active state, with sync and deactivate confirmations that end in notices.
- **کارتابل چک دیجیتال** opens S-159. Search by Sayad ID (`…0201`, `…0202`); a row opens S-158, and **واگذاری چک** opens S-151 with the cheque fixed.
- **واگذاری چک دیجیتال** opens S-151 with the assigned-cheque picker.

On S-151, **تایید اطلاعات** opens S-152; its final **تایید** only shows a notice. Private DC-RECOVERY evidence and QA: `local/evidence/digital-cheques/`. Acceptance: 93 JVM / 115 device tests, 0 skipped; lint 0 errors / 117 warnings, identical diagnostics to baseline; baseline 89 / 111. Stop before FR-16.

## FR-16 vehicle hub (#79, D-021)

Home → **خدمات خودرو** opens the vehicle menu (S-253). The toll, document and pollution items open the saved plates (S-256); **طرح آلودگی هوا** shows automobile plates only. **پلاک‌های فعال** and **وضعیت گواهینامه** open the contacts (S-246), and **نمره منفی گواهینامه** opens the licences (S-248). **سوابق پرداخت** opens the history menu (S-254). In a list, **سوابق استعلام** opens S-252 and **حذف** asks before removing the record locally. On the road-toll plate lists, selecting a record or adding a new one opens the FR-17 inquiry; everywhere else it stops with a notice until FR-18. Private VH-RECOVERY evidence and QA: `local/evidence/vehicles/`. Acceptance: 96 JVM / 118 device tests, 0 skipped; lint 0 errors / 117 warnings, identical diagnostics to baseline; baseline 93 / 115. Stop before FR-17.

## FR-17 road tolls (#80, D-021)

Home → **خدمات خودرو** → **عوارض سالیانه / عوارض طرح ترافیک / عوارض آزادراه / طرح آلودگی هوا** → a saved plate (or **پلاک جدید**) opens the inquiry.
- **Others' vehicles:** **دیگران** needs a valid national code (for example `5840573851`) and a `09…` mobile; annual also needs a VIN.
- **Inquiry:** **استعلام** asks for the fee source, then the local OTP (`12345`, never saved).
- **Results:** the first saved automobile plate has dues; select rows (traffic/freeway) and **پرداخت** opens the confirmation, whose final button only shows a notice. Pollution shows quota only.
- **Receipt:** the demo entry **رسید مستقل عوارض — نمونه** opens S-261.

Private TL-RECOVERY evidence and QA: `local/evidence/tolls/`. Acceptance: 100 JVM / 122 device tests, 0 skipped; lint 0 errors / 117 warnings, identical diagnostics to baseline; baseline 96 / 118. The D-021 Stage 1 batches are complete.

## Graph and replica profile (S3-01, #92)

`ReplicaGraph.kt` declares every transition: from, to, the control's test tags and its kind. `open()` refuses any move not declared there, so a device test fails if the declaration falls behind the screens. `ReplicaProfile.kt` holds the forms, features and user-only actions.

The JVM test `ReplicaProfileTest` builds `app_profiles/replica.profile.json` and fails if the committed file differs. After changing the graph or forms, regenerate it and rerun the check:

```bash
UPDATE_REPLICA_PROFILE=1 ./android/gradlew -p android --no-daemon :app:testDebugUnitTest --rerun-tasks
python tools/project_checks.py profile
```

Only `REAL` and `DEMO` edges reach the profile. `USER_ONLY` edges stay out, so the executor stops before any OTP, card-secret or payment step. Fields the bridge fills use `pageValue(...)` instead of `rememberSaveable`; never use it for a secret. S-065 stays page-local because one field holds a password in one mode. The bridge must call a control's handler only when the control is enabled: the Compose click action runs even on a disabled row.

Home → **مسیرهای نمایشی** (below the recent transactions) opens the demo menu. It lists every entry with no Home route, marked as a demo path, not a real-app route. The owner's taps in [graph validation](../reports/graph-validation.md) decide which of these become real Home links. So far the tiles **انتقال وجه** (S-193), **قبض** (S-209), **خیریه** (S-283) and **تسهیلات** (S-338) are real links, and S-071 opens from **پروفایل** → **تنظیمات برنامه** → **تنظیمات اعلان‌ها**.

The owner's second trace round (5 Nov 2026) added the Home tiles کارت به کارت, شارژ, صورتحساب, پشتیبانی, تسهیلات, تبدیل بانکی, بیمه and سوابق, and two menu pages with no recovered node, `D-001` (پشتیبانی) and `D-002` (چکاد). `D-` nodes are labelled `Designed for mock` in `navigation-graph.json`. The answers and what came of each are in the [validation sheet](../reports/graph-validation.md).

## The bridge (S3-02, #93)

The in-app executor lives in `android/app/src/main/java/org/ragbot/replica/bridge/`. Read
[the bridge docs](../bridge/README.md) first. The pull loop is off by default and exists only in
debug builds. To turn it on:

```bash
adb -s emulator-5554 reverse tcp:8100 tcp:8100
adb -s emulator-5554 shell touch /sdcard/Android/data/org.ragbot.replica/files/bridge.enabled
adb -s emulator-5554 shell am force-stop org.ragbot.replica
adb -s emulator-5554 shell am start -n org.ragbot.replica/.MainActivity
```

Run the app once first, so Android creates the folder. Remove the file to turn the loop off.
`connectedDebugAndroidTest` uninstalls the app, which removes the flag too.

The address is set at build time by `-PreplicaBackend=`. Its default is `http://127.0.0.1:8100`. The
pinned emulator runs with `restrict=on`, so `10.0.2.2` refuses connections, and host port 8000 is an
unrelated Docker service. `adb reverse` reaches the host without changing the emulator's isolation.

To start the backend and open the graph beside the emulator, follow
[try it](../bridge/try-it.md).

`BridgeReachTest` asks for all screens one by one and takes about six minutes.

## Complete replica (D-022)

Tap **ورود با امیرحسین کاظمی** on the front page for the intro, welcome and login pages; the demo user is in `customer.json`. **ورود به خانه** still goes straight to Home.

Every service runs against the local mock bank, so a confirm now changes balances and history for the session. Its result is a receipt page, a result dialog, or a failure dialog with the reason. See the [mock data runbook](mock-data.md).

The services added under D-022 use one form engine: `ServiceFlows.kt` draws the fields, and `ServiceCatalog.kt` lists each service's steps, its result page and what its confirm does. `ReplicaGraph.kt` and `ReplicaProfile.kt` read that list, so a new service needs no extra graph or form entries.

`RouteWalkTest` walks every plain route through Home and the menus, and `DemoWalkTest` runs the owner's demo walk with the money checked at the end.
