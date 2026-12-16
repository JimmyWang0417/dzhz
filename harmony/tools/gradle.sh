#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
args=()
if [[ -n ${CPF_KOTLIN_NATIVE_HOME:-} ]]; then
    args+=("-Pkotlin.native.home=$CPF_KOTLIN_NATIVE_HOME")
fi
exec ./gradlew -p harmony "${args[@]}" "$@"
