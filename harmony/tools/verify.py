"""Validate package metadata, Ark bytecode, assets, and actual ELF architecture."""
import json
import sys
import zipfile
from pathlib import Path


def verify(path, abi):
    machine = {"x86_64": 62, "arm64-v8a": 183}[abi]
    with zipfile.ZipFile(path) as hap:
        if hap.testzip() is not None or len(hap.namelist()) != len(set(hap.namelist())):
            raise ValueError("corrupt or duplicate HAP entries")
        info = json.loads(hap.read("module.json"))
        if info["app"]["bundleName"] != "com.xjtu.toolbox.harmony" or info["module"]["mainElement"] != "EntryAbility":
            raise ValueError("wrong application")
        pages = json.loads(hap.read("resources/base/profile/main_pages.json"))
        if "pages/Index" not in pages["src"]:
            raise ValueError("entry page missing")
        if {name.split("/")[1] for name in hap.namelist() if name.endswith(".so")} != {abi}:
            raise ValueError("unexpected ABI")
        for name in ["libentry.so", "libkn.so", "libskikobridge.so", "libc++_shared.so"]:
            with hap.open(f"libs/{abi}/{name}") as stream:
                header = stream.read(20)
                if header[:6] != b"\x7fELF\x02\x01" or int.from_bytes(header[18:20], "little") != machine:
                    raise ValueError(f"wrong ELF architecture in {name}")
        for name in ["resources.index", "ets/modules.abc", "resources/base/media/icon.png",
                     "resources/rawfile/composeResources/xjtutoolbox.shared.designsystem.generated.resources/drawable/daizong_avatar.webp"]:
            if hap.getinfo(name).file_size < 100:
                raise ValueError(f"empty resource {name}")


if __name__ == "__main__":
    verify(Path(sys.argv[1]), sys.argv[2])
    print("HAP validation passed", sys.argv[2])
