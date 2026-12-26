#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dir=.deps/miuix
rev=9620ddbad3d8d23e25eb3bfc314545ba7bad595e
if ! test -d "$dir/.git"; then
    git clone --depth 1 -b v0.9.5-rc03 https://github.com/compose-miuix-ui/miuix.git "$dir"
fi
test "$(git -C "$dir" rev-parse HEAD)" = "$rev"
git -C "$dir" diff --exit-code HEAD
# Only promote a verified source archive. A throttled runner may need another
# Maven Central mirror. Never feed a mirror error page or partial ZIP to Gradle.
fetch_source() (
    local path=$1 dest=$2 sha=$3 base tmp
    if [[ -f "$dest" ]] && printf '%s  %s\n' "$sha" "$dest" | sha256sum -c --status; then
        return 0
    fi
    tmp=$(mktemp "$dest.XXXXXXXX")
    trap 'rm -f -- "$tmp"' EXIT
    local -a google=()
    if [[ $path == androidx/* ]]; then
        google=(https://dl.google.com/dl/android/maven2 https://maven.aliyun.com/repository/google)
    fi
    for base in "${google[@]}" https://repo.maven.apache.org/maven2 \
        https://maven-central.storage-download.googleapis.com/maven2 \
        https://repo.huaweicloud.com/repository/maven \
        https://maven.aliyun.com/repository/public; do
        if curl -fsSL --proto '=https' --connect-timeout 20 --max-time 180 \
            --retry 2 --retry-all-errors --retry-max-time 240 "$base/$path" -o "$tmp" &&
            printf '%s  %s\n' "$sha" "$tmp" | sha256sum -c --status; then
            mv -f -- "$tmp" "$dest"
            return 0
        fi
        echo "Could not verify $base/$path" >&2
    done
    return 1
)
# The published source set includes the upstream baked SDF.
fetch_source top/yukonga/miuix/kmp/miuix-squircle/0.9.5-rc03/miuix-squircle-0.9.5-rc03-sources.jar \
    .deps/miuix-squircle.jar ab1bcfa3b2010d94f536adcacc613fc4a112102d433b765db6210f779962a663
for group in core extended; do
    jar=material-icons-$group-1.7.3-sources.jar
    if [[ "$group" == core ]]; then
        sha=b3f1be7fda4d13a6d938bb918275ddc143e9d6a2007727f284778480526f5f16
    else
        sha=4e23237644f7da35c391cc4c0263b95248605f499ab46f6d2c92d4fe48793d5a
    fi
    fetch_source "org/jetbrains/compose/material/material-icons-$group/1.7.3/$jar" ".deps/$jar" "$sha"
done
python3 tools/icons.py
# Shared MorphingLoader uses AndroidX graphics-shapes. Compile its portable sources for OHOS.
fetch_source androidx/graphics/graphics-shapes/1.1.0/graphics-shapes-1.1.0-sources.jar .deps/graphics-shapes.jar 50586aa6c7b3a542a51b2abaf659f7a6c33d8c5d637d8f1a57aaf518dcb74f3d
shapes=014405aac8faf374a9ee2fcd27aec7540a15562de3a1cc90c7835b6cca728738
fetch_source io/github/kyant0/shapes/1.2.1/shapes-1.2.1-sources.jar .deps/shapes.jar "$shapes"
while read -r key group artifact version sha; do
    fetch_source "$group/$artifact/$version/$artifact-$version-sources.jar" ".deps/$artifact.jar" "$sha"
done < markdown-sources.lock
# Only the original twenty KaTeX fonts are packaged, never JVM bytecode.
fetch_source io/github/huarangmeng/latex-fonts-katex-jvm/1.6.3/latex-fonts-katex-jvm-1.6.3.jar \
    .deps/latex-fonts-katex-jvm.jar 03283ea17e4d52fc4b78750c2afe8f4ed102965fcb6214736117de338a343e4c
