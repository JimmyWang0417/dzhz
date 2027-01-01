# Sourced from the repository root.
# Dependency caches may be left at an earlier revision or have no HEAD after an interrupted fetch.
pinned_checkout() {
    local name=$1 rev=$2 path=$3
    if [[ ! -e "$path/.git" ]]; then git init -q "$path"; fi
    if git -C "$path" rev-parse --verify HEAD >/dev/null 2>&1; then
        git -C "$path" diff --quiet HEAD || { echo "Modified dependency checkout: $path" >&2; return 1; }
    fi
    if [[ "$(git -C "$path" rev-parse --verify HEAD 2>/dev/null || true)" != "$rev" ]]; then
        if ! git -C "$path" cat-file -e "$rev^{commit}" 2>/dev/null; then
            git -C "$path" fetch --depth=1 --no-tags "https://github.com/xjtu-dzhz/$name.git" "$rev"
        fi
        git -C "$path" checkout -q --detach "$rev"
    fi
    test "$(git -C "$path" rev-parse HEAD)" = "$rev"
    git -C "$path" diff --quiet HEAD
}
prepare_ui() {
    local sub=thirdparty/compose-dzhz-ui rev root
    rev=$(git rev-parse --verify "HEAD:$sub")
    [[ $rev =~ ^[0-9a-f]{40}$ ]]
    # Gradle and the packager both prefer an initialized submodule. Do not silently
    # build its working tree when a different revision is in the dependency cache.
    if [[ -d "$sub/ui/src/commonMain/kotlin" ]]; then
        if [[ "$(git -C "$sub" rev-parse HEAD)" != "$rev" ]] || ! git -C "$sub" diff --quiet HEAD; then
            echo "Expected a clean $sub checkout at $rev" >&2
            return 1
        fi
        root=$sub
    else
        root=harmony/.deps/dzhz-ui
        pinned_checkout compose-dzhz-ui "$rev" "$root"
    fi
    [[ -d "$root/ui/src/ohosMain/kotlin" && -d "$root/markdown/src/ohosMain/kotlin" &&
        -d "$root/rive/src/ohosMain/kotlin" && -f "$root/rive/ohos/host/RiveSurface.ets" ]]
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

run_gradle_with_retry() {
    local attempt=1
    local max_attempts=3
    while true; do
        if bash ./gradlew --no-daemon --max-workers=2 \
            -Dorg.gradle.internal.http.connectionTimeout=30000 \
            -Dorg.gradle.internal.http.socketTimeout=120000 \
            -Dorg.gradle.internal.repository.max.tentatives=5 \
            -Dorg.gradle.internal.repository.initial.backoff=2000 "$@"; then
            return 0
        fi
        if (( attempt >= max_attempts )); then
            return 1
        fi
        echo "Gradle dependency build failed (attempt $attempt/$max_attempts), retrying..." >&2
        sleep $((attempt * 10))
        attempt=$((attempt + 1))
    done
}

prepare_colors() {
    local repo="$PWD/harmony/.deps/team-maven"
    if [[ ! -f "$repo/io/github/xjtu-dzhz/material-color-utilities-ohosarm64/6.1.0-ohos.1/material-color-utilities-ohosarm64-6.1.0-ohos.1.pom" ]] ||
        [[ ! -f "$repo/io/github/xjtu-dzhz/material-color-utilities-ohosx64/6.1.0-ohos.1/material-color-utilities-ohosx64-6.1.0-ohos.1.pom" ]]; then
        pinned_checkout material-color-utilities-ohos 3a8f0a7fe34d6e9ad4ec01e2b5ec63d7f3eadb6d harmony/.deps/material-color
        (
            cd harmony/.deps/material-color/harmony
            run_gradle_with_retry "-Pkotlin.native.home=$CPF_KOTLIN_NATIVE_HOME" \
                "-Dmaven.repo.local=$repo" :material-color-utilities:publishToMavenLocal
        )
    fi
    local miuix_ready=true
    for mod in miuix-core miuix-material miuix-squircle miuix-nav; do
        if [[ ! -f "$repo/io/github/jimmywang0417/$mod-ohosarm64/0.9.5-ohos.1-SNAPSHOT/$mod-ohosarm64-0.9.5-ohos.1-SNAPSHOT.pom" ]]; then
            miuix_ready=false
            break
        fi
    done
    if [[ "$miuix_ready" != true ]]; then
        pinned_checkout miuix-ohos 92c24e224920736d0bb9805f5eb9396f57c92dc0 harmony/.deps/miuix-ohos
        (
            cd harmony/.deps/miuix-ohos/harmony
            run_gradle_with_retry "-Pkotlin.native.home=$CPF_KOTLIN_NATIVE_HOME" \
                "-Dmaven.repo.local=$repo" \
                :miuix-core:publishToMavenLocal :miuix-material:publishToMavenLocal \
                :miuix-squircle:publishToMavenLocal :miuix-nav:publishToMavenLocal
        )
    fi
}
