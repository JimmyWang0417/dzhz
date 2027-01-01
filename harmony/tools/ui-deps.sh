# Sourced from the repository root.
# Use the OHOS port of the upstream UI submodule, including its window privacy fixes.
pinned_checkout() {
    local name=$1 rev=$2 path=$3
    if [[ ! -d "$path/.git" ]]; then
        git init -q "$path"
        git -C "$path" fetch --depth=1 --no-tags "https://github.com/xjtu-dzhz/$name.git" "$rev"
        git -C "$path" checkout -q --detach "$rev"
    fi
    test "$(git -C "$path" rev-parse HEAD)" = "$rev"
    git -C "$path" diff --exit-code HEAD
}
prepare_ui() {
    local rev=c152a011c3e01a987bfbf4762cd06b206f947bf9
    local sub=thirdparty/compose-dzhz-ui
    if [[ -d "$sub/ui/src/commonMain/kotlin" ]] &&
        [[ "$(git -C "$sub" rev-parse HEAD 2>/dev/null)" == "$rev" ]] &&
        git -C "$sub" diff --exit-code HEAD >/dev/null 2>&1; then
        return 0
    fi
    pinned_checkout compose-dzhz-ui "$rev" harmony/.deps/dzhz-ui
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
