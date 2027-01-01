"""Recompress the unsigned Hvigor HAP before verification and signing."""
import argparse
import copy
import ctypes
from pathlib import Path
import tempfile
import zipfile
import zlib


def load_libdeflate():
    lib = ctypes.CDLL("libdeflate.so.0")
    ptr, size = ctypes.c_void_p, ctypes.c_size_t
    lib.libdeflate_alloc_compressor.argtypes = [ctypes.c_int]
    lib.libdeflate_alloc_compressor.restype = ptr
    lib.libdeflate_free_compressor.argtypes = [ptr]
    lib.libdeflate_free_compressor.restype = None
    lib.libdeflate_deflate_compress_bound.argtypes = [ptr, size]
    lib.libdeflate_deflate_compress_bound.restype = size
    lib.libdeflate_deflate_compress.argtypes = [ptr, ptr, size, ptr, size]
    lib.libdeflate_deflate_compress.restype = size
    return lib


def deflate12(lib, data):
    compressor = lib.libdeflate_alloc_compressor(12)
    if not compressor:
        raise MemoryError("libdeflate compressor allocation failed")
    try:
        bound = lib.libdeflate_deflate_compress_bound(compressor, len(data))
        buffer = ctypes.create_string_buffer(bound)
        size = lib.libdeflate_deflate_compress(compressor, data, len(data), buffer, bound)
        if not size:
            raise RuntimeError("libdeflate compression failed")
        return buffer[:size]
    finally:
        lib.libdeflate_free_compressor(compressor)


def compressible_resource(name):
    # Only known byte-read assets. Keep games, images and bytecode stored.
    if name.startswith("resources/rawfile/content/"):
        return name.endswith((".md", ".json"))
    if name.startswith("resources/rawfile/termreport/"):
        return name.endswith((".css", ".js", ".json"))
    if name.startswith("resources/rawfile/NOTICE/"):
        return name.endswith((".txt", ".md", "/LICENSE"))
    if name.startswith("resources/rawfile/composeResources/com.hrm.latex.fonts.katex.resources/font/"):
        return name.endswith(".ttf")
    return name in (
        "resources/rawfile/rive/pidai_cat.riv",
        "resources/rawfile/rive/pidai_sleepy.riv",
        "resources/rawfile/rive/pidai_whale.riv",
    )


class SingleBlock:
    """Adapt one complete raw DEFLATE stream to zipfile's compressor interface."""
    def __init__(self, block):
        self.block = block

    def compress(self, _data):
        return self.block

    def flush(self):
        return b""


def write_entry(output, info, data, lib, rawfiles):
    name = info.filename
    stored = info.compress_type == zipfile.ZIP_STORED
    native = not stored and name.startswith("libs/arm64-v8a/") and name.endswith(".so")
    resource = rawfiles and stored and compressible_resource(name)
    if not resource and not (native and lib is not None):
        output.writestr(info, data, compresslevel=9)
        return

    encoder = zlib.compressobj(9, zlib.DEFLATED, -15)
    block = encoder.compress(data) + encoder.flush()
    if lib is not None:
        block = min(block, deflate12(lib, data), key=len)
    if stored and len(block) >= len(data):
        output.writestr(info, data)
        return

    info.compress_type = zipfile.ZIP_DEFLATED
    # CPython exposes no public API for precompressed data. Only replace this
    # entry's compressor. zipfile still computes CRC, sizes and both ZIP headers.
    with output.open(info, "w") as entry:
        if not hasattr(entry, "_compressor"):
            raise RuntimeError("unsupported zipfile writer, use DZHZ_HAP_COMPRESSOR=zlib without rawfiles")
        entry._compressor = SingleBlock(block)
        entry.write(data)


def repack(path, compressor="auto", rawfiles=False):
    lib = None
    if compressor != "zlib":
        try:
            lib = load_libdeflate()
        except (OSError, AttributeError):
            if compressor == "libdeflate":
                raise
            print("libdeflate unavailable, using zlib 9")
    backend = "libdeflate 12" if lib else "zlib 9"
    before = path.stat().st_size
    with tempfile.TemporaryDirectory(dir=path.parent) as work:
        tmp = Path(work) / path.name
        with zipfile.ZipFile(path) as source, zipfile.ZipFile(tmp, "w") as output:
            output.comment = source.comment
            for item in source.infolist():
                if item.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED):
                    raise ValueError(f"unsupported ZIP method for {item.filename}")
                entry = copy.copy(item)
                entry.date_time = (1980, 1, 1, 0, 0, 0)
                write_entry(output, entry, source.read(item), lib, rawfiles)
        with zipfile.ZipFile(tmp) as archive:
            bad = archive.testzip()
            if bad is not None:
                raise ValueError(f"repacked entry failed CRC check: {bad}")
        tmp.replace(path)
    print(f"HAP compression: {backend}, rawfiles={rawfiles}, {before} -> {path.stat().st_size} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("hap", type=Path)
    parser.add_argument("--compressor", choices=("auto", "libdeflate", "zlib"), default="auto")
    parser.add_argument("--rawfiles", choices=("true", "false"), default="false")
    args = parser.parse_args()
    repack(args.hap, args.compressor, args.rawfiles == "true")
