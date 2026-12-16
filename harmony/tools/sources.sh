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
# Reuse the exact upstream generator, including the control points, without applying its AGP plugins.
sed -n '1,2p;5,6p;23,171p' "$dir/miuix-squircle/build.gradle.kts" > .deps/bake.gradle.kts
for group in core extended; do
    jar=material-icons-$group-1.7.3-sources.jar
    if [[ "$group" == core ]]; then
        sha=b3f1be7fda4d13a6d938bb918275ddc143e9d6a2007727f284778480526f5f16
    else
        sha=4e23237644f7da35c391cc4c0263b95248605f499ab46f6d2c92d4fe48793d5a
    fi
    if ! echo "$sha  .deps/$jar" | sha256sum --check --status; then
        path=org/jetbrains/compose/material/material-icons-$group/1.7.3/$jar
        curl -fsSL --retry 5 --retry-all-errors --retry-max-time 900 "https://repo.maven.apache.org/maven2/$path" -o ".deps/$jar" ||
            curl -fsSL --retry 5 --retry-all-errors --retry-max-time 900 "https://maven.aliyun.com/repository/public/$path" -o ".deps/$jar"
    fi
    echo "$sha  .deps/$jar" | sha256sum --check
done
python3 tools/icons.py
shapes=014405aac8faf374a9ee2fcd27aec7540a15562de3a1cc90c7835b6cca728738
if ! echo "$shapes  .deps/shapes.jar" | sha256sum --check --status; then
    curl -fsSL --retry 5 --retry-all-errors --retry-max-time 900 https://repo.maven.apache.org/maven2/io/github/kyant0/shapes/1.2.1/shapes-1.2.1-sources.jar -o .deps/shapes.jar
fi
echo "$shapes  .deps/shapes.jar" | sha256sum --check
