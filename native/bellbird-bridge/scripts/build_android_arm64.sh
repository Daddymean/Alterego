#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CRATE_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
REPO_ROOT="$(cd "${CRATE_DIR}/../.." && pwd)"
NDK_HOME="${ANDROID_NDK_HOME:-${ANDROID_HOME:-/opt/android-sdk}/ndk/27.2.12479018}"
API="${ANDROID_API:-24}"
TOOLCHAIN_BIN="${NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
LINKER="${TOOLCHAIN_BIN}/aarch64-linux-android${API}-clang"

if [[ ! -x "$LINKER" ]]; then
  echo "ERROR: Android NDK linker not found: $LINKER" >&2
  exit 1
fi

export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$LINKER"
# Enforce 16 KB (0x4000) ELF LOAD segment alignment for Android 15/16 (Pixel 10 Pro / Tensor G5).
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="${CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS:-} -C link-arg=-Wl,-z,max-page-size=16384"

cargo build --release --target aarch64-linux-android --manifest-path "${CRATE_DIR}/Cargo.toml"

SO_PATH="${CRATE_DIR}/target/aarch64-linux-android/release/libalterego_bellbird_jni.so"
test -f "$SO_PATH"

STAGE_DIR="${REPO_ROOT}/app/build/generated/bellbirdJniLibs/arm64-v8a"
mkdir -p "$STAGE_DIR"
cp -f "$SO_PATH" "${STAGE_DIR}/libalterego_bellbird_jni.so"
"${TOOLCHAIN_BIN}/llvm-strip" --strip-unneeded "${STAGE_DIR}/libalterego_bellbird_jni.so"

READELF="${TOOLCHAIN_BIN}/llvm-readelf"
"$READELF" -h "${STAGE_DIR}/libalterego_bellbird_jni.so" | grep -E 'Class:|Machine:'
"$READELF" -l "${STAGE_DIR}/libalterego_bellbird_jni.so" | grep LOAD
ls -lh "${STAGE_DIR}/libalterego_bellbird_jni.so"
