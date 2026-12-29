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
    pinned_checkout compose-dzhz-ui c152a011c3e01a987bfbf4762cd06b206f947bf9 harmony/.deps/dzhz-ui
}

prepare_colors() {
    pinned_checkout material-color-utilities-ohos 3a8f0a7fe34d6e9ad4ec01e2b5ec63d7f3eadb6d harmony/.deps/material-color
    (
        repo="$PWD/harmony/.deps/team-maven"
        cd harmony/.deps/material-color/harmony
        bash ./gradlew --no-daemon --max-workers=2 "-Pkotlin.native.home=$CPF_KOTLIN_NATIVE_HOME" \
            "-Dmaven.repo.local=$repo" :material-color-utilities:publishToMavenLocal
    )
}
