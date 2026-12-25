#!/usr/bin/env bash
# Host unit tests for firmware/watch-esp32s3/components/companion_protocol, plus
# a type-checked GCC compile gate for all ESP-IDF main/*.c firmware files, plus
# an optional kotlinc byte-for-byte cross-check against Android Kotlin codecs.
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

"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/companion_protocol/include" \
  "$here/../components/companion_protocol/companion_protocol.c" \
  "$here/../components/companion_protocol/companion_downlink.c" \
  "$here/../components/companion_protocol/companion_runtime.c" \
  "$here/test_watch_runtime.c" -o "$build/test_watch_runtime"
"$build/test_watch_runtime"

"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/companion_protocol/include" \
  -I "$here/../components/somatic_hud/include" \
  "$here/../components/companion_protocol/companion_protocol.c" \
  "$here/../components/companion_protocol/companion_downlink.c" \
  "$here/../components/companion_protocol/companion_runtime.c" \
  "$here/../components/somatic_hud/somatic_hud.c" \
  "$here/test_cross_project_soak.c" -o "$build/test_cross_project_soak"
"$build/test_cross_project_soak"

# Compile-check every ESP-IDF firmware source file against minimal v5.5 stub headers.
fw_checks=0
for src_c in "$here/../main/main.c" "$here/../main/ble_gatt_server.c" "$here/../main/wake_word_engine.c" "$here/../main/board_waveshare_206.c"; do
  "$cc" -std=c11 -D_DEFAULT_SOURCE -D_POSIX_C_SOURCE=200809L \
    -Wall -Wextra -Werror -Wconversion -O1 -c \
    -I "$here/idf_stubs" \
    -I "$here/../components/companion_protocol/include" \
    -I "$here/../components/somatic_hud/include" \
    -I "$here/../main" \
    "$src_c" -o "$build/$(basename "$src_c").o"
  fw_checks=$((fw_checks + 1))
done
echo "PASSED: $fw_checks ESP-IDF main/*.c host compile checks, 0 failures"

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
