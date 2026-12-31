#!/usr/bin/env bash
set -uo pipefail

DIAG_DIR="$GITHUB_WORKSPACE/artifacts/android-test-diagnostics"
mkdir -p "$DIAG_DIR"

wait_for_service() {
  local service="$1"
  local start=$SECONDS
  until adb shell service check "$service" 2>&1 | grep -q found; do
    if (( SECONDS - start >= 300 )); then
      echo "Timed out waiting for Android service: $service"
      return 1
    fi
    sleep 2
  done
}

capture_diagnostics() {
  local reason="$1"
  echo "$reason" > "$DIAG_DIR/test-exit-status.txt"
  adb devices -l > "$DIAG_DIR/adb-devices.txt" 2>&1 || true
  adb logcat -b all -d -v threadtime > "$DIAG_DIR/logcat-all.txt" 2>&1 || true
  adb logcat -b crash -d -v threadtime > "$DIAG_DIR/crash-logcat.txt" 2>&1 || true
  adb shell dumpsys meminfo > "$DIAG_DIR/meminfo.txt" 2>&1 || true
  adb shell getprop > "$DIAG_DIR/getprop.txt" 2>&1 || true
  mkdir -p "$DIAG_DIR/test-report" "$DIAG_DIR/test-results"
  cp -R app/build/reports/androidTests/connected/debug/. "$DIAG_DIR/test-report/" 2>/dev/null || true
  cp -R app/build/outputs/androidTest-results/connected/debug/. "$DIAG_DIR/test-results/" 2>/dev/null || true
  if [[ -f "$RUNNER_TEMP/my-media-onnx-logcat.txt" ]]; then
    cp "$RUNNER_TEMP/my-media-onnx-logcat.txt" "$DIAG_DIR/onnx-checkpoints.txt"
  fi
  echo "Diagnostic files captured in $DIAG_DIR"
}

wait_for_service package || { capture_diagnostics "Android package service unavailable"; exit 1; }
wait_for_service activity || { capture_diagnostics "Android activity service unavailable"; exit 1; }

LOG_FILE="$RUNNER_TEMP/my-media-onnx-logcat.txt"
adb logcat -c || true
adb logcat -v threadtime -s MyMediaORTSmoke:I AndroidRuntime:E OrtSession:E libc:F DEBUG:F > "$LOG_FILE" 2>&1 &
LOGCAT_PID=$!
tail -n +1 -f "$LOG_FILE" &
TAIL_PID=$!

cleanup() {
  kill "$TAIL_PID" "$LOGCAT_PID" 2>/dev/null || true
  wait "$TAIL_PID" 2>/dev/null || true
  wait "$LOGCAT_PID" 2>/dev/null || true
}
trap cleanup EXIT

echo "Starting connected Android instrumentation tests (30-minute hard limit)."
python3 - <<'PY'
import subprocess
import sys
command = ["gradle", "--no-daemon", "--console=plain", "--stacktrace", "connectedDebugAndroidTest"]
try:
    result = subprocess.run(command, check=False, timeout=30 * 60)
    raise SystemExit(result.returncode)
except subprocess.TimeoutExpired:
    print("ONNX instrumentation exceeded the 30-minute hard limit.", flush=True)
    raise SystemExit(124)
PY
STATUS=$?

cleanup
trap - EXIT
capture_diagnostics "Instrumentation exit code: $STATUS"
echo "Final Android error log:"
adb logcat -d -v threadtime '*:E' || true
echo "Final ONNX smoke checkpoints:"
cat "$LOG_FILE" || true
exit "$STATUS"
