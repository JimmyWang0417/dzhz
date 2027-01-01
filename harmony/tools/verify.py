"""Validate package metadata, Ark bytecode, assets, and actual ELF architecture."""
import argparse
import hashlib
import json
import os
import re
import struct
import zipfile
from pathlib import Path
from game_assets import verify_assets


def identity(data):
    # Hvigor strips debug sections. Compare the executable code, constants and
    # linker-generated note, which must survive packaging unchanged.
    table = struct.unpack_from("<Q", data, 40)[0]
    stride, count, index = struct.unpack_from("<HHH", data, 58)
    if stride != 64 or not 0 < index < count or table + count * stride > len(data):
        raise ValueError("invalid ELF section header")
    sections = [struct.unpack_from("<IIQQQQ", data, table + i * stride) for i in range(count)]
    strings, length = sections[index][4:]
    names = data[strings:strings + length]
    result = {}
    for name, _, _, _, offset, length in sections:
        key = names[name:names.index(b"\0", name)]
        if key not in (b".text", b".rodata", b".data.rel.ro", b".note.gnu.build-id"):
            continue
        if not length or offset + length > len(data):
            raise ValueError("invalid ELF section bounds")
        section = data[offset:offset + length]
        if key == b".note.gnu.build-id":
            result["build_id"] = section[16:].hex()
        else:
            result[key.decode()] = hashlib.sha256(section).hexdigest()
    if len(result) != 4 or not result["build_id"]:
        raise ValueError("missing executable identity")
    return result


def verify_math_fonts(hap):
    root = "resources/rawfile/"
    prefix = root + "composeResources/com.hrm.latex.fonts.katex.resources/font/"
    fonts = sorted(name for name in hap.namelist() if name.startswith(prefix) and name.endswith(".ttf"))
    if len(fonts) != 20:
        raise ValueError("missing or duplicate KaTeX fonts")
    digest = hashlib.sha256()
    for path in fonts:
        digest.update(path[len(root):].encode())
        digest.update(hashlib.sha256(hap.read(path)).digest())
    if digest.hexdigest() != "f7e0a30952a60796da1d98cfdb8643be7980a66784a1db4ac6488234f0f90faf":
        raise ValueError("KaTeX fonts differ from latex-fonts-katex 1.6.3")


def verify_artwork(hap, info, check_source, expected_artwork=None):
    app = info["app"]
    entry = next(a for a in info["module"]["abilities"] if a["name"] == "EntryAbility")
    if (not app.get("iconId") or app["iconId"] != entry.get("iconId")
            or app["iconId"] != entry.get("startWindowIconId") or app["icon"] != "$media:icon"):
        raise ValueError("launcher and starting window must use the same icon")
    icon = "resources/base/media/icon."
    avatar = ("resources/rawfile/composeResources/"
              "xjtutoolbox.shared.designsystem.generated.resources/drawable/daizong_avatar.webp")
    branded = icon + "png" in hap.namelist()
    if branded == (icon + "svg" in hap.namelist()) or branded != (avatar in hap.namelist()):
        raise ValueError("missing or mixed launcher and avatar resources")
    if expected_artwork is not None and expected_artwork != str(branded).lower():
        raise ValueError("packaged artwork does not match the build")
    image = hap.read(icon + ("png" if branded else "svg"))
    if len(image) < 100 or (branded and hap.getinfo(avatar).file_size < 100):
        raise ValueError("empty artwork")
    # Old downloads may predate the poster asset. All new builds must carry the exact launcher.
    poster = avatar.rsplit("/", 1)[0] + "/app_icon"
    if check_source or poster in hap.namelist():
        if hap.namelist().count(poster) != 1 or hap.read(poster) != image:
            raise ValueError("report icon differs from the launcher")
    # Download verification also works from a checkout at a different revision.
    if check_source:
        if branded != (os.environ.get("DZHZ_ARTWORK_AUTHORIZED") == "true"):
            raise ValueError("unexpected artwork selection")
        if branded:
            repo = Path(__file__).resolve().parents[2]
            if image != (repo / "web/src/wasmJsMain/resources/icons/icon-512.png").read_bytes():
                raise ValueError("launcher icon differs from the project icon")
            source = repo / "shared/designsystem/src/jvmMain/composeResources/drawable/daizong_avatar.webp"
            if hap.read(avatar) != source.read_bytes():
                raise ValueError("avatar differs from the shared resource")


