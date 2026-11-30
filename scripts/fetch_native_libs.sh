#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# Fetches verified prebuilt native libraries (llama.cpp + stable-diffusion.cpp
# + ggml + libc++_shared, 16 KB aligned, arm64-v8a + x86_64) into
# app/build/prebuilt-jniLibs/ so CI, Release, and normal local builds skip
# 25+ minutes of CMake/C++ compilation.
#
# To compile from source instead (e.g. after editing app/src/main/cpp/*):
#   ./gradlew assembleDebug -Pwarped.buildNativeFromSource=true
# See scripts/package_native_libs.sh for publishing a new prebuilt bundle.
# ==============================================================================

cd "$(dirname "$0")/.."

NATIVE_TAG="native-v4.0.0"
NATIVE_ASSET="warped-native-libs-${NATIVE_TAG}.tar.gz"
NATIVE_SHA256="c9ebd37dd245f316b885434fd6256862e332231e55faf35c319dd3b2c6436d47"
NATIVE_URL="https://github.com/cotizcesar/warped/releases/download/${NATIVE_TAG}/${NATIVE_ASSET}"

DEST_DIR="app/build/prebuilt-jniLibs"
STAMP_FILE="${DEST_DIR}/.sha256"

if [ -f "$STAMP_FILE" ] && [ "$(cat "$STAMP_FILE")" = "$NATIVE_SHA256" ] && \
   [ -f "${DEST_DIR}/arm64-v8a/libwarped_sd.so" ] && \
   [ -f "${DEST_DIR}/arm64-v8a/libwarped_llama.so" ] && \
   [ -f "${DEST_DIR}/x86_64/libwarped_sd.so" ]; then
  echo "OK: prebuilt native libs (${NATIVE_TAG}) already present and verified"
  exit 0
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT
TMP_TAR="${TMP_DIR}/${NATIVE_ASSET}"

echo "==> Downloading ${NATIVE_ASSET} (${NATIVE_TAG})..."
curl -fL --retry 3 --retry-delay 2 -o "$TMP_TAR" "$NATIVE_URL"

ACTUAL_SHA="$(sha256sum "$TMP_TAR" | awk '{print $1}')"
if [ "$ACTUAL_SHA" != "$NATIVE_SHA256" ]; then
  echo "ERROR: SHA-256 mismatch for ${NATIVE_ASSET}!" >&2
  echo "  expected: ${NATIVE_SHA256}" >&2
  echo "  actual:   ${ACTUAL_SHA}" >&2
  exit 1
fi

rm -rf "$DEST_DIR"
mkdir -p "$DEST_DIR"
tar -xzf "$TMP_TAR" -C "$DEST_DIR"
echo "$NATIVE_SHA256" > "$STAMP_FILE"

COUNT="$(find "$DEST_DIR" -name '*.so' | wc -l)"
echo "OK: extracted ${COUNT} verified 16KB-aligned native libraries into ${DEST_DIR}"
