#!/usr/bin/env bash
# Linux x64, JDK 21. Use "source harmony/tools/sdk.sh" in the build step.
# Run installation in a separate Bash so failure handling, umask and cwd stay local.
if [[ "${BASH_SOURCE[0]}" != "$0" ]]; then
    DEVECO_HOME="$(bash "${BASH_SOURCE[0]}")" || return 1
    export DEVECO_HOME
    export COMMANDLINE_TOOL_DIR="${DEVECO_HOME%/*}"
    export NODE_HOME="$DEVECO_HOME/tool/node" DEVECO_NODE_HOME="$DEVECO_HOME/tool/node"
    export OHPM_HOME="$DEVECO_HOME/ohpm"
    export HOS_SDK_HOME="$DEVECO_HOME/sdk" DEVECO_SDK_HOME="$DEVECO_HOME/sdk"
    export OHOS_SDK_HOME="$HOS_SDK_HOME/default/openharmony"
    export OHOS_NDK_HOME="$OHOS_SDK_HOME/native" HDC_HOME="$OHOS_SDK_HOME/toolchains"
    export PATH="$NODE_HOME/bin:$DEVECO_HOME/bin:$PATH"
    return 0
fi

set -euo pipefail
export LC_ALL=C
umask 022
if [[ "$(uname -sm)" != "Linux x86_64" ]]; then
    echo "HarmonyOS build tools require Linux x86_64" >&2
    exit 1
fi
version=26.0.1.450
filename="commandline-tools-linux-x64-$version.zip"
zip_sha=a884ba67162d1678a352fbe4eddb233042953429b5bd93802232e0feeb2022c3
base="${RUNNER_TEMP:-${XDG_CACHE_HOME:-$HOME/.cache}}/dzhz-sdk/$version"
mkdir -p "$base"
base="$(realpath "$base")"

# Derived from the official ZIP, not from the repackaged archive. Ignore timestamps,
# ownership and entry order. Include paths, all file contents, links and executables.
verify_tree() (
    cd "$1"
    digest=$({
        find . -type f -print0 | sort -z | xargs -0 -r sha256sum -z
        find . -type l -printf '%p -> %l\0' | sort -z
        find . -type f -perm -100 -print0 | sort -z
    } | sha256sum)
    if [[ "${digest%% *}" != 4cce0777f571e9eb3f842c3dc5f50ed48da6ca48c1c5296bea171a4e58b024e5 ]]; then
        echo "SDK tree differs from official $filename, refusing to run tools" >&2
        exit 1
    fi
)

if [[ ! -d "$base/command-line-tools" ]]; then
    stage="$(mktemp -d "$base/.install.XXXXXXXX")"
    trap 'rm -rf -- "$stage"' EXIT
    archive="${HARMONY_TOOLS_ZIP:-}"
    if [[ -z "$archive" ]]; then
        for file in "$HOME/.cache/harmony-dev/downloads/$filename" "$HOME/Downloads/$filename"; do
            if [[ -f "$file" ]]; then archive="$file"; break; fi
        done
    fi
    if [[ -n "$archive" ]]; then
        printf '%s  %s\n' "$zip_sha" "$archive" | sha256sum -c - >&2
        unzip -q "$archive" 'command-line-tools/bin/*' 'command-line-tools/tool/*' \
            'command-line-tools/hvigor/*' 'command-line-tools/ohpm/*' 'command-line-tools/sdk/*' \
            command-line-tools/{LICENSE.txt,NOTICE.txt,version.txt} -d "$stage"
    else
        # Huawei's download centre uses expiring URLs. Do not put them into CI.
        # Verify the two GitHub release assets before extracting anything.
        url="https://github.com/ErBWs/ohos-sdk/releases/download/$version/ohos-sdk-linux-amd64.tar.gz"
        for part in aa ab; do
            curl --fail --silent --show-error --location --proto '=https' \
                --connect-timeout 30 --retry 5 --retry-all-errors --retry-max-time 900 -o "$stage/$part" "$url.$part"
        done
        (
            cd "$stage"
            sha256sum -c - >&2 <<'DIGESTS'
55a490dcdea26ad51a6cc2522bd4ab1bde6bac0bfcea61bf3f010e0368ae3806  aa
d815f5a154ffe989dc260bf6fdb4a0c26e701a81402a242834f8f3b0fa0a85f0  ab
DIGESTS
            cat aa ab | tar --no-same-owner -xzf - \
                command-line-tools/{bin,tool,hvigor,ohpm,sdk,LICENSE.txt,NOTICE.txt,version.txt}
            rm aa ab
        )
    fi
    verify_tree "$stage/command-line-tools"
    mv -T "$stage/command-line-tools" "$base/command-line-tools"
else
    verify_tree "$base/command-line-tools"
fi
printf '%s\n' "$base/command-line-tools"
