#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
mkdir -p harmony/tests/build/test-results
node --test --test-isolation=none --test-reporter=spec --test-reporter-destination=stdout \
    --test-reporter=junit --test-reporter-destination=harmony/tests/build/test-results/bridge.xml \
    harmony/tests/bridge/*.test.mjs
node --test --test-isolation=none --test-reporter=spec --test-reporter-destination=stdout \
    --test-reporter=junit --test-reporter-destination=harmony/tests/build/test-results/calendar.xml \
    harmony/tests/calendar/calendar.test.mjs
exec ./gradlew -p harmony/tests jvmTest "$@"
