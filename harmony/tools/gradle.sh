#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
args=(
    -Dorg.gradle.internal.http.connectionTimeout=30000
    -Dorg.gradle.internal.http.socketTimeout=120000
    -Dorg.gradle.internal.repository.max.tentatives=5
    -Dorg.gradle.internal.repository.initial.backoff=2000
)
if [[ -n ${CPF_KOTLIN_NATIVE_HOME:-} ]]; then
    args+=("-Pkotlin.native.home=$CPF_KOTLIN_NATIVE_HOME")
fi
attempt=1
max_attempts=3
while true; do
    if ./gradlew -p harmony "${args[@]}" "$@"; then
        exit 0
    fi
    if (( attempt >= max_attempts )); then
        exit 1
    fi
    echo "Harmony Gradle build failed (attempt $attempt/$max_attempts), retrying..." >&2
    sleep $((attempt * 10))
    attempt=$((attempt + 1))
done
