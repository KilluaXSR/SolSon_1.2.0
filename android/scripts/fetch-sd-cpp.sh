#!/usr/bin/env bash
set -euo pipefail

# Pinned stable-diffusion.cpp commit (MIT license, ARM64 Android GGUF/safetensors support)
# Default verified commit: 0a7ae07f948eff4611968a65a22bd7c7031ad74f (master-584-0a7ae07, includes CVE-2026-47748 security patch).
# Floating branch names (such as "master") are strictly refused for reproducible builds.
# Override if needed via: SD_CPP_COMMIT=<40-char-sha> ./scripts/fetch-sd-cpp.sh
DEFAULT_SD_CPP_COMMIT="0a7ae07f948eff4611968a65a22bd7c7031ad74f"
PINNED_COMMIT="${SD_CPP_COMMIT:-${DEFAULT_SD_CPP_COMMIT}}"
if [ "${1:-}" = "--commit" ] && [ -n "${2:-}" ]; then
    PINNED_COMMIT="$2"
fi

if ! echo "${PINNED_COMMIT}" | grep -Eq '^[0-9a-fA-F]{40}$'; then
    echo "ERROR: SD_CPP_COMMIT must be an explicit 40-character Git commit SHA (floating branches like 'master' are disallowed)." >&2
    echo "Usage: SD_CPP_COMMIT=<40-char-sha> $0" >&2
    exit 1
fi

REPO_URL="https://github.com/leejet/stable-diffusion.cpp.git"
ARCHIVE_URL="https://github.com/leejet/stable-diffusion.cpp/archive/${PINNED_COMMIT}.tar.gz"

ANDROID_DIR="$(cd "$(dirname "$0")/.." && pwd)"
TARGET_DIR="${ANDROID_DIR}/inference-native/src/main/cpp/stable-diffusion.cpp"
TMP_ARCHIVE="/tmp/sd-cpp-${PINNED_COMMIT}.tar.gz"

rm -rf "${TARGET_DIR}"

if command -v git >/dev/null 2>&1; then
    echo "Cloning stable-diffusion.cpp (${PINNED_COMMIT}) with submodules..."
    mkdir -p "${TARGET_DIR}"
    git -C "${TARGET_DIR}" init -q
    git -C "${TARGET_DIR}" remote add origin "${REPO_URL}"
    git -C "${TARGET_DIR}" fetch --depth 1 origin "${PINNED_COMMIT}"
    git -C "${TARGET_DIR}" checkout -q FETCH_HEAD
    git -C "${TARGET_DIR}" submodule update --init --recursive --depth 1
else
    echo "git not found; fetching source archive for stable-diffusion.cpp (${PINNED_COMMIT})..."
    mkdir -p "${TARGET_DIR}"
    curl -fSL "${ARCHIVE_URL}" -o "${TMP_ARCHIVE}"
    tar -xzf "${TMP_ARCHIVE}" --strip-components=1 -C "${TARGET_DIR}"
    rm -f "${TMP_ARCHIVE}"
fi

if [ ! -f "${TARGET_DIR}/CMakeLists.txt" ] || { [ ! -f "${TARGET_DIR}/stable-diffusion.h" ] && [ ! -f "${TARGET_DIR}/include/stable-diffusion.h" ]; }; then
    echo "ERROR: Expected stable-diffusion.cpp files missing after fetch" >&2
    exit 1
fi

if [ ! -f "${TARGET_DIR}/ggml/CMakeLists.txt" ]; then
    echo "WARNING: ${TARGET_DIR}/ggml/CMakeLists.txt is missing (submodule not initialized)." >&2
    echo "CMake must reuse an existing compatible ggml target or you should re-run with git installed." >&2
fi

echo "Installed stable-diffusion.cpp (${PINNED_COMMIT}) into ${TARGET_DIR}"
