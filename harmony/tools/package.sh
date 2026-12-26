#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
abi=${1:?expected arm64-v8a}
case "$abi" in
    arm64-v8a) target=ohosArm64 ;;
    x86_64)
        if [[ ${DZHZ_SIMULATOR_PACKAGE:-false} != true ]]; then
            echo 'x86_64 is reserved for the simulator-only package entry point' >&2
            exit 2
        fi
        target=ohosX64
        ;;
    *) exit 2 ;;
esac
default_build_type=debug
if [[ $abi == arm64-v8a ]]; then default_build_type=release; fi
build_type=${DZHZ_BUILD_TYPE:-$default_build_type}
case "$build_type" in
    debug) link_task="linkDebugShared${target^}"; native_dir="debugShared" ;;
    release) link_task="linkReleaseShared${target^}"; native_dir="releaseShared" ;;
    *) echo "Unsupported DZHZ_BUILD_TYPE: $build_type" >&2; exit 2 ;;
esac
default_hvigor_mode=debug
if [[ $abi == arm64-v8a ]]; then default_hvigor_mode=release; fi
hvigor_mode=${DZHZ_HVIGOR_MODE:-$default_hvigor_mode}
case "$hvigor_mode" in
    debug|release) ;;
    *) echo "Unsupported DZHZ_HVIGOR_MODE: $hvigor_mode" >&2; exit 2 ;;
esac
publish="$PWD/build/artifacts/$abi"
mkdir -p "$PWD/build/artifacts"
rm -rf -- "$publish"
out="$(mktemp -d "$PWD/build/artifacts/.$abi.XXXXXX")"
trap 'rm -rf -- "$out"' EXIT
# Always ask Gradle to resolve the link task. Reusing an arbitrary libkn.so on disk
# can silently put yesterday's UI inside today's ArkTS package.
gradle_extra=()
if [[ ${CI:-false} == true ]]; then
    gradle_extra+=(--no-daemon)
    # Separate compilation from native linking on CI so the compile JVM exits and
    # releases its heap before Kotlin/Native + LLVM linking peaks in RAM.
    tools/gradle.sh "${gradle_extra[@]}" ":client:compileKotlin${target^}"
fi
# Kotlin/Native launches a separate JVM for the optimized link (3 GiB by default).
link_args=()
if [[ $abi == arm64-v8a && $build_type == release && ${DZHZ_FULL_LTO:-false} == true ]]; then
    link_args+=("-Pkotlin.native.jvmArgs=-Xmx12g -XX:+UseG1GC -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30 -XX:G1PeriodicGCInterval=30000")
fi
tools/gradle.sh ${gradle_extra[@]+"${gradle_extra[@]}"} ${link_args[@]+"${link_args[@]}"} ":client:$link_task" |
    sed -u '/^\[CAdapterGenerator\] No module filtering configured/d'
# The static manifest is rendered from the same compiled catalog as the mobile settings row.
../gradlew -p tests ${gradle_extra[@]+"${gradle_extra[@]}"} launcherProfile
# Hvigor writes unquoted absolute paths in summary.cmake. Keep the host build
# in a fresh private directory even when the checkout path contains spaces.
project="$PWD"
stageRoot="$project/build"
if [[ "$stageRoot" =~ [[:space:]] ]]; then stageRoot=/tmp; fi
stage="$(mktemp -d "$stageRoot/host-$abi.XXXXXXXX")"
trap 'rm -rf -- "$stage" "$out"' EXIT
entry="$stage/entry"
native="$PWD/client/build/bin/$target/$native_dir"
python3 - "$abi" "$stage" "$hvigor_mode" <<'PY'
import json, pathlib, shutil, sys
abi, stage, hvigor_mode = sys.argv[1], pathlib.Path(sys.argv[2]), sys.argv[3]
shutil.copytree('host', stage, dirs_exist_ok=True,
    ignore=shutil.ignore_patterns('build', '.hvigor', 'oh_modules', '.cxx', 'local.properties', 'libs', 'include'))
app = stage / 'AppScope/app.json5'
info = json.loads(app.read_text())
version = pathlib.Path('client/build/phoneVersion/version.properties')
info['app'].update(line.split('=', 1) for line in version.read_text().splitlines())
info['app']['versionCode'] = int(info['app']['versionCode'])
app.write_text(json.dumps(info))
profile = stage / 'entry/build-profile.json5'
config = json.loads(profile.read_text())
config['buildOption']['externalNativeOptions']['abiFilters'] = [abi]
other = "arm64-v8a" if abi == "x86_64" else "x86_64"
config["buildOption"]["nativeLib"] = {
    "debugSymbol": {"strip": True},
    "filter": {
        "excludes": [f"**/{other}/*.so", f"{other}/*.so"],
        "pickFirsts": ["**/libc++_shared.so"],
    },
}
if hvigor_mode == "release":
    # Keep NAPI and exported bridge symbols unmangled in release ArkTS builds.
    config["buildOption"]["arkOptions"] = {"obfuscation": {"ruleOptions": {"enable": False}}}
