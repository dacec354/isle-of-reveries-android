#!/usr/bin/env bash
# 统一构建入口：固定 JDK / Android SDK / Gradle 缓存到工作区 .toolchain 下。
# 用法：
#   scripts/build.sh                 # 等价于 ./gradlew assembleDebug
#   scripts/build.sh assembleDebug --offline
#   scripts/build.sh clean assembleDebug
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
WORKSPACE_DIR="$(cd "${PROJECT_DIR}/.." && pwd)"
TOOLCHAIN_DIR="${WORKSPACE_DIR}/.toolchain"

export JAVA_HOME="${JAVA_HOME_OVERRIDE:-${TOOLCHAIN_DIR}/jdk}"
export ANDROID_HOME="${ANDROID_HOME_OVERRIDE:-${TOOLCHAIN_DIR}/android-sdk}"
export ANDROID_SDK_ROOT="${ANDROID_HOME}"
export GRADLE_USER_HOME="${GRADLE_USER_HOME_OVERRIDE:-${TOOLCHAIN_DIR}/gradle-home}"
# Android 用户目录：debug keystore / analytics 等放在工作区内，避免写 ~/.android（沙箱只读）。
export ANDROID_USER_HOME="${ANDROID_USER_HOME_OVERRIDE:-${TOOLCHAIN_DIR}/android-user}"
export PATH="${JAVA_HOME}/bin:${PATH}"
mkdir -p "${ANDROID_USER_HOME}"

if [ ! -x "${JAVA_HOME}/bin/java" ]; then
    echo "错误：未找到 JDK，请检查 ${JAVA_HOME}" >&2
    exit 1
fi
if [ ! -d "${ANDROID_HOME}/platforms/android-35" ]; then
    echo "错误：未找到 Android SDK platform 35，请检查 ${ANDROID_HOME}" >&2
    exit 1
fi

if [ "$#" -eq 0 ]; then
    set -- assembleDebug
fi

cd "${PROJECT_DIR}"
./gradlew "$@"

APK="${PROJECT_DIR}/app/build/outputs/apk/debug/app-debug.apk"
if [ -f "${APK}" ]; then
    echo "APK: ${APK}"
    ls -lh "${APK}"
else
    echo "提示：未生成 ${APK}（若执行的不是 assembleDebug 可忽略）"
fi
