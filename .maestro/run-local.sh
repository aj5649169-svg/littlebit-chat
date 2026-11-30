#!/usr/bin/env bash
# LittleBit Chat Maestro regression runner.
#
# Works identically on CI (arm64 emulator) and on a developer machine with a
# USB/ADB device. One APK, one edition, one device per invocation — run it twice
# to cover both editions.
#
# Usage:
#   APP_ID=com.littlebit.chat \
#   APK=path/to/littlebit-chat-offline-arm64.apk \
#   MODEL_URL=https://.../Qwen2.5-0.5B-Instruct-Q4_0.gguf \
#   MODEL_SHA256=<sha256 of the GGUF> \
#     ./.maestro/run-local.sh
#
# Optional overrides:
#   MAESTRO_FLOWS_DIR=.maestro/flows   FLOW_02=02a_model_load_direct.yaml
#   STAGE_MODE=auto|direct|saf         REPORT_DIR=maestro-report
#   MAESTRO_BIN=maestro
#
# Hard rules: fails (exit 1) on any device/ABI mismatch, checksum mismatch,
# missing/empty/stale report, zero-testcase report, failed flow, or any skipped
# test. The app is installed with `-r` and never uninstalled: a run must not
# wipe the data it is supposed to test.
set -euo pipefail

APP_ID="${APP_ID:?Set APP_ID (com.littlebit.chat or com.littlebit.chat.standard)}"
APK="${APK:?Set APK to the built arm64 APK under test}"
MODEL_URL="${MODEL_URL:?Set MODEL_URL to the small GGUF used for inference flows}"
MODEL_SHA256="${MODEL_SHA256:?Set MODEL_SHA256 — the run refuses to stage an unverified model}"
FLOWS_DIR="${MAESTRO_FLOWS_DIR:-.maestro/flows}"
FLOW_02="${FLOW_02:-}"
STAGE_MODE="${STAGE_MODE:-auto}"
REPORT_DIR="${REPORT_DIR:-maestro-report}"
MAESTRO="${MAESTRO_BIN:-maestro}"
MODEL_FILE="${MODEL_FILE:-$(basename "$MODEL_URL")}"

[[ -f "$APK" ]] || { echo "APK not found: $APK"; exit 1; }
command -v adb >/dev/null || { echo "adb not found (install Android platform-tools)"; exit 1; }
command -v "$MAESTRO" >/dev/null || { echo "maestro not found: curl -Ls https://get.maestro.mobile.dev | bash"; exit 1; }

# --- 1. Device gate: exactly one device, ARM64 ------------------------------
mapfile -t DEVICES < <(adb devices | awk 'NR>1 && $2=="device" {print $1}')
if [[ "${#DEVICES[@]}" -ne 1 ]]; then
  echo "Expected exactly one connected adb device, found ${#DEVICES[@]}"; exit 1
fi
ABI="$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
case "$ABI" in
  arm64-v8a) ;;
  *) echo "Device ABI is '$ABI'; LittleBit Chat ships arm64-v8a only. Refusing to run."; exit 1 ;;
esac
RAM_GB=$(( $(adb shell cat /proc/meminfo | awk '/MemTotal/{print $2}') / 1048576 ))
echo "Device ${DEVICES[0]} arm64-v8a, ${RAM_GB} GiB RAM"

# --- 2. Install over the existing app (never uninstall) ---------------------
# `-r` replaces the APK in place; `-g` grants runtime permissions the flows
# need (microphone/notifications) without a manual dialog. No data is wiped:
# logout/uninstall would destroy the history that flow 07/08 verify.
adb install -r -g "$APK"
adb shell pm path "$APP_ID" | grep -q "package:" || { echo "Install failed"; exit 1; }

