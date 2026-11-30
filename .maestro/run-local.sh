#!/usr/bin/env bash
# LittleBit Chat Maestro regression runner.
#
# Works identically on CI (emulator or a network-attached physical device)
# and on a developer machine with a USB/ADB device. One APK, one edition,
# one device per invocation — run it twice to cover both editions.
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
# failed flow, or a JUnit report that contains failures OR skipped tests.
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

command -v adb >/dev/null || { echo "adb not found (install Android platform-tools)"; exit 1; }
command -v "$MAESTRO" >/dev/null || { echo "maestro not found: curl -Ls https://get.maestro.mobile.dev | bash"; exit 1; }

# --- 1. Device gate: exactly one device, ARM64, app installed later ---------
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

# --- 2. Install the freshly built APK ---------------------------------------
adb uninstall "$APP_ID" >/dev/null 2>&1 || true
adb install -r "$APK"
adb shell pm dump "$APP_ID" | grep -q "codePath" || { echo "Install failed"; exit 1; }

# --- 3. Fetch + checksum-verify the test model ------------------------------
mkdir -p "$REPORT_DIR"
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
  FLOW_02="${FLOW_02:-02b_model_load_saf.yaml}"
  echo "Model staged to /sdcard/Download (SAF picker flow)"
fi

# --- 5. Run flows in order ---------------------------------------------------
# 08 needs a dead process first; the kill happens right before that flow.
FLOWS=(
  01_launch.yaml
  "$FLOW_02"
  03_consecutive_messages.yaml
  04_stop_generation.yaml
  05_prompt_lab.yaml
  06_settings.yaml
  07_history_persistence.yaml
)
for f in "${FLOWS[@]}"; do
  echo "::group::maestro $f"
  "$MAESTRO" test -e APP_ID="$APP_ID" -e MODEL_NAME="$MODEL_FILE" \
    --format junit --output "$REPORT_DIR/junit-$f.xml" "$FLOWS_DIR/$f"
  echo "::endgroup::"
done

# Crash recovery: kill the process, then require a clean cold start.
adb shell "am force-stop $APP_ID" || true
"$MAESTRO" test -e APP_ID="$APP_ID" -e MODEL_NAME="$MODEL_FILE" \
  --format junit --output "$REPORT_DIR/junit-08_crash_recovery.yaml.xml" \
  "$FLOWS_DIR/08_crash_recovery.yaml"

# --- 6. Gate: failures AND skipped tests both fail the run -------------------
python3 - "$REPORT_DIR" <<'PY'
import glob, sys, xml.etree.ElementTree as ET
report_dir = sys.argv[1]
bad = []
skipped_total = 0
for path in sorted(glob.glob(f"{report_dir}/junit-*.xml")):
    root = ET.parse(path).getroot()
    for case in root.iter("testcase"):
        name = f"{path}: {case.get('classname')}.{case.get('name')}"
        if case.find("failure") is not None or case.find("error") is not None:
            bad.append(name)
        if case.find("skipped") is not None:
            skipped_total += 1
            bad.append(name + " [SKIPPED]")
if skipped_total:
    print(f"REFUSING TO PASS: {skipped_total} skipped test(s) — skipped is not passed")
if bad:
    print("Failing/skipped cases:")
    print("\n".join(bad))
    sys.exit(1)
print("All Maestro flows passed with zero skips")
PY

echo "Maestro regression PASSED for $APP_ID"
