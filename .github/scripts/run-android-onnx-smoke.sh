#!/usr/bin/env bash
set -euo pipefail

wait_for_service() {
  local service="$1"
  local start=$SECONDS
  until adb shell service check "$service" | grep -q found; do
    if (( SECONDS - start >= 300 )); then
      echo "Timed out waiting for Android service: $service"
      return 1
    fi
    sleep 2
  done
}

wait_for_service package
wait_for_service activity

# Stream test checkpoints while instrumentation is running. Previously logs
# were collected only after Gradle exited, hiding the exact operation that hung.
LOG_FILE="$RUNNER_TEMP/my-media-onnx-logcat.txt"
adb logcat -c
adb logcat -v threadtime -s MyMediaORTSmoke:I AndroidRuntime:E OrtSession:E > "$LOG_FILE" 2>&1 &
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
# macOS does not ship GNU timeout. Use Python's standard-library process
# timeout instead, preserving Gradle's live output and avoiding a missing
# command turning the integration test into a false failure.
set +e
python3 - <<'PY'
import subprocess
import sys

command = [
    "gradle", "--no-daemon", "--console=plain", "--stacktrace",
    "connectedDebugAndroidTest",
]
try:
    result = subprocess.run(command, check=False, timeout=30 * 60)
    raise SystemExit(result.returncode)
except subprocess.TimeoutExpired:
    print("ONNX instrumentation exceeded the 30-minute hard limit.", flush=True)
    raise SystemExit(124)
PY
status=$?
set -e

echo "Instrumentation exit code: $status"
echo "Final Android error log:"
adb logcat -d -v threadtime '*:E' || true
echo "Final ONNX smoke checkpoints:"
cat "$LOG_FILE" || true
exit "$status"
