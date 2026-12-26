"""Measure the ARM64 release from this Actions job after verify.py succeeds."""
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

root = Path("harmony")
native = root / "client/build/bin/ohosArm64/releaseShared"
hap = root / "build/artifacts/arm64-v8a/dzhz-arm64-v8a-unsigned.hap"
header = (native / "libkn_api.h").read_bytes()
names = {
    name for src in (root / "client/src/ohosMain").rglob("*.kt")
    for name in re.findall(r'@CName\("(\w+)"\)', src.read_text())
}
sections = subprocess.check_output(["readelf", "-SW", native / "libkn.so"], text=True)
for line in sections.splitlines():
    fields = line.partition("]")[2].split()
    if fields and fields[0] in {".text", ".rodata", ".data.rel.ro"}:
        print("LTO", fields[0], int(fields[4], 16))
with zipfile.ZipFile(hap) as archive, tempfile.TemporaryDirectory() as work:
    so = archive.getinfo("libs/arm64-v8a/libkn.so")
    print("LTO hap", hap.stat().st_size, "compressed", so.compress_size, "raw", so.file_size)
    rive = sorted(p for p in archive.namelist() if p.lower().endswith(".riv"))
    print("LTO rive", rive)
    binary = archive.extract(so, work)
    symbols = subprocess.check_output(["nm", "-D", "--defined-only", binary], text=True)
exports = {line.split()[-1].split("@")[0] for line in symbols.splitlines() if line.strip()}
missing = {name for name in names if not re.search(r"\b" + name + r"\s*\(", header.decode())}
print("LTO header", len(header), "stubs", header.count(b"_konan_function_"),
      "CNames", len(names), "missing declarations", sorted(missing), "missing exports", sorted(names - exports))
if len(names) != 20 or missing or names - exports or b"_konan_function_" in header:
    raise SystemExit("Unexpected C API")
if rive != ["resources/rawfile/rive/pidai_cat.riv", "resources/rawfile/rive/pidai_whale.riv"]:
    raise SystemExit("Unexpected Rive assets")
