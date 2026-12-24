#!/usr/bin/env bash
# Host unit tests for firmware/watch-esp32s3/components/companion_protocol, plus a
# byte-for-byte cross-check against the phone's Kotlin CompanionWireCodec /
# CompanionFrameCodec / CompanionFrameAssembler.
#
# Needs: gcc. For the cross-check also kotlinc (on PATH, $KOTLINC, or
# /workspace/hax/tools/kotlinc/bin/kotlinc). The cross-check is skipped (not
# failed) if kotlinc is unavailable, unless REQUIRE_KOTLIN=1.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../../.." && pwd)"
build="$here/build"
mkdir -p "$build"

cc="${CC:-gcc}"
"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/companion_protocol/include" \
  "$here/../components/companion_protocol/companion_protocol.c" \
  "$here/test_companion_protocol.c" -o "$build/test_companion_protocol"
"$build/test_companion_protocol"

"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/companion_protocol/include" \
  "$here/../components/companion_protocol/companion_protocol.c" \
  "$here/../components/companion_protocol/companion_downlink.c" \
  "$here/test_downlink_and_reflex.c" -o "$build/test_downlink_and_reflex"
"$build/test_downlink_and_reflex"

src="$root/app/src/main/java/com/example/data/companion"
kotlin_srcs=("$src/CompanionEvent.kt" "$src/ble/CompanionBleProtocol.kt" "$src/ble/CompanionWireCodec.kt" "$here/kotlin/KotlinCrossCheck.kt")
rm -rf "$build/kotlin"
kotlinc_bin=""
if [[ -n "${KOTLINC:-}" ]]; then
  kotlinc_bin="$KOTLINC"
elif command -v kotlinc >/dev/null 2>&1; then
  kotlinc_bin="$(command -v kotlinc)"
elif [[ -x /workspace/hax/tools/kotlinc/bin/kotlinc ]]; then
  kotlinc_bin=/workspace/hax/tools/kotlinc/bin/kotlinc
fi
if [[ -n "$kotlinc_bin" ]]; then
  "$kotlinc_bin" -nowarn -d "$build/kotlin" "${kotlin_srcs[@]}" > "$build/kotlinc.log" 2>&1 || { cat "$build/kotlinc.log"; exit 1; }
else
  if [[ "${REQUIRE_KOTLIN:-0}" == 1 ]]; then echo "Kotlin cross-check required but kotlinc not found"; exit 1; fi
  echo "SKIP: Kotlin cross-check (kotlinc not found; install from https://github.com/JetBrains/kotlin/releases or set KOTLINC)"
  exit 0
fi

"$build/test_companion_protocol" --dump > "$build/c_vectors.txt"
stdlib="$(dirname "$(readlink -f "$kotlinc_bin")")/../lib/kotlin-stdlib.jar"
java -cp "$build/kotlin:$stdlib" com.example.data.companion.ble.KotlinCrossCheckKt "$build/c_vectors.txt"
