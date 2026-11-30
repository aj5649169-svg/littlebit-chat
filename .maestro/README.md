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
# Preferred: run the suite over USB.
#
# Wireless (Android 11+) uses TLS pairing. Do NOT run `adb tcpip 5555`:
# it exposes an unauthenticated plaintext ADB port on the local network.
adb pair <phone-ip>:<pairing-port>
adb connect <phone-ip>:<debug-port>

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
script enforces: exactly one device, `arm64-v8a` ABI, install succeeds,
checksum matches, **every** expected JUnit report exists, parses and contains
testcases, and the run has zero failures **and** zero skips. It installs with
`adb install -r -g` and never uninstalls the app, so persisted history is not
destroyed between runs. Reports, screenshots and the staged model land in
`maestro-report/`.

## Run from GitHub Actions

The companion workflow lives at `.github/workflows/maestro-regression.yml`:

- **Green "Build Android APK" runs on `main`** automatically launch the
  arm64 emulator job via `workflow_run`. The trigger is restricted to `main`
  and never runs pull-request code: a PR cannot reach this workflow's
  artifacts, tokens or the emulator. A failed or cancelled build is reported
  as failed/skipped, never as a pass.
- **Manual run**: Actions → *Maestro device regression* → Run workflow, pick
  the edition and the `build_run_id` that produced the APK. The job runs on
  GitHub's `ubuntu-24.04-arm` runner so the `arm64-v8a` system image is
  native; no x86 emulation shim is involved.

Physical devices remain supported through `run-local.sh` over USB or
Android 11+ TLS pairing (`adb pair`). Failure evidence (screenshot, logcat,
Maestro internals, JUnit XML) uploads as a run artifact.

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
- Inference flows wait generously (`extendedWaitUntil` timeouts) because
  first-token latency on a 0.5B Q4 model ranges from seconds to a minute on
  warm phones.