# --- 3. Fetch + checksum-verify the test model ------------------------------
mkdir -p "$REPORT_DIR"
# Remove reports from an earlier run: a stale XML must never satisfy the gate.
rm -f "$REPORT_DIR"/junit-*.xml
if [[ ! -f "$REPORT_DIR/$MODEL_FILE" ]] || ! echo "$MODEL_SHA256  $REPORT_DIR/$MODEL_FILE" | sha256sum --check --status; then
  curl -fL --retry 3 --retry-all-errors -C - -o "$REPORT_DIR/$MODEL_FILE" "$MODEL_URL"
fi
echo "$MODEL_SHA256  $REPORT_DIR/$MODEL_FILE" | sha256sum --check --status \
  || { echo "Model checksum mismatch — refusing to stage a corrupted/untrusted GGUF"; exit 1; }

# --- 4. Stage the model: direct (adb root) or SAF (/sdcard) ------------------
MODE="$STAGE_MODE"
if [[ "$MODE" == "auto" ]]; then
  if adb root >/dev/null 2>&1 && adb shell id 2>/dev/null | grep -q uid=0; then MODE="direct"; else MODE="saf"; fi
fi
if [[ "$MODE" == "direct" ]]; then
  adb shell "mkdir -p /data/data/$APP_ID/files/models"
  adb push "$REPORT_DIR/$MODEL_FILE" "/data/data/$APP_ID/files/models/$MODEL_FILE" >/dev/null
  FLOW_02="${FLOW_02:-02a_model_load_direct.yaml}"
  echo "Model staged directly into files/models"
else
  adb push "$REPORT_DIR/$MODEL_FILE" "/sdcard/Download/$MODEL_FILE" >/dev/null
  # Trigger media indexing so AOSP DocumentsUI displays the pushed file immediately.
  adb shell "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file:///sdcard/Download/$MODEL_FILE'" >/dev/null 2>&1 || true
  FLOW_02="${FLOW_02:-02b_model_load_saf.yaml}"
  echo "Model staged to /sdcard/Download (SAF picker flow)"
fi

# --- 5. Run flows in order ---------------------------------------------------
EXPECTED=(
  01_launch.yaml
  "$FLOW_02"
  03_consecutive_messages.yaml
  04_stop_generation.yaml
  05_prompt_lab.yaml
  06_settings.yaml
  07_history_persistence.yaml
  08_crash_recovery.yaml
)
for f in "${EXPECTED[@]}"; do
  if [[ "$f" == "08_crash_recovery.yaml" ]]; then
    # Crash recovery needs a dead process first.
    adb shell "am force-stop $APP_ID" || true
  fi
  echo "::group::maestro $f"
  "$MAESTRO" test -e APP_ID="$APP_ID" -e MODEL_NAME="$MODEL_FILE" \
    --format junit --output "$REPORT_DIR/junit-$f.xml" "$FLOWS_DIR/$f"
  echo "::endgroup::"
done

# --- 6. Gate: every report exists, parses, has cases, and has no skip --------
python3 - "$REPORT_DIR" "${EXPECTED[@]}" <<'PY'
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

report_dir = Path(sys.argv[1])
expected = sys.argv[2:]
problems = []
total = 0
for name in expected:
    path = report_dir / f"junit-{name}.xml"
    if not path.is_file():
        problems.append(f"{path}: MISSING report")
        continue
    if path.stat().st_size == 0:
        problems.append(f"{path}: EMPTY report")
        continue
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as error:
        problems.append(f"{path}: unparsable XML ({error})")
        continue
    cases = list(root.iter("testcase"))
    if not cases:
        problems.append(f"{path}: no testcases (a flow that ran nothing is not a pass)")
        continue
    for case in cases:
        total += 1
        label = f"{path.name}: {case.get('classname')}.{case.get('name')}"
        if case.find("failure") is not None or case.find("error") is not None:
            problems.append(label)
        if case.find("skipped") is not None:
            problems.append(label + " [SKIPPED]")

if problems:
    print("Maestro gate FAILED:")
    print("\n".join(problems))
    raise SystemExit(1)
print(f"Maestro gate passed: {total} testcases across {len(expected)} flows, zero skips")
PY

echo "Maestro regression PASSED for $APP_ID"
