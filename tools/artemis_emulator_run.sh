#!/usr/bin/env bash
# Only invoked inside a new loopback-only network namespace by the manual QA job.
set -euo pipefail
: "${ANDROID_SDK_ROOT:?}" "${ANDROID_AVD_HOME:?}" "${QA_ARCHIVE:?}" "${QA_APK:?}" "${QA_PYTHON:?}"
case "$(ls /sys/class/net | paste -sd, -)" in lo) ;; *) echo 'Emulator host has non-loopback interfaces; stopped.' >&2; exit 1;; esac
ADB="$ANDROID_SDK_ROOT/platform-tools/adb"
EMU="$ANDROID_SDK_ROOT/emulator/emulator"
SERIAL=emulator-5554
# No remote ADB server, TCP/IP devices, snapshots, keys, recordings or host sharing.
"$ADB" start-server >/dev/null
"$EMU" -avd artemis-lab -port 5554 -no-window -no-audio -no-boot-anim -no-snapshot -wipe-data -gpu swiftshader_indirect -no-metrics >/dev/null 2>&1 &
emu_pid=$!
cleanup() { kill "$emu_pid" 2>/dev/null || true; wait "$emu_pid" 2>/dev/null || true; "$ADB" kill-server >/dev/null 2>&1 || true; }
trap cleanup EXIT
for ((i=0;i<90;i++)); do
  kill -0 "$emu_pid" 2>/dev/null || { echo 'Emulator exited before boot.' >&2; exit 1; }
  if [[ "$("$ADB" devices | awk 'NR>1 && NF {print $1,$2}')" == 'emulator-5554 device' ]] && [[ "$(timeout 5 "$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then
    # This is the only boot-time input; device is a fresh emulator in our namespace.
    "$ADB" -s "$SERIAL" shell wm dismiss-keyguard >/dev/null
    args=(--archive "$QA_ARCHIVE" --apk "$QA_APK" --adb "$ADB")
    if [[ -n "${QA_ARTEMIS_PYTHON:-}" ]]; then
      args+=(--observer-python "$QA_ARTEMIS_PYTHON")
    fi
    "$QA_PYTHON" tools/artemis_emulator.py "${args[@]}"
    exit 0
  fi
  sleep 2
done
echo 'Emulator did not boot in the bounded window.' >&2
exit 1