profile.write_text(json.dumps(config))
PY
cp tests/build/profiles/shortcuts_config.json "$entry/src/main/resources/base/profile/"
mkdir -p "$entry/libs/$abi" "$entry/src/main/cpp/include/$abi"
cp "$native/libkn.so" "$entry/libs/$abi/"
if [[ -f "$native/libkn_api.h" ]]; then cp "$native/libkn_api.h" "$entry/src/main/cpp/include/$abi/"; fi
resources="$entry/src/main/resources/rawfile/composeResources/xjtutoolbox.shared.designsystem.generated.resources"
mkdir -p "$resources/drawable"
cp "$stage/AppScope/resources/base/media/icon.svg" "$entry/src/main/resources/rawfile/schedule.svg"
fonts=.deps/latex-fonts-katex-jvm.jar
printf '%s  %s\n' 03283ea17e4d52fc4b78750c2afe8f4ed102965fcb6214736117de338a343e4c "$fonts" | sha256sum -c --status
unzip -q "$fonts" 'composeResources/com.hrm.latex.fonts.katex.resources/font/*.ttf' -d "$entry/src/main/resources/rawfile"
python3 -B tools/game_assets.py "$entry/src/main/resources/rawfile"
mkdir -p "$entry/src/main/resources/rawfile/content" "$entry/src/main/resources/rawfile/termreport" "$entry/src/main/resources/rawfile/rive"
cp -R ../shared/model/src/commonMain/resources/content/. "$entry/src/main/resources/rawfile/content/"
cp -R ../data/src/commonMain/resources/termreport/. "$entry/src/main/resources/rawfile/termreport/"
cp ../feature/agent-rive/res/raw/pidai_cat.riv ../feature/agent-rive/res/raw/pidai_whale.riv "$entry/src/main/resources/rawfile/rive/"
cp ../feature/agent-rive/res/drawable-nodpi/pidai_cat.webp ../feature/agent-rive/res/drawable-nodpi/pidai_whale.webp "$entry/src/main/resources/rawfile/rive/"
cp ../shared/designsystem/src/jvmMain/composeResources/drawable/hero_forest.webp "$resources/drawable/"
media="$stage/AppScope/resources/base/media"
app_icon="$media/icon.svg"
if [[ ${DZHZ_ARTWORK_AUTHORIZED:-false} == true ]]; then
    # Both desktop launch and the starting window reference $media:icon.
    rm -- "$app_icon"
    app_icon="$media/icon.png"
    cp ../web/src/wasmJsMain/resources/icons/icon-512.png "$app_icon"
    cp ../shared/designsystem/src/jvmMain/composeResources/drawable/daizong_avatar.webp "$resources/drawable/"
fi
# Keep the same offline icon for Compose as the staged launcher, including the default SVG.
cp "$app_icon" "$resources/drawable/app_icon"
notice="$entry/src/main/resources/rawfile/NOTICE"
mkdir -p "$notice"
cp -R NOTICE/. "$notice/"
cp ../LICENSE ../THIRD_PARTY_NOTICES.md "$notice/"
cp ../thirdparty/pinyin/LICENSE "$notice/kmp-pinyin-LICENSE.txt"
cp ../thirdparty/pinyin/NOTICE "$notice/kmp-pinyin-NOTICE.txt"
cd "$stage"
ohpm install --all
# @ohos/rive 1.0.4 bundles ~19.4 MB of upstream demo/test rawfiles in its HAR.
# Remove only that HAR's unused rawfile directory inside the ephemeral staging tree.
find "$stage/oh_modules" -path '*/@ohos/rive/src/main/resources/rawfile' -type d -exec rm -rf {} + 2>/dev/null || true
hvigorw --mode module -p product=default -p module=entry@default -p buildMode="$hvigor_mode" clean assembleHap --no-daemon
hap="$out/dzhz-$abi-unsigned.hap"
cp entry/build/default/outputs/default/entry-default-unsigned.hap "$hap"
if [[ $hvigor_mode == release ]]; then
    python3 - "$hap" <<'PY'
import pathlib, sys, zipfile
src = pathlib.Path(sys.argv[1])
tmp = src.with_suffix(".hap.repacked")
with zipfile.ZipFile(src, "r") as zin, zipfile.ZipFile(tmp, "w") as zout:
    for info in zin.infolist():
        data = zin.read(info.filename)
        out_info = zipfile.ZipInfo(filename=info.filename, date_time=info.date_time)
        out_info.compress_type = info.compress_type
        out_info.comment = info.comment
        out_info.extra = info.extra
        out_info.create_system = info.create_system
        out_info.create_version = info.create_version
        out_info.extract_version = info.extract_version
        out_info.flag_bits = info.flag_bits & ~0x8
        out_info.internal_attr = info.internal_attr
        out_info.external_attr = info.external_attr
        if info.compress_type == zipfile.ZIP_DEFLATED:
            zout.writestr(out_info, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
        else:
            zout.writestr(out_info, data, compress_type=zipfile.ZIP_STORED)
tmp.replace(src)
PY
fi
python3 "$project/tools/verify.py" "$hap" "$abi" "$native/libkn.so" --metadata "$project/client/build/phoneVersion/version.properties" > "$out/verified.txt"
cat "$out/verified.txt"
cd "$out"
sha256sum *.hap > SHA256SUMS.sha256
mv -T "$out" "$publish"
