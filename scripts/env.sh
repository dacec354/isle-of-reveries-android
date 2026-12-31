#!/usr/bin/env bash
# 用法：source scripts/env.sh
# 把当前 shell 的 JAVA_HOME / ANDROID_HOME / GRADLE_USER_HOME / ANDROID_USER_HOME
# 指向工作区 .toolchain，便于临时执行 ./gradlew、aapt2、apkanalyzer 等命令。
# 注意：需在 bash 中 source；不要直接执行。

_ENV_SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")" && pwd)"
_ENV_PROJECT_DIR="$(cd "${_ENV_SCRIPT_DIR}/.." && pwd)"
_ENV_TOOLCHAIN_DIR="$(cd "${_ENV_PROJECT_DIR}/.." && pwd)/.toolchain"

export JAVA_HOME="${JAVA_HOME_OVERRIDE:-${_ENV_TOOLCHAIN_DIR}/jdk}"
export ANDROID_HOME="${ANDROID_HOME_OVERRIDE:-${_ENV_TOOLCHAIN_DIR}/android-sdk}"
export ANDROID_SDK_ROOT="${ANDROID_HOME}"
export GRADLE_USER_HOME="${GRADLE_USER_HOME_OVERRIDE:-${_ENV_TOOLCHAIN_DIR}/gradle-home}"
export ANDROID_USER_HOME="${ANDROID_USER_HOME_OVERRIDE:-${_ENV_TOOLCHAIN_DIR}/android-user}"
export PATH="${JAVA_HOME}/bin:${ANDROID_HOME}/build-tools/35.0.0:${ANDROID_HOME}/cmdline-tools/latest/bin:${PATH}"
mkdir -p "${ANDROID_USER_HOME}"
unset _ENV_SCRIPT_DIR _ENV_PROJECT_DIR _ENV_TOOLCHAIN_DIR
