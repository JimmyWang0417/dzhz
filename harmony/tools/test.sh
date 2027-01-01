#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
mkdir -p harmony/tests/build/test-results
python3 -B -m unittest discover -s harmony/tests/policy
if [[ ${GITHUB_ACTIONS:-} == true ]]; then
    # The existing checkout is shallow. Fetch only the history of this run, without tags.
    if [[ $(git rev-parse --is-shallow-repository) == true ]]; then
        git fetch --no-tags --unshallow origin "${GITHUB_SHA:?}"
    fi
    python3 -B harmony/tests/policy/check_shell.py --event "${GITHUB_EVENT_PATH:?}"
else
    python3 -B harmony/tests/policy/check_shell.py
fi
python3 -B -m unittest discover -s harmony/tests -p 'test_*.py'
./gradlew -p harmony/tests launcherProfile jvmTest "$@"
rive_test=thirdparty/compose-dzhz-ui/rive/ohos/host/rive.test.mjs
if [[ ! -f $rive_test ]]; then rive_test=harmony/.deps/dzhz-ui/rive/ohos/host/rive.test.mjs; fi
node --test --test-isolation=none --test-reporter=spec --test-reporter-destination=stdout \
    --test-reporter=junit --test-reporter-destination=harmony/tests/build/test-results/bridge.xml \
    harmony/tests/bridge/*.test.mjs "$rive_test"
node --test --test-isolation=none --test-reporter=spec --test-reporter-destination=stdout \
    --test-reporter=junit --test-reporter-destination=harmony/tests/build/test-results/calendar.xml \
    harmony/tests/calendar/calendar.test.mjs
