#!/usr/bin/env bash
# Read-only checks for the fork. Pass the pre-sync commit explicitly.
set -euo pipefail
cd "$(dirname "$0")/../../.."
case ${1:-} in
  local)
    base=$(git rev-parse --verify --end-of-options "${2:?Expected pre-sync revision}^{commit}")
    locked=(
      harmony/client/src/ohosMain/kotlin/{VideoPlayer,PluginHost}.ohos.kt
      harmony/host/entry/src/main/ets/pages/{Calendar,OfflineOcr}.ets
      harmony/tests/policy/shell-exceptions.txt app/src/main/assets/games/merge
    )
    git diff --exit-code "$base" -- "${locked[@]}"
    extra=$(git ls-files --others --exclude-standard -- "${locked[@]}")
    if [[ -n $extra ]]; then echo "Untracked locked files: $extra" >&2; exit 1; fi
    python3 -B harmony/tests/policy/check_shell.py --history "$base"
    test "$(grep -cEv '^[[:space:]]*(#|$)' harmony/tests/policy/shell-exceptions.txt)" = 3
    grep -Eq 'supportedApi[[:space:]]*=[[:space:]]*0\b' harmony/client/src/ohosMain/kotlin/PluginHost.ohos.kt
    shell=harmony/client/src/ohosMain/kotlin/HarmonyMobilePlatform.kt
    test -s "$shell"
    if grep -n '@Composable' "$shell"; then echo "Unexpected UI in $shell" >&2; exit 1; fi
    echo "Locked paths and Harmony shell OK since $base"
    ;;
  ci)
    sha=$(git rev-parse HEAD)
    run=$(gh run list -R JimmyWang0417/dzhz --branch feat/harmonyos --commit "$sha" \
      --workflow harmonyos.yml --limit 1 --json databaseId --jq '.[0].databaseId // empty')
    if [[ -z $run ]]; then echo "No HarmonyOS run yet for $sha" >&2; exit 1; fi
    echo "https://github.com/JimmyWang0417/dzhz/actions/runs/$run"
    if [[ ${2:-} == --wait ]]; then gh run watch "$run" -R JimmyWang0417/dzhz --interval 30; fi
    gh run view "$run" -R JimmyWang0417/dzhz --json headSha,status,conclusion,jobs | python3 -c '
import json, sys
run = json.load(sys.stdin)
jobs = {j["name"]: j["conclusion"] or j["status"] for j in run["jobs"]}
print(run["status"], jobs)
expected = {"test": "success", "hap": "success", "publish-hapstore": "skipped"}
if run["headSha"] != sys.argv[1] or run["conclusion"] != "success" or not expected.items() <= jobs.items():
    sys.exit("Expected a successful HarmonyOS run for HEAD with publishing skipped")
' "$sha"
    ;;
  *) echo "Usage: $0 local BASE | ci [--wait]" >&2; exit 2 ;;
esac
