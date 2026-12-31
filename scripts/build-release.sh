#!/usr/bin/env bash
# Non-debuggable (release) build for personal sideloading.
#
# Uses the same signing certificate as the debug build (the workspace debug keystore), so
# "adb install -r" can replace an installed debug APK in place and keep the imported game
# files and saves. Use your own keystore for public distribution via RELEASE_KEYSTORE /
# RELEASE_KEY_ALIAS / RELEASE_KEYSTORE_PASS.
#
# Usage: scripts/build-release.sh
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=env.sh
source "${SCRIPT_DIR}/env.sh"

PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
cd "${PROJECT_DIR}"
./gradlew assembleRelease

UNSIGNED="${PROJECT_DIR}/app/build/outputs/apk/release/app-release-unsigned.apk"
ALIGNED="${PROJECT_DIR}/app/build/outputs/apk/release/app-release-aligned.apk"
OUT="${PROJECT_DIR}/app/build/outputs/apk/release/app-release.apk"
KS="${RELEASE_KEYSTORE:-${ANDROID_USER_HOME}/debug.keystore}"
ALIAS="${RELEASE_KEY_ALIAS:-androiddebugkey}"
PASS="${RELEASE_KEYSTORE_PASS:-android}"

if [ ! -f "${UNSIGNED}" ]; then
    echo "错误：未生成 ${UNSIGNED}" >&2
    exit 1
fi
if [ ! -f "${KS}" ]; then
    echo "错误：未找到签名密钥库 ${KS}（可用 RELEASE_KEYSTORE 指定）" >&2
    exit 1
fi

zipalign -f -p 4 "${UNSIGNED}" "${ALIGNED}"
apksigner sign --ks "${KS}" --ks-key-alias "${ALIAS}" \
    --ks-pass "pass:${PASS}" --key-pass "pass:${PASS}" \
    --out "${OUT}" "${ALIGNED}"
rm -f "${ALIGNED}"

apksigner verify --print-certs "${OUT}" | head -4
echo "APK: ${OUT}"
ls -lh "${OUT}"
