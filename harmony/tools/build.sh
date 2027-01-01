#!/usr/bin/env bash
# One entry point for the isolated Linux environment and GitHub Actions.
set -euo pipefail
cd "$(dirname "$0")/../.."
tests=true
if [[ ${1:-} == --skip-tests ]]; then tests=false; shift; fi
target=${1:-arm64-v8a}
case "$target" in
    arm64-v8a) abi=$target ;;
    test) tests=true ;;
    *) echo 'Usage: build.sh [--skip-tests] [arm64-v8a|test]' >&2; exit 2 ;;
esac

# Only these phase names, checksums and exit codes enter the downloadable log.
# Leave raw Gradle, SDK and network output on the console.
mkdir -p harmony/build/logs
log=
phase=
record() { printf '%s %s\n' "$(date -u +%FT%TZ)" "$*" | tee -a "$log"; }
start_log() {
    log="harmony/build/logs/$1.log"
    : > "$log"
    record "START $1"
}
run_phase() {
    phase=$1
    shift
    record "RUN $phase"
    "$@"
    record "PASS $phase"
}
trap 'rc=$?; if [[ $rc != 0 && -n $log ]]; then record "FAILED $phase (exit $rc)"; fi' EXIT

check_reports() {
    compgen -G 'harmony/tests/build/test-results/jvmTest/TEST-*.xml' >/dev/null
    test -s harmony/tests/build/reports/tests/jvmTest/index.html
    test -s harmony/tests/build/test-results/calendar.xml
    test -s harmony/tests/build/test-results/bridge.xml
}

source harmony/tools/ui-deps.sh
prepare_ui

if "$tests"; then
    start_log test
    run_phase 'Campus, host bridge and calendar regression tests' harmony/tools/test.sh
    run_phase 'JUnit XML and HTML reports' check_reports
    record 'SUCCESS test'
fi
if [[ $target == test ]]; then exit 0; fi
start_log "$abi"
run_phase 'Pinned icon and syntax sources' harmony/tools/sources.sh
run_phase 'HarmonyOS SDK and CPF Kotlin/Native' setup_tools
prepare_colors
run_phase "Kotlin/Native, resources, ArkTS, Hvigor and HAP verification ($abi)" harmony/tools/package.sh "$abi"
phase='Package checksum'
out="harmony/build/artifacts/$abi"
(cd "$out" && sha256sum -c SHA256SUMS.sha256)
record "SHA256 $(sha256sum "$out/dzhz-$abi-unsigned.hap")"
record "SUCCESS $abi unsigned (device execution untested)"
