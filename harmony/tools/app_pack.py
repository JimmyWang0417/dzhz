"""Assemble an AppGallery App Pack from the verified single-module phone HAP."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

BUNDLE = "com.xjtu.toolbox.hm"
ENTRY = "entry-default.hap"


def inspect_hap(hap, version=None, code=None):
    manifest = json.loads(hap.read("module.json"))
    app = manifest["app"]
    module = manifest["module"]
    pack = json.loads(hap.read("pack.info"))
    summary = pack["summary"]["app"]
    if (app["bundleName"] != BUNDLE or summary["bundleName"] != BUNDLE
            or app["debug"] is not False or app["buildMode"] != "release"
            or module["name"] != "entry" or module["deviceTypes"] != ["phone"]
            or summary["version"]["code"] != app["versionCode"]
            or summary["version"]["name"] != app["versionName"]
            or (version is not None and app["versionName"] != version)
            or (code is not None and str(app["versionCode"]) != str(code))
            or [p["name"] + ".hap" for p in pack["packages"]] != [ENTRY]):
        raise ValueError("Unexpected HarmonyOS release identity, version or module")
    shortcuts = json.loads(hap.read("resources/base/profile/shortcuts_config.json"))
    if not shortcuts["shortcuts"] or any(
        want["bundleName"] != BUNDLE for item in shortcuts["shortcuts"] for want in item["wants"]
    ):
        raise ValueError("Wrong shortcut target")
    return app


def contents(archive):
    if len(archive.namelist()) != len(set(archive.namelist())):
        raise ValueError("Duplicate files in HAP")
    return {n: hashlib.sha256(archive.read(n)).digest() for n in archive.namelist()}


def inspect_app(path, version=None, code=None, expected=None):
    with zipfile.ZipFile(path) as archive:
        if sorted(archive.namelist()) != [ENTRY, "pack.info"]:
            raise ValueError("Unexpected App Pack layout")
        with zipfile.ZipFile(io.BytesIO(archive.read(ENTRY))) as hap:
            if archive.read("pack.info") != hap.read("pack.info"):
                raise ValueError("Different inner and outer pack.info")
            app = inspect_hap(hap, version, code)
            if expected is not None and contents(hap) != expected:
                raise ValueError("Payload changed during packaging")
            return app


def build(hap_path, jar, output):
    with tempfile.TemporaryDirectory() as stage:
        entry = Path(stage) / ENTRY
        info = Path(stage) / "pack.info"
        shutil.copyfile(hap_path, entry)
        with zipfile.ZipFile(entry) as hap:
            inspect_hap(hap)
            expected = contents(hap)
            info.write_bytes(hap.read("pack.info"))
        target = Path(stage) / "release.app"
        subprocess.run(["java", "-jar", str(jar), "--mode", "app", "--hap-path", str(entry),
                        "--pack-info-path", str(info), "--out-path", str(target)], check=True)
        app = inspect_app(target, expected=expected)
        shutil.copyfile(target, output)
        print("Verified App Pack", BUNDLE, app["versionName"], app["versionCode"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("hap", type=Path)
    parser.add_argument("jar", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    build(args.hap, args.jar, args.output)
