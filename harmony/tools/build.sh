#!/usr/bin/env bash
# One entry point for the isolated Linux environment and GitHub Actions.
set -euo pipefail
cd "$(dirname "$0")/../.."
tests=true
if [[ ${1:-} == --skip-tests ]]; then tests=false; shift; fi
target=${1:-arm64-v8a}
case "$target" in
    all) abis=(x86_64 arm64-v8a) ;;
    arm64-v8a|x86_64) abis=("$target") ;;
    test) abis=(); tests=true ;;
    *) echo 'Usage: build.sh [--skip-tests] [all|arm64-v8a|x86_64|test]' >&2; exit 2 ;;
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

setup_tools() {
    if [[ ! -d ${HOS_SDK_HOME:-} || ! -d ${DEVECO_HOME:-} ]] ||
        ! command -v hvigorw >/dev/null || ! command -v ohpm >/dev/null; then
        source harmony/tools/sdk.sh
    fi
    if [[ -z ${CPF_KOTLIN_NATIVE_HOME:-} ]]; then
        local version=2.4.21-0.1.0
        local file="kotlin-native-prebuilt-$version-linux-x86_64.tar.gz"
        local url="https://maven.eazytec-cloud.com/nexus/repository/maven-public/org/jetbrains/kotlin/kotlin-native-prebuilt/$version"
        local sha=1567a545e421a84aac32104d4c4933f38583f1626350f7b0008ae133451bd716
        local cache="${XDG_CACHE_HOME:-$HOME/.cache}/dzhz-cpf"
        mkdir -p "$cache" harmony/.deps
        if ! printf '%s  %s\n' "$sha" "$cache/$file" | sha256sum -c - >/dev/null 2>&1; then
            curl --fail --silent --show-error --location --proto '=https' --connect-timeout 30 \
                --retry 5 --retry-all-errors --retry-max-time 900 -o "$cache/$file.part" "$url/$file"
            printf '%s  %s\n' "$sha" "$cache/$file.part" | sha256sum -c -
            mv "$cache/$file.part" "$cache/$file"
        fi
        tar -xzf "$cache/$file" -C harmony/.deps
        export CPF_KOTLIN_NATIVE_HOME="$PWD/harmony/.deps/kotlin-native-prebuilt-linux-x86_64-$version"
    fi
    test -x "$CPF_KOTLIN_NATIVE_HOME/bin/konanc"
}

if "$tests"; then
    start_log test
    run_phase 'Campus, host bridge and calendar regression tests' harmony/tools/test.sh
    run_phase 'JUnit XML and HTML reports' check_reports
    record 'SUCCESS test'
fi
initialized=false
for abi in "${abis[@]}"; do
    start_log "$abi"
    if ! "$initialized"; then
        run_phase 'Pinned MIUIX sources' harmony/tools/sources.sh
        run_phase 'HarmonyOS SDK and CPF Kotlin/Native' setup_tools
        initialized=true
    fi
    run_phase "Kotlin/Native, resources, ArkTS, Hvigor and HAP verification ($abi)" harmony/tools/package.sh "$abi"
    phase='Package checksum'
    out="harmony/build/artifacts/$abi"
    (cd "$out" && sha256sum -c SHA256SUMS.sha256)
    record "SHA256 $(sha256sum "$out/dzhz-$abi-unsigned.hap")"
    record "SUCCESS $abi unsigned (device execution untested)"
done
