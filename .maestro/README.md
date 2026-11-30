# LittleBit Chat — Maestro on-device regression

Permanent UI/instrumentation regression suite for the arm64 APKs built by
`.github/workflows/build-android-apk.yml`. It drives a real Android surface
(emulator or your physical phone) through Maestro with stable text /
content-description selectors — never screen coordinates — and fails the run
on any failed **or skipped** test.

Nothing here touches the app: no Gradle dependencies, no manifest changes,
no telemetry, and the offline edition keeps its zero-network guarantee (all
downloads happen on the host, the model reaches the device over ADB).

## Layout

| Path | Purpose |
| --- | --- |
| `flows/01_launch.yaml` | Cold launch on fresh install, empty state, no crash surface |
| `flows/02a_model_load_direct.yaml` | Load GGUF staged into `files/models` (emulator / rooted) |
| `flows/02b_model_load_saf.yaml` | Load GGUF from `/sdcard/Download` via the system picker (unrooted phones) |
| `flows/03_consecutive_messages.yaml` | Two sends, two completed replies, context follow-up |
| `flows/04_stop_generation.yaml` | Stop cancels a long generation, composer returns to Send |
| `flows/05_prompt_lab.yaml` | Drawer → Prompt Inspector → Prompt Lab A/B run with measured TTFT |
| `flows/06_settings.yaml` | All six settings sub-pages listed, Diagnostics opens/returns |
| `flows/07_history_persistence.yaml` | `stopApp` + relaunch keeps session and finished replies |
| `flows/08_crash_recovery.yaml` | After `am force-stop`, cold start into persisted history |
| `run-local.sh` | One-command runner: device gate, install, checksum, staging, flows, JUnit gate |
| `../.github/workflows/maestro-regression.yml` | CI: arm64 KVM emulator per build; physical device on demand |

## Test model

`Qwen2.5-0.5B-Instruct-Q4_0.gguf` (~0.35 GB) — small enough for CI RAM and
fast enough for interactive flows, instruct-tuned so single-word probes are
reliable. Q4_0 also gets the app's ARM online repacking (2–3× faster
prefill). `MODEL_URL` / `MODEL_SHA256` are pinned in the workflow; the SHA-256
is the file's canonical LFS object id, and `run-local.sh` re-downloads only
on checksum mismatch and refuses to stage an unverified file. To pin a
different model, update both values together.

## Run on your physical device over ADB

Prereqs: arm64 Android phone, USB debugging on, host has `adb` + Maestro
(`curl -Ls https://get.maestro.mobile.dev | bash`).

```bash
# One-time: let the phone accept network ADB (do this over USB first)
adb tcpip 5555
adb connect <phone-ip>:5555

# Offline edition
APP_ID=com.littlebit.chat \
APK=littlebit-chat-offline-arm64.apk \
MODEL_URL=https://huggingface.co/bartowski/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/Qwen2.5-0.5B-Instruct-Q4_0.gguf \
MODEL_SHA256=c8cd5f37dd1235fb010c45316d4ff8af875e1a4e0ff368b4bf6cacb9053d4919 \
  ./.maestro/run-local.sh

# Standard edition — same command with:
# APP_ID=com.littlebit.chat.standard  APK=littlebit-chat-standard-arm64.apk
```

`run-local.sh` auto-detects rooting: with `adb root` it pushes the GGUF
straight into `files/models` (flow 02a); without root it pushes to
`/sdcard/Download` and the SAF picker flow (02b) links and loads it. The
script enforces: exactly one device, `arm64-v8a` ABI, APK installs, checksum
matches, and the JUnit report contains zero failures **and** zero skips.
Reports, screenshots and the staged model land in `maestro-report/`.

## Run from GitHub Actions

The companion workflow lives at `.github/workflows/maestro-regression.yml`:

- **Every green "Build Android APK" run** (push/PR to `main`) automatically
  launches the arm64 emulator job for both editions — the workflow listens
  via `workflow_run`; a red build keeps the run red, never "skipped = passed".
  Note: `workflow_run` only fires once this workflow file exists on the
  default branch, so the automatic leg activates when PR #25 merges; until
  then use `workflow_dispatch` from this branch.
- **Your physical device**: repo Settings → Secrets → `ADB_HOST`
  (`<phone-ip>:5555`, phone on the same network with `adb tcpip 5555` done).
  Then Actions → *Maestro device regression* → Run workflow →
  `device: physical`, pick the edition, optionally pin `build_run_id`
  (empty = latest green build on that branch). Failure evidence (screenshot,
  logcat, Maestro internals, JUnit XML) uploads as a run artifact.

## Selector policy

Selectors are literal strings taken from the Compose sources
(`contentDescription` on icon buttons: "Send", "Stop generation",
"Open menu", "Settings", "Copy reply"; visible text for titles/pills).
If a UI string changes, update the matching flow — a renamed label fails the
run loudly instead of silently passing. Flows contain no `optional:` steps
and no coordinates; `run-local.sh` rejects any JUnit report with skipped
tests, so skipped can never be reported as passed.

## Notes / known variance

- `02b` depends on the AOSP DocumentsUI picker; heavily skinned OEM pickers
  may need the file-row selector adjusted (it fails loudly until then).
- `04_stop_generation` assumes the model is still loaded; long idle gaps
  before running it may hit the idle-unload banner — re-run from `02`.
- Inference flows time-generously (`extendedTimeout`) because first-token
  latency on a 0.5B Q4 model ranges from seconds to a minute on warm phones.
