#!/usr/bin/env bash
set -euo pipefail

PINNED_TAG="b13267"
PINNED_COMMIT="fe1563f36b91a9c99b99e1a347e43edde8e5f880"
ARCHIVE_URL="https://github.com/ggml-org/llama.cpp/archive/${PINNED_COMMIT}.tar.gz"

ANDROID_DIR="$(cd "$(dirname "$0")/.." && pwd)"
TARGET_DIR="${ANDROID_DIR}/inference-native/src/main/cpp/llama.cpp"
TMP_ARCHIVE="/tmp/llama-${PINNED_COMMIT}.tar.gz"

rm -rf "${TARGET_DIR}"
mkdir -p "${TARGET_DIR}"

echo "Fetching llama.cpp ${PINNED_TAG} (${PINNED_COMMIT})..."
curl -fSL "${ARCHIVE_URL}" -o "${TMP_ARCHIVE}"
tar -xzf "${TMP_ARCHIVE}" --strip-components=1 -C "${TARGET_DIR}"
rm -f "${TMP_ARCHIVE}"

if [ ! -f "${TARGET_DIR}/CMakeLists.txt" ] || [ ! -f "${TARGET_DIR}/common/chat.h" ]; then
    echo "ERROR: Expected llama.cpp files missing after extraction" >&2
    exit 1
fi

echo "Installed llama.cpp ${PINNED_TAG} (${PINNED_COMMIT}) into ${TARGET_DIR}"