def verify_shortcuts(hap, base, app_icon_id):
    profile = "profile/shortcuts_config.json"
    expected = json.loads((base / profile).read_bytes())
    packaged = json.loads(hap.read("resources/base/" + profile))
    # restool rewrites named references to numeric IDs. Each shortcut owns both resources.
    seen = {int(app_icon_id)}
    for source, actual in zip(expected["shortcuts"], packaged["shortcuts"]):
        key = "shortcut_" + source["shortcutId"].removeprefix("route-")
        for field, kind in (("label", "string"), ("icon", "media")):
            ref = actual.get(field, "")
            match = re.fullmatch(rf"\${kind}:([1-9][0-9]*)", ref)
            if source[field] != f"${kind}:{key}" or not match or int(match[1]) in seen:
                raise ValueError(f"invalid or reused shortcut {field} for {key}")
            seen.add(int(match[1]))
            source[field] = ref
        icon = f"media/{key}.svg"
        if hap.read("resources/base/" + icon) != (base / icon).read_bytes():
            raise ValueError(f"wrong shortcut artwork for {key}")
    if packaged != expected:
        raise ValueError("launcher shortcuts differ from the shared catalog")


def verify_version(app, values):
    if app.get("versionName") != values["versionName"] or app.get("versionCode") != int(values["versionCode"]):
        raise ValueError("packaged version does not match the build")


def verify_phone_libraries(hap, module, abi):
    if module.get("deviceTypes") != ["phone"]:
        raise ValueError("expected a phone-only HAP")
    machines = {"arm64-v8a": 0xB7, "x86_64": 0x3E}
    if abi not in machines:
        raise ValueError(f"unsupported phone ABI: {abi}")
    prefix = f"libs/{abi}/"
    libraries = {name for name in hap.namelist() if name.endswith(".so")}
    required = {"libentry.so", "libkn.so", "libskikobridge.so", "libc++_shared.so"}
    if abi == "arm64-v8a":
        required.add("libohos_rive.so")
    if not {prefix + name for name in required} <= libraries:
        raise ValueError(f"missing {abi} phone libraries")
    for path in libraries:
        if not path.startswith(prefix) or path.count("/") != 2:
            raise ValueError(f"unexpected ABI path: {path}")
        with hap.open(path) as stream:
            header = stream.read(20)
        # ELF64, little endian, with the requested phone ABI. Check vendor libraries too.
        machine = int.from_bytes(header[18:20], "little")
        if header[:6] != b"\x7fELF\x02\x01" or machine != machines[abi]:
            raise ValueError(f"wrong ELF architecture in {path}")


CONTENT_ASSETS = ("campus-guide.md", "changelog.json", "library-plans.json", "face-navigation.js")
TERMREPORT_ASSETS = (
    "report.css", "report.js", "farewell.css", "scenes.css",
    "star-chart.css", "star-lot.css", "year-moments.css", "year.css",
    "project-story-snapshot.json",
)
RIVE_RAW_ASSETS = ("pidai_cat.riv", "pidai_sleepy.riv", "pidai_whale.riv")
RIVE_STILL_ASSETS = ("pidai_cat.webp", "pidai_sleepy.webp", "pidai_whale.webp")


