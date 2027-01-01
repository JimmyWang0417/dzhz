#!/usr/bin/env bash
# Called from the repository root by the packaging workflow.
set -euo pipefail
case ${1:-} in
    dry-run) unset HAPSTORE_API_KEY ;;
    publish) [[ "$GITHUB_REPOSITORY" == xjtu-dzhz/dzhz && "$GITHUB_REF" == refs/heads/main ]] ;;
    *) exit 2 ;;
esac
[[ "$ABI" == arm64-v8a ]]
artifacts="harmony/build/artifacts/$ABI"
python3 -B harmony/tools/hapstore_publish.py \
    --mode "$1" --operation update \
    --package "$artifacts/dzhz-$ABI-unsigned.hap" \
    --checksums "$artifacts/SHA256SUMS.sha256" \
    --verified-marker "$artifacts/verified.txt" \
    --version-properties "$artifacts/source.txt" \
    --expected-repository "$GITHUB_REPOSITORY" --commit "$GITHUB_SHA" \
    --changelog shared/model/src/commonMain/resources/content/changelog.json \
    --notes-out harmony/build/hapstore/update-notes.md \
    --report-out harmony/build/hapstore/report.json \
    --summary-out "$GITHUB_STEP_SUMMARY"
