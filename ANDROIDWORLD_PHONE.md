# AndroidWorld Phone

[中文手机使用步骤](ANDROIDWORLD_PHONE.zh-CN.md)

An independent Android application (`edu.cs211.androidworld`) that runs task orchestration, accessibility observation/actions, fixture preparation, independent evaluation and result storage on the phone. Only model inference is remote: the phone calls Google's Gemini API over HTTPS. No ADB, desktop Python process or laptop server is used by a workload run.

The existing Project B application and Binder analysis backend are unchanged. The workload is a separate Gradle module (`:workload`) and installs alongside Project B.

## Scope and provenance

This is a **rootless adaptation of three AndroidWorld Markor tasks**, not an implementation of all 116 tasks and not an official leaderboard-equivalent environment.

- `MarkorCreateNote`: create a named note with specified contents.
- `MarkorEditNote`: replace the contents of a prepared note.
- `MarkorMoveNote`: move a prepared note from `Source` to `Destination`.

Source reference: [google-research/android_world](https://github.com/google-research/android_world), inspected revision `55ddaf5edc6f6c25673aed343907d5b9dca66f84`. Task definitions: `android_world/task_evals/single/markor.py`; upstream license: Apache-2.0. This adapter is independently implemented in Java and preserves the task objectives, with these recorded differences:

1. Fixtures use a persisted Storage Access Framework grant and a unique owned run directory, instead of root/ADB commands and private application snapshots.
2. The device clock is not changed. These three objectives do not depend on dates.
3. Files and task text are deterministic for a saved seed, but their generator differs from upstream. Each result saves the actual parameters and initial/expected contents.
4. Evaluation compares the complete test file set and normalized text (CRLF converted to LF; boundary whitespace stripped). Distractor modifications, missing files, extra files, or a copied-but-not-moved source fail evaluation. This differs from upstream's fuzzy matching.
5. Each run rebuilds Markor's activity task (without clearing app data) and opens its own directory through Markor 2.10.9's `EXTRA_PATH` contract. The first UI must contain the current run identity and the two prepared distractor notes before anything is sent to the model. This prevents a cancelled run's editor/dialog from leaking into the next run. It does not reproduce the upstream home-screen starting condition.
6. The current agent is text-only, using UI trees and bounded action history. It does not send screenshots.

Do not mix these results with the existing formal W0/W1/W2 Binder dataset or quote them as official AndroidWorld scores.

## Install and configure

The application supports Android 11+; the development target is an unrooted OPPO Find X7, Android 16. Use JDK 17, Android SDK platform 35 and the repository's Gradle wrapper:

```powershell
$env:ANDROID_HOME = 'C:\Users\xumin\AppData\Local\Android\Sdk'
.\android\gradlew.bat -p android :workload:assembleDebug :workload:lintDebug
adb -s DEVICE_SERIAL install -r android/workload/build/outputs/apk/debug/workload-debug.apk
```

Install the exact AndroidWorld Markor fixture app:

- URL: `https://storage.googleapis.com/gresearch/android_world/net.gsantner.markor_146.apk`
- Package: `net.gsantner.markor`
- Version: `2.10.9`, versionCode `146`
- SHA-256: `1a328c5324b3b33d6cb4d55085637707252569d98c0ffe1cb7089aebbd903256`

Use the phone's normal installation confirmation flow. Complete Markor's onboarding. This upstream version requires **Manage all files** access, a broad permission held by Markor itself; a dedicated notebook directory does not turn it into an OS-level sandbox. Grant it only with the device owner's explicit approval. The runner itself requests only a dedicated SAF directory, not Manage all files.

In AndroidWorld Phone:

1. Choose a local internal-storage folder named `AndroidWorldPhone`, for example `Documents/AndroidWorldPhone`. The folder picker provides a persisted read/write grant. The runner creates a fresh `aw_<16 hex digits>` subdirectory; it never resets the selected root.
2. Enable **AndroidWorld task control** in Accessibility settings and allow its status notification.
3. Complete Markor setup; set its notebook root to the same test folder for convenient manual inspection. The workload also supplies its exact run directory when launching Markor.
4. Create your own credential at [Google AI Studio](https://aistudio.google.com/apikey). Enter it on the phone, then tap **Save key and list available models**. Select a text-capable Gemini model available to your account. **Test model response** sends only a fixed `READY` prompt, without phone UI. Create/edit verification used `gemini-3.6-flash`; its daily model quota was subsequently exhausted, so further verification uses the separate stable `gemini-3.5-flash-lite` model with `MEDIUM` thinking. Requested/resolved model IDs are recorded per run; `gemini-3.8-flash` remains selectable but returned timeouts and HTTP 503 during initial testing. The obsolete `gemini-3.5-flash` alias routes to 3.6 according to Google; use the explicit current ID.
5. Choose a task and seed, tap **Start workload**, and confirm the visible notice about sending test UI text to Google Gemini.
6. Keep the phone unlocked with the screen on, and avoid operating it during the run. Stop from the persistent notification if necessary. A task has at most 40 decisions and a 12-minute deadline.
7. Return to the runner to export JSON and optionally delete **only that run's owned test directory**. Results and event journals remain available after cleanup.

Network access and API quota are required. Model discovery proves that the phone can authenticate and retrieve a model list; it does not by itself prove that a generation call has quota or that a task was completed. Decisions use Gemini's SSE streaming API, JSON mode and strict local action validation. 3.6/3.8 Flash use the supported `LOW` thinking setting. The 3.5 Flash-Lite adapter explicitly uses `MEDIUM` for multi-step planning, rather than its provider-default minimal effort. Up to 20 recent actions are retained with their original target labels and screen titles, so obsolete indexes do not erase the meaning of previous operations. Connections have a 15-second connect timeout and a 120-second read timeout, with at most three attempts for timeouts/429/503. Transient quota retries use bounded exponential backoff and honor a structured provider retry delay up to 60 seconds; structured daily quota exhaustion stops immediately. Only fixed quota categories and numeric retry delays are recorded, never raw provider error bodies. A separate task timer aborts pending requests at the overall deadline. Provider errors are saved as errors, not agent successes.

## Credentials and data flow

This is a personal, user-supplied-key research build. It stores the credential encrypted with an Android Keystore AES-GCM key and never includes it in the APK, Git, run results or event journal. Configuration screens are protected from screenshots, password fields are not saved in activity state, backups/device transfer are excluded, redirects are disabled, and provider error bodies are not journaled. Device compromise or an instrumented client can still expose a client-side credential; use an appropriate managed backend/Firebase AI Logic architecture before distributing a shared-key application.

The model receives the goal, current accessible Markor UI text/control properties and recent actions. Model actions pass a fixed JSON allowlist, index/type validation and additional task-navigation checks. The executor refuses to act if another app is foreground or the UI has changed during inference. There is no model-controlled shell, arbitrary intent or arbitrary app-launch action. These checks are defense in depth, not a replacement for Markor's OS permissions.

## Results

Internal app storage contains `files/runs/<run-id>/result.json` and `events.jsonl`. Export bundles both into one JSON document using the Android document picker. Records include the task, seed, goal, requested and resolved model versions, optional provider token metadata, initial and expected files, final actual files where evaluation completed, monotonic timestamps, model and action durations, network phases (without credential headers), error status and adaptation list.

`agent_done`, `evaluator_success`, and `successful` are separate. Success requires both an explicit agent completion and a passing file evaluator. Cancellation, process death, timeouts, invalid actions and unsupported states are never converted to success. Interrupted runs preserve evidence and require a new run; they do not silently resume partially changed fixtures.

## Verification

Host fixture/evaluator tests are in `tests/androidworld/WorkloadSpecTest.java`. The device instrumentation class tests Android JSON parsing, invalid actions, cancellation before network access, Keystore encryption, real SAF fixture preparation/read-back, good and bad evaluation, damaged distractors, wrong ownership markers and scoped cleanup.

```powershell
.\tools\Test-AndroidWorld.ps1
.\tools\Test-AndroidWorld.ps1 -DeviceSerial DEVICE_SERIAL
```

Instrumentation force-stops its target process. On OPPO this can leave the accessibility service marked crashed; toggle only **AndroidWorld task control** off/on afterwards. UIAutomator's default automation connection also temporarily suppresses other accessibility services. **Do not run UIAutomator while a workload is active**; inspect the application journal instead. Live cloud-agent validation is separate from instrumentation. Dismiss Markor's one-time onboarding, changelog and rating dialogs before starting a workload.

See `artifacts/androidworld/validation/` for recorded validation receipts. Interpret host/device test receipts separately from live Gemini task results. Selected successful demonstrations do not represent the success rate over development attempts.

## Recorded phone demonstrations (2026-12-07)

Device: OPPO Find X7 / PHZ110, Android 16, no root; Markor 2.10.9; seed 30. The three selected demonstrations below used `gemini-3.5-flash-lite` with `MEDIUM` thinking. Both agent completion and independent file evaluation passed.

| Task | Decisions | End-to-end seconds |
| --- | ---: | ---: |
| Create note | 9 | 40.084 |
| Edit note | 4 | 19.210 |
| Move note | 8 | 26.614 |

The move run finished while ADB was disconnected; no desktop process supplied observations, actions, fixtures or evaluation. Its build preceded the final clarification of quoted create/edit goal text; exact known APK hashes are included in the receipt. These selected demonstrations are not a statistical success-rate claim. Earlier 3.6 results and selected failed development runs are recorded separately in [live-tasks.json](artifacts/androidworld/validation/live-tasks.json). Raw phone UI traces remain local.

Final checks: 94 host assertions, 54 real-device assertions, the existing 37 Python tests and four frontend suites passed; both Android modules built; Lint reported 0 errors and 13 warnings.

## Recovery

The pre-workload source checkpoint is commit `4b2326ec0bdb6d3c449e36be4ee4d083270f3b66`, pushed with tag `backup/pre-androidworld-20261207`.

To inspect the old code without overwriting current work, create a separate checkout of that tag. This application has a different package name, so uninstalling `edu.cs211.androidworld` removes the runner without replacing Project B. User-created exported files are not removed by uninstalling. Markor permissions are managed independently in Android Settings.

## Traced three-task pilot

The phone-local runner is unchanged. Host-side tools can start one Perfetto session per task through an explicit readiness handshake, then pull only the task journal and results. The helper stops using UIAutomator before the task begins. Run while the phone is unlocked and connected to ADB:

```powershell
python tools/capture_phone_workloads.py --serial DEVICE_SERIAL --output runs/androidworld-pilot/runs
python tools/report_phone_workloads.py runs/androidworld-pilot
python -m backend.server --port 8766 --runs runs/androidworld-pilot/runs
```

Open `runs/androidworld-pilot/index.html` for a self-contained interactive report, or select **AndroidWorld Phone** in the analyzer and choose a task in Run history. The report includes a local ZIP with raw traces, task journals and per-target JSON/CSV. API credentials are never read by the host tools. Keep raw device traces and UI journals local; they are not part of the published code.

The timeline aligns native `elapsedRealtimeNanos` timestamps through Perfetto BOOTTIME snapshots. It shows observation, model API round-trip and action intervals alongside runner/Markor Binder frequencies. Interval details include observed Binder slice IDs; chronological overlap does not prove causality. Core candidates now include observed accessibility control requests, while node queries remain context.

Trace quality and task success are independent. The pilot is excluded from the formal W0/W1/W2 datasets and overhead comparison. The capture limit is 600 seconds; a task exceeding the trace window is not reported as fully covered. Each native task still has its own existing 12-minute deadline.

The 2026-12-07 OPPO pilot passed all three task evaluators: create 21.066 s, edit 14.900 s, move 32.349 s. All three traces fully cover their task windows with no reported loss. Clock mappings had 0 ns offset and spread. Each task was run once with seed 30 and Gemini 3.5 Flash-Lite / MEDIUM; these are diagnostic examples, not a statistical benchmark score.
