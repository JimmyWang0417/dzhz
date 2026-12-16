#!/usr/bin/env bash
# Download the phone HAP by default. An emulator artifact is only required on explicit request.
set -euo pipefail
cd "$(dirname "$0")/../.."
run=${1:?Usage: harmony/tools/download.sh RUN_ID [owner/repo] [arm64-v8a|x86_64|all]}
[[ $run =~ ^[0-9]+$ && $# -le 3 ]] || exit 2
target=${3:-arm64-v8a}
case "$target" in
    arm64-v8a|x86_64) abis=("$target") ;;
    all) abis=(arm64-v8a x86_64) ;;
    *) echo "Unsupported target: $target" >&2; exit 2 ;;
esac
repo=${2:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}
read -r sha result < <(gh run view "$run" --repo "$repo" --json headSha,conclusion --jq '[.headSha,.conclusion] | @tsv')
if [[ ! $sha =~ ^[0-9a-f]{40}$ || $result != success ]]; then
    echo "Expected a successful workflow run" >&2
    exit 1
fi
out="harmony/build/actions/$run"
mkdir -p harmony/build/actions
if [[ -e "$out" ]]; then
    echo "Output already exists: $out" >&2
    exit 1
fi
stage=$(mktemp -d "harmony/build/actions/.download.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
for abi in "${abis[@]}"; do
    dir="$stage/$abi"
    gh run download "$run" --repo "$repo" --name "dzhz-harmony-$abi-unsigned-$sha" --dir "$dir"
    (
        cd "$dir"
        grep -Fxq "source=$repo@$sha" source.txt
        grep -Fxq "abi=$abi" source.txt
        grep -Fxq "signing=unsigned" source.txt
        grep -Fxq "run=https://github.com/$repo/actions/runs/$run" source.txt
        sha256sum "dzhz-$abi-unsigned.hap" source.txt verified.txt | cmp - SHA256SUMS.sha256
    )
    python3 harmony/tools/verify.py "$dir/dzhz-$abi-unsigned.hap" "$abi" --metadata "$dir/source.txt" | cmp - "$dir/verified.txt"
done
mv -T "$stage" "$out"
printf 'Verified %s@%s in %s\n' "$repo" "$sha" "$out"
