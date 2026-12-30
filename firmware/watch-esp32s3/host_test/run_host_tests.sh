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

"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/companion_protocol/include" \
  "$here/../components/companion_protocol/companion_protocol.c" \
  "$here/../components/companion_protocol/companion_downlink.c" \
  "$here/test_downlink.c" -o "$build/test_downlink"
"$build/test_downlink"

# firmware main.c compiled against stub ESP-IDF/FreeRTOS headers (mutex release on error paths)
"$cc" -std=gnu11 -Wall -Wextra -Werror -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/stubs" -I "$here/../main" -I "$here/../components/companion_protocol/include" \
  "$here/test_main_host.c" "$here/../main/main.c" \
  "$here/../components/companion_protocol/companion_protocol.c" \
  "$here/../components/companion_protocol/companion_downlink.c" \
  -Wl,--wrap=cp_chunker_init -o "$build/test_main_host"
"$build/test_main_host"
for scenario in full new-version init open read-id invalid-id write-id read-epoch write-epoch commit existing pending read-pending pair-epoch pair-id pair-commit pair-ok pair-clear-fail pair-marker-clear; do
  "$build/test_main_host" "$scenario"
done
# Actual downlink glue must not enter the parser while scope identity is held.
"$cc" -std=gnu11 -Wall -Wextra -Werror -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/stubs" -I "$here/../main" -I "$here/../components/companion_protocol/include" \
  "$here/test_downlink_scope.c" "$here/../main/companion_downlink_app.c" \
  "$here/../components/companion_protocol/companion_protocol.c" \
  "$here/../components/companion_protocol/companion_downlink.c" \
  -Wl,--wrap=cp_down_on_write -o "$build/test_downlink_scope"
"$cc" -std=c11 -Wall -Wextra -Werror -fsanitize=address,undefined \
  -I "$here/../main" -I "$here/../components/companion_protocol/include" \
  "$here/test_board_lab_model.c" "$here/../main/board_lab_model.c" -o "$build/test_board_lab_model"
"$build/test_board_lab_model"
"$build/test_downlink_scope"
"$build/test_companion_protocol"

"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/watch_power/include" \
  -I "$here/../components/gadgetbridge_ble/include" \
  "$here/../components/watch_power/watch_power.c" \
  "$here/../components/gadgetbridge_ble/gadgetbridge_ble.c" \
  "$here/test_sylkron_power_gb.c" -lm -o "$build/test_sylkron_power_gb"
"$build/test_sylkron_power_gb"

"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/buzzlink_audio/include" \
  "$here/../components/buzzlink_audio/buzz_crc16.c" \
  "$here/../components/buzzlink_audio/buzz_proto.c" \
  "$here/../components/buzzlink_audio/buzz_audio_watch.c" \
  "$here/test_buzzlink_audio.c" -lm -o "$build/test_buzzlink_audio"
"$build/test_buzzlink_audio"

"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/live_peer/include" \
  -I "$here/../components/buzzlink_audio/include" \
  "$here/../components/live_peer/live_peer.c" \
  "$here/../components/buzzlink_audio/buzz_audio_watch.c" \
  "$here/test_live_peer.c" -lm -o "$build/test_live_peer"
"$build/test_live_peer"

"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/slate_cards/include" \
  -I "$here/../components/watch_power/include" \
  "$here/../components/slate_cards/slate_config.c" \
  "$here/../components/slate_cards/slate_state.c" \
  "$here/../components/slate_cards/slate_layout.c" \
  "$here/../components/slate_cards/slate_ble_transport.c" \
  "$here/test_slate_cards.c" -lm -o "$build/test_slate_cards"
"$build/test_slate_cards"

"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/voice_dial/include" \
  -I "$here/../components/watch_power/include" \
  "$here/../components/voice_dial/voice_dial.c" \
  "$here/test_voice_dial.c" -lm -o "$build/test_voice_dial"
"$build/test_voice_dial"

"$cc" -std=c11 -Wall -Wextra -Werror -Wconversion -pedantic -O1 -g \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I "$here/../components/deskbot_face/include" \
  -I "$here/../components/watch_power/include" \
  "$here/../components/deskbot_face/deskbot_face.c" \
  "$here/test_deskbot_face.c" -lm -o "$build/test_deskbot_face"
"$build/test_deskbot_face"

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

rm -rf "$build/kotlin_down"
"$kotlinc_bin" -nowarn -d "$build/kotlin_down" "$src/CompanionEvent.kt" "$src/ble/CompanionBleProtocol.kt" "$src/ble/CompanionDownlink.kt" "$here/kotlin/KotlinDownlinkCrossCheck.kt" > "$build/kotlinc_down.log" 2>&1 || { cat "$build/kotlinc_down.log"; exit 1; }
java -cp "$build/kotlin_down:$stdlib" com.example.data.companion.ble.KotlinDownlinkCrossCheckKt "$build" "$build/test_downlink"
