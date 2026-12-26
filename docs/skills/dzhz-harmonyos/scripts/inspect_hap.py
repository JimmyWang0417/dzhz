#!/usr/bin/env python3
"""Verify a phone HAP and measure its packaged ARM64 library with GNU binutils."""
import argparse
from contextlib import redirect_stdout
import io
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
from zipfile import ZipFile

ROOT = Path(subprocess.check_output(["git", "rev-parse", "--show-toplevel"], text=True).strip())
sys.path.insert(0, str(ROOT / "harmony/tools"))
from verify import RIVE_RAW_ASSETS, verify


def check_exports(label, symbols, expected):
    missing = sorted(expected - symbols)
    stubs = sum("_konan_function_" in name for name in symbols)
    if missing or stubs:
        raise SystemExit(f"{label}: missing={missing}, _konan_function_={stubs}")
    return {"c_names": len(expected), "konan_stubs": stubs}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("hap", type=Path)
    parser.add_argument("--header", type=Path, help="matching libkn_api.h from a local link")
    args = parser.parse_args()
    metadata = args.hap.with_name("source.txt")
    with redirect_stdout(io.StringIO()) as report:
        verify(args.hap, "arm64-v8a", metadata=metadata if metadata.exists() else None)
    identity = json.loads(report.getvalue())
    sources = ROOT / "harmony/client/src/ohosMain/kotlin"
    names = {name for path in sources.rglob("*.kt")
             for name in re.findall(r'@CName\(\s*"([\w]+)"', path.read_text())}
    if not names:
        raise SystemExit("No @CName declarations found")
    result = {"hap_bytes": args.hap.stat().st_size, "sha256": hashlib.sha256(args.hap.read_bytes()).hexdigest(),
              "build_id": identity["build_id"], "header": None}
    if args.header:
        content = args.header.read_text()
        result["header"] = check_exports("libkn_api.h", set(re.findall(r"\b\w+\b", content)), names)
        result["header"]["bytes"] = args.header.stat().st_size
    with ZipFile(args.hap) as hap, tempfile.TemporaryDirectory() as tmp:
        riv = sorted(n for n in hap.namelist() if n.lower().endswith(".riv"))
        if riv != sorted("resources/rawfile/rive/" + n for n in RIVE_RAW_ASSETS):
            raise SystemExit(f"Unexpected Rive assets: {riv}")
        result["rive"] = riv
        lib = hap.getinfo("libs/arm64-v8a/libkn.so")
        result.update(lib_compressed=lib.compress_size, lib_bytes=lib.file_size)
        so = hap.extract(lib, tmp)
        symbols = subprocess.check_output(["nm", "-D", "--defined-only", so], text=True)
        exports = {s.split()[-1].split("@")[0] for s in symbols.splitlines() if s.strip()}
        result["elf"] = check_exports("libkn.so", exports, names)
        sections = subprocess.check_output(["readelf", "-SW", so], text=True)
        for section in (".text", ".rodata", ".data.rel.ro"):
            row = next(line for line in sections.splitlines() if line.partition("]")[2].split()[:1] == [section])
            result[section] = int(row.partition("]")[2].split()[4], 16)
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
