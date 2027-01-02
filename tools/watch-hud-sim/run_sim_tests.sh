#!/usr/bin/env bash
# Build and test the desktop watch HUD simulator. Usage: run_sim_tests.sh [build-dir] [export-dir]
# Set SANITIZE=1 to build with AddressSanitizer + UndefinedBehaviorSanitizer.
# SPDX-License-Identifier: MIT
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
build="${1:-$here/build}"
out="${2:-$build/screenshots}"
flags="-Wall -Wextra -Werror"
if [[ "${SANITIZE:-0}" == 1 ]]; then
  flags="$flags -O1 -g -fno-omit-frame-pointer -fsanitize=address,undefined -fno-sanitize-recover=all"
fi
cmake -S "$here" -B "$build" -G Ninja -DCMAKE_BUILD_TYPE=Debug \
  -DCMAKE_C_FLAGS="$flags" -DCMAKE_CXX_FLAGS="$flags" >/dev/null
cmake --build "$build" 2>&1 | tee "$build/build.log"
if grep -E 'warning:' "$build/build.log"; then echo "build warnings found" >&2; exit 1; fi
export ASAN_OPTIONS=detect_leaks=1:halt_on_error=1 UBSAN_OPTIONS=halt_on_error=1:print_stacktrace=1
"$build/test_hud_model"
rm -rf "$out"
"$build/watch_hud_sim" --headless --export-dir "$out"
# stdin preview mode: valid section 15 envelopes, then one rejected line.
set +e
printf '%s\n' \
  '{"v":1,"dev":"watch-01","ep":1,"seq":1,"ts":0,"ttl_ms":5000,"type":"state","body":{"state":"thinking"}}' \
  '{"type":"reply","body":{"turn":7,"text":"Hello from the phone","final":false}}' \
  '{"type":"reply","body":{"turn":7,"text":"Hello from the phone.","final":true}}' \
  '{"type":"supersede","body":{"turn":7}}' \
  '{"type":"state","body":{"state":"awake"}}' | "$build/watch_hud_sim" --preview-stdin
rc=$?
set -e
[[ $rc == 1 ]] || { echo "preview-stdin should reject exactly the invalid line (rc=$rc)" >&2; exit 1; }
python3 "$here/verify_screenshots.py" "$out"
"$build/virtual_watch_sim" --export-dir "$out"
python3 "$here/bmp_to_png.py" "$out"
echo "watch HUD + virtual watch simulator tests: OK"