def verify_bundled_assets(hap, check_source):
    repo = Path(__file__).resolve().parents[2]
    groups = [
        ("content", CONTENT_ASSETS, repo / "shared/model/src/commonMain/resources/content"),
        ("termreport", TERMREPORT_ASSETS, repo / "feature/termreport/src/commonMain/resources/termreport"),
        ("rive", RIVE_RAW_ASSETS, repo / "feature/agent-rive/res/raw"),
        ("rive", RIVE_STILL_ASSETS, repo / "feature/agent-rive/res/drawable-nodpi"),
    ]
    names = set(hap.namelist())
    for folder, files, source_dir in groups:
        for filename in files:
            entry = f"resources/rawfile/{folder}/{filename}"
            if entry not in names:
                raise ValueError(f"missing bundled asset {entry}")
            data = hap.read(entry)
            if not data:
                raise ValueError(f"empty bundled asset {entry}")
            if check_source and data != (source_dir / filename).read_bytes():
                raise ValueError(f"bundled asset differs from source: {entry}")
    leaked_riv = sorted(
        n for n in names
        if n.startswith("resources/rawfile/") and n.endswith(".riv") and not n.startswith("resources/rawfile/rive/")
    )
    if leaked_riv:
        raise ValueError(f"unexpected sample .riv leaked from dependency HAR: {leaked_riv[0]}")


def verify(path, abi, native=None, metadata=None):
    if abi not in ("arm64-v8a", "x86_64"):
        raise ValueError("Expected arm64-v8a or x86_64")
    with zipfile.ZipFile(path) as hap:
        if hap.testzip() is not None or len(hap.namelist()) != len(set(hap.namelist())):
            raise ValueError("corrupt or duplicate HAP entries")
        info = json.loads(hap.read("module.json"))
        if info["app"]["bundleName"] != "com.xjtu.toolbox.hm" or info["module"]["mainElement"] != "EntryAbility":
            raise ValueError("wrong application")
        values = {}
        if metadata is not None:
            values = dict(line.split("=", 1) for line in Path(metadata).read_text().splitlines())
            # Older downloads predate the version fields in source.txt.
            if native is not None or "versionName" in values or "versionCode" in values:
                verify_version(info["app"], values)
        verify_artwork(hap, info, native is not None, values.get("project_artwork"))
        verify_assets(hap, native is not None)
        verify_math_fonts(hap)
        verify_bundled_assets(hap, native is not None)
        if native is not None:
            base = Path(__file__).resolve().parents[1] / "tests/build/launcher-resources"
            verify_shortcuts(hap, base, info["app"]["iconId"])
        pages = json.loads(hap.read("resources/base/profile/main_pages.json"))
        if "pages/Index" not in pages["src"]:
            raise ValueError("entry page missing")
        verify_phone_libraries(hap, info["module"], abi)
        actual = identity(hap.read(f"libs/{abi}/libkn.so"))
        if native is not None and actual != identity(Path(native).read_bytes()):
            raise ValueError("packaged libkn.so does not match linked Kotlin binary")
        # Preserve the three-field report format used by existing downloaders.
        # The build also compares .data.rel.ro, where Kotlin/Native puts UI strings.
        actual.pop(".data.rel.ro")
        print(json.dumps(actual, sort_keys=True))
        for name in ["resources/rawfile/NOTICE/LICENSE", "resources/rawfile/NOTICE/README.txt",
                     "resources.index", "ets/modules.abc",
                     "resources/rawfile/composeResources/xjtutoolbox.shared.designsystem.generated.resources/drawable/hero_forest.webp"]:
            if hap.getinfo(name).file_size < 100:
                raise ValueError(f"empty resource {name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("hap", type=Path)
    parser.add_argument("abi", choices=["arm64-v8a", "x86_64"])
    parser.add_argument("native", nargs="?", type=Path)
    parser.add_argument("--metadata", type=Path)
    args = parser.parse_args()
    verify(args.hap, args.abi, args.native, args.metadata)
    print("HAP validation passed", args.abi)
