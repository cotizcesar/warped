#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# Warped Native Libraries Packager (llama.cpp + stable-diffusion.cpp + ggml)
# ==============================================================================
# Packages the 22 stripped, 16 KB-aligned Release `.so` libraries produced by
# `app/src/main/cpp/CMakeLists.txt` (arm64-v8a + x86_64, NDK 27.2.12479018,
# c++_shared) into a versioned `.tar.gz` bundle ready for GitHub Releases.
#
# HOW TO REBUILD & PUBLISH A NEW NATIVE BUNDLE (whenever C++/JNI/llama.cpp/
# stable-diffusion.cpp changes):
#   1. Update pinned commits in scripts/fetch_third_party.sh & CMakeLists.txt
#      and run:  bash scripts/fetch_third_party.sh
#   2. Build & package:
#        bash scripts/package_native_libs.sh native-v4.0.1
#      (or pass --skip-build if stripReleaseDebugSymbols already ran)
#   3. Upload the archive to GitHub Releases:
#        gh release create native-v4.0.1 \
#          build/native-dist/warped-native-libs-native-v4.0.1.tar.gz \
#          --title "Warped Native Libraries (native-v4.0.1)" \
#          --notes "Prebuilt arm64-v8a + x86_64 llama.cpp + stable-diffusion.cpp (16 KB aligned)"
#   4. Update NATIVE_TAG and NATIVE_SHA256 in scripts/fetch_native_libs.sh.
# ==============================================================================

cd "$(dirname "$0")/.."

SKIP_BUILD=0
TAG="native-v4.0.0"

for arg in "$@"; do
  case "$arg" in
    --skip-build) SKIP_BUILD=1 ;;
    *) TAG="$arg" ;;
  esac
done

if [ "$SKIP_BUILD" -eq 0 ]; then
  echo "==> Building native C++ libraries from source (Release, arm64-v8a + x86_64)..."
  bash scripts/fetch_third_party.sh
  ./gradlew :app:stripReleaseDebugSymbols -Pwarped.buildNativeFromSource=true --no-daemon
fi

SRC_ROOT="app/build/intermediates/stripped_native_libs/release/stripReleaseDebugSymbols/out/lib"
if [ ! -d "$SRC_ROOT/arm64-v8a" ] || [ ! -d "$SRC_ROOT/x86_64" ]; then
  echo "ERROR: stripped release native libs not found under $SRC_ROOT" >&2
  echo "Run without --skip-build to compile from source first." >&2
  exit 1
fi

OUT_DIR="build/native-dist"
STAGE_DIR="$(mktemp -d)"
trap 'rm -rf "$STAGE_DIR"' EXIT

mkdir -p "$OUT_DIR" "$STAGE_DIR/arm64-v8a" "$STAGE_DIR/x86_64"

ARM64_LIBS=(
  libc++_shared.so
  libggml-base.so
  libggml-cpu-android_armv8.0_1.so
  libggml-cpu-android_armv8.2_1.so
  libggml-cpu-android_armv8.2_2.so
  libggml-cpu-android_armv8.6_1.so
  libggml-cpu-android_armv9.0_1.so
  libggml-cpu-android_armv9.2_1.so
  libggml-cpu-android_armv9.2_2.so
  libggml.so
  libllama-common.so
  libllama.so
  libwarped_llama.so
  libwarped_sd.so
)

X86_64_LIBS=(
  libc++_shared.so
  libggml-base.so
  libggml-cpu.so
  libggml.so
  libllama-common.so
  libllama.so
  libwarped_llama.so
  libwarped_sd.so
)

copy_and_verify() {
  local abi="$1"
  shift
  for lib in "$@"; do
    local src="$SRC_ROOT/$abi/$lib"
    if [ ! -f "$src" ]; then
      echo "ERROR: missing $src" >&2
      exit 1
    fi
    # Verify 16 KB ELF alignment (p_align >= 16384)
    while read -r align; do
      [ -z "$align" ] && continue
      if [ $((align)) -lt 16384 ]; then
        echo "ERROR: $abi/$lib is NOT 16 KB aligned ($align)" >&2
        exit 1
      fi
    done < <(readelf -lW "$src" | awk '/^[[:space:]]*LOAD[[:space:]]/ {print $NF}')
    cp "$src" "$STAGE_DIR/$abi/$lib"
  done
}

copy_and_verify "arm64-v8a" "${ARM64_LIBS[@]}"
copy_and_verify "x86_64" "${X86_64_LIBS[@]}"

ARCHIVE="$OUT_DIR/warped-native-libs-${TAG}.tar.gz"
tar -C "$STAGE_DIR" -czf "$ARCHIVE" arm64-v8a x86_64

SHA256="$(sha256sum "$ARCHIVE" | awk '{print $1}')"
SIZE_H="$(ls -lh "$ARCHIVE" | awk '{print $5}')"

echo ""
echo "OK: packaged 22 16KB-aligned native .so libraries -> $ARCHIVE ($SIZE_H)"
echo "SHA256=$SHA256"
echo ""
echo "Next steps:"
echo "  gh release create $TAG $ARCHIVE --title \"Warped Native Libraries ($TAG)\""
echo "  Update NATIVE_TAG=\"$TAG\" and NATIVE_SHA256=\"$SHA256\" in scripts/fetch_native_libs.sh"
