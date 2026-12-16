#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
exec ./gradlew -p harmony/tests jvmTest "$@"
