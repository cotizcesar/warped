#!/usr/bin/env bash
set -euo pipefail

# Deterministic shallow checkout of native C++ engines ignored by git.
# Used by local dev setups and GitHub Actions (CI + Release workflows).

cd "$(dirname "$0")/.."

LLAMA_REPO="https://github.com/ggml-org/llama.cpp.git"
LLAMA_SHA="f6d944f6d5d3fd08e21414811d592a68d1f2c558"

SD_REPO="https://github.com/leejet/stable-diffusion.cpp.git"
SD_SHA="b3319c02f7a7cd724fb17aa4463f03ce981aa886"

fetch_pinned() {
  local dir="$1"
  local repo="$2"
  local sha="$3"

  if [ -f "$dir/CMakeLists.txt" ]; then
    echo "OK: $dir already present"
    return 0
  fi

  echo "Fetching $dir @ $sha ..."
  rm -rf "$dir"
  mkdir -p "$dir"
  git -C "$dir" init -q
  git -C "$dir" remote add origin "$repo"
  git -C "$dir" fetch --depth 1 origin "$sha"
  git -C "$dir" checkout -q --detach FETCH_HEAD
  echo "OK: $dir checked out at $(git -C "$dir" rev-parse --short HEAD)"
}

fetch_pinned "third_party/llama.cpp" "$LLAMA_REPO" "$LLAMA_SHA"
fetch_pinned "third_party/stable-diffusion.cpp" "$SD_REPO" "$SD_SHA"
