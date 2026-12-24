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
publish="$PWD/build/artifacts/$abi"
mkdir -p "$PWD/build/artifacts"
rm -rf -- "$publish"
out="$(mktemp -d "$PWD/build/artifacts/.$abi.XXXXXX")"
trap 'rm -rf -- "$out"' EXIT
# Always ask Gradle to resolve the link task. Reusing an arbitrary libkn.so on disk
# can silently put yesterday's UI inside today's ArkTS package.
tools/gradle.sh ":client:linkDebugShared${target^}" | sed -u '/^\[CAdapterGenerator\] No module filtering configured/d'
# The static manifest is rendered from the same compiled catalog as the mobile settings row.
../gradlew -p tests launcherProfile
# Hvigor writes unquoted absolute paths in summary.cmake. Keep the host build
# in a fresh private directory even when the checkout path contains spaces.
project="$PWD"
stageRoot="$project/build"
if [[ "$stageRoot" =~ [[:space:]] ]]; then stageRoot=/tmp; fi
stage="$(mktemp -d "$stageRoot/host-$abi.XXXXXXXX")"
trap 'rm -rf -- "$stage" "$out"' EXIT
entry="$stage/entry"
native="$PWD/client/build/bin/$target/debugShared"
python3 - "$abi" "$stage" <<'PY'
import json, pathlib, shutil, sys
abi, stage = sys.argv[1], pathlib.Path(sys.argv[2])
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
config["buildOption"]["nativeLib"] = {"filter":{"excludes":[f"**/{other}/*.so",f"{other}/*.so"]}}
profile.write_text(json.dumps(config))
PY
cp tests/build/profiles/shortcuts_config.json "$entry/src/main/resources/base/profile/"
mkdir -p "$entry/libs/$abi" "$entry/src/main/cpp/include/$abi"
cp "$native/libkn.so" "$entry/libs/$abi/"
cp "$native/libkn_api.h" "$entry/src/main/cpp/include/$abi/"
resources="$entry/src/main/resources/rawfile/composeResources/xjtutoolbox.shared.designsystem.generated.resources"
mkdir -p "$resources/drawable"
cp "$stage/AppScope/resources/base/media/icon.svg" "$entry/src/main/resources/rawfile/schedule.svg"
fonts=.deps/latex-fonts-katex-jvm.jar
printf '%s  %s\n' 03283ea17e4d52fc4b78750c2afe8f4ed102965fcb6214736117de338a343e4c "$fonts" | sha256sum -c --status
unzip -q "$fonts" 'composeResources/com.hrm.latex.fonts.katex.resources/font/*.ttf' -d "$entry/src/main/resources/rawfile"
python3 -B tools/game_assets.py "$entry/src/main/resources/rawfile"
mkdir -p "$entry/src/main/resources/rawfile/content" "$entry/src/main/resources/rawfile/termreport"
cp -R ../shared/model/src/commonMain/resources/content/. "$entry/src/main/resources/rawfile/content/"
cp -R ../data/src/commonMain/resources/termreport/. "$entry/src/main/resources/rawfile/termreport/"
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
hvigorw --mode module -p product=default -p module=entry@default -p buildMode=debug clean assembleHap --no-daemon
hap="$out/dzhz-$abi-unsigned.hap"
cp entry/build/default/outputs/default/entry-default-unsigned.hap "$hap"
python3 "$project/tools/verify.py" "$hap" "$abi" "$native/libkn.so" --metadata "$project/client/build/phoneVersion/version.properties" > "$out/verified.txt"
cat "$out/verified.txt"
cd "$out"
sha256sum *.hap > SHA256SUMS.sha256
mv -T "$out" "$publish"
