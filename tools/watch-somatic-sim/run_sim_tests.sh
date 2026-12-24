#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
build="$here/build"
mkdir -p "$build/frames"

cc="${CC:-gcc}"
"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$root/firmware/watch-esp32s3/components/companion_protocol/include" \
  -I "$root/firmware/watch-esp32s3/components/somatic_hud/include" \
  -I "$here" \
  "$root/firmware/watch-esp32s3/components/companion_protocol/companion_protocol.c" \
  "$root/firmware/watch-esp32s3/components/companion_protocol/companion_downlink.c" \
  "$root/firmware/watch-esp32s3/components/companion_protocol/companion_runtime.c" \
  "$root/firmware/watch-esp32s3/components/somatic_hud/somatic_hud.c" \
  "$here/somatic_hud_fb.c" \
  "$here/test_somatic_sim.c" \
  -o "$build/test_somatic_sim"

"$build/test_somatic_sim" "$build/frames"
