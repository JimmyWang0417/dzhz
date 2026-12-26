#!/usr/bin/env bash
# Read-only checks. Supply the GitHub repository explicitly to avoid resolving a fork to upstream.
set -euo pipefail
root=$(git rev-parse --show-toplevel)
cd "$root"
usage() { echo "Usage: $0 local BASE [--locked] | ci OWNER/REPO [--wait]" >&2; exit 2; }
[[ $# == 2 || $# == 3 ]] || usage
case ${1:-} in
  local)
    [[ $# == 2 || $3 == --locked ]] || usage
    base=$(git rev-parse --verify --end-of-options "${2:?Expected pre-sync revision}^{commit}")
    if [[ ${3:-} == --locked ]]; then
      locked=(
        harmony/client/src/ohosMain/kotlin/{VideoPlayer,PluginHost}.ohos.kt
        harmony/host/entry/src/main/ets/pages/{Calendar,OfflineOcr}.ets
        harmony/tests/policy/shell-exceptions.txt app/src/main/assets/games/merge
      )
      git diff --exit-code "$base" -- "${locked[@]}"
      extra=$(git ls-files --others --exclude-standard -- "${locked[@]}")
      if [[ -n $extra ]]; then echo "Untracked locked files: $extra" >&2; exit 1; fi
    fi
    python3 -B harmony/tests/policy/check_shell.py --history "$base"
    test "$(grep -cEv '^[[:space:]]*(#|$)' harmony/tests/policy/shell-exceptions.txt)" = 3
    grep -Eq 'supportedApi[[:space:]]*=[[:space:]]*0\b' harmony/client/src/ohosMain/kotlin/PluginHost.ohos.kt
    shell=harmony/client/src/ohosMain/kotlin/HarmonyMobilePlatform.kt
    test -s "$shell"
    if grep -n '@Composable' "$shell"; then echo "Unexpected UI in $shell" >&2; exit 1; fi
    echo "Harmony shell OK since $base"
    ;;
  ci)
    [[ $# == 2 || $3 == --wait ]] || usage
    repo=${2:?Expected OWNER/REPO}
    [[ $repo =~ ^[a-zA-Z0-9_.-]+/[a-zA-Z0-9_.-]+$ ]] || exit 2
    sha=$(git rev-parse HEAD)
    branch=$(git branch --show-current)
    filters=()
    if [[ -n "$branch" ]]; then filters+=(--branch "$branch"); fi
    run=$(gh run list -R "$repo" "${filters[@]}" --commit "$sha" \
      --workflow harmonyos.yml --limit 1 --json databaseId --jq '.[0].databaseId // empty')
    if [[ -z $run ]]; then echo "No HarmonyOS run yet for $sha" >&2; exit 1; fi
    echo "https://github.com/$repo/actions/runs/$run"
    if [[ ${3:-} == --wait ]]; then gh run watch "$run" -R "$repo" --interval 30; fi
    gh run view "$run" -R "$repo" --json headSha,status,conclusion,jobs | python3 -c '
import json, sys
run = json.load(sys.stdin)
jobs = {j["name"]: j["conclusion"] or j["status"] for j in run["jobs"]}
print(run["status"], jobs, flush=True)
if run["status"] != "completed":
    sys.exit(3)
expected = {"test": "success", "hap": "success", "publish-hapstore": "skipped"}
if run["headSha"] != sys.argv[1] or run["conclusion"] != "success" or not expected.items() <= jobs.items():
    sys.exit("Expected a successful HarmonyOS run for HEAD with publishing skipped")
' "$sha"
    ;;
  *) usage ;;
esac
