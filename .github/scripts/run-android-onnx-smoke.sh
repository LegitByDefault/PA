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

set +e
gradle --no-daemon --console=plain --stacktrace connectedDebugAndroidTest
status=$?
echo "Collecting all Android error logs for instrumentation failures."
adb logcat -d -v threadtime '*:E' || true
adb logcat -d -s MyMediaORTSmoke:I OrtSession:E || true
exit "$status"
