#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ ${1:-} != x86_64 || $# != 1 ]]; then
    echo 'Usage: harmony/tools/package-simulator.sh x86_64' >&2
    exit 2
fi

# This entry point is deliberately separate from build.sh and Actions.
export DZHZ_SIMULATOR_PACKAGE=true
tools/package.sh x86_64
