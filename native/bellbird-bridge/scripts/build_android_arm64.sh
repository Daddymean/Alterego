#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CRATE_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
NDK_HOME="${ANDROID_NDK_HOME:-${ANDROID_HOME:-/opt/android-sdk}/ndk/27.2.12479018}"
API="${ANDROID_API:-24}"
LINKER="${NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android${API}-clang"

if [[ ! -x "$LINKER" ]]; then
  echo "ERROR: Android NDK linker not found: $LINKER" >&2
  exit 1
fi

export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$LINKER"
cargo build --release --target aarch64-linux-android --manifest-path "${CRATE_DIR}/Cargo.toml"

SO_PATH="${CRATE_DIR}/target/aarch64-linux-android/release/libalterego_bellbird_jni.so"
test -f "$SO_PATH"
READELF="${NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
"$READELF" -h "$SO_PATH" | grep -E 'Class:|Machine:'
ls -lh "$SO_PATH"
