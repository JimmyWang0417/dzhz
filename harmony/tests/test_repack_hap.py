from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import repack_hap


LIB = "libs/arm64-v8a/libkn.so"
RAW = "resources/rawfile/"


class RepackHapTest(unittest.TestCase):
    def test_repacking_normalizes_entry_times(self):
        outputs = []
        for year in (2020, 2026):
            with zipfile.ZipFile(self.path, "w") as archive:
                info = zipfile.ZipInfo("module.json", (year, 3, 4, 5, 6, 8))
                archive.writestr(info, b"{}")
            repack_hap.repack(self.path, compressor="zlib")
            outputs.append(self.path.read_bytes())
        self.assertEqual(*outputs)

    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.path = Path(work.name) / "unsigned.hap"
        self.resources = [
            RAW + "rive/pidai_cat.riv", RAW + "rive/pidai_sleepy.riv", RAW + "NOTICE/LICENSE", RAW + "content/campus-guide.md",
            RAW + "termreport/report.css", RAW + "composeResources/com.hrm.latex.fonts.katex.resources/font/a.ttf",
        ]
        with zipfile.ZipFile(self.path, "w") as archive:
            archive.comment = b"fixture"
            archive.writestr(LIB, b"ELF" * 8192, zipfile.ZIP_DEFLATED, compresslevel=1)
            for name in self.resources + [RAW + "games/merge/index.js", RAW + "rive/other.riv",
                                          RAW + "content/photo.png", RAW + "rive/pidai_cat.webp", RAW + "rive/pidai_sleepy.webp", "ets/modules.abc",
                                          "libs/arm64-v8a/libstored.so", "module.json"]:
                archive.writestr(name, name.encode() * 128)
            archive.writestr(RAW + "content/tiny.json", b"{}")
        with zipfile.ZipFile(self.path) as archive:
            self.entries = {n: archive.read(n) for n in archive.namelist()}

    def check_entries(self, compressed):
        with zipfile.ZipFile(self.path) as archive:
            self.assertEqual(archive.comment, b"fixture")
            self.assertEqual(archive.namelist(), list(self.entries))
            for info in archive.infolist():
                self.assertEqual(archive.read(info), self.entries[info.filename])
                method = zipfile.ZIP_DEFLATED if info.filename in compressed else zipfile.ZIP_STORED
                self.assertEqual(info.compress_type, method, info.filename)

    def test_native_round_trip(self):
        try:
            repack_hap.load_libdeflate()
        except (OSError, AttributeError):
            self.skipTest("libdeflate not installed")
        with patch.object(repack_hap, "deflate12", wraps=repack_hap.deflate12) as encode:
            repack_hap.repack(self.path)
            encode.assert_called_once()
        self.check_entries({LIB})

    def test_missing_library_falls_back_to_zlib(self):
        with patch.object(repack_hap, "load_libdeflate", side_effect=OSError):
            repack_hap.repack(self.path)
            self.check_entries({LIB})
            fallback = self.path.read_bytes()
            repack_hap.repack(self.path, "zlib")
            self.assertEqual(self.path.read_bytes(), fallback)
            with self.assertRaises(OSError):
                repack_hap.repack(self.path, "libdeflate")

    def test_resource_opt_in_only_compresses_smaller_allowlisted_files(self):
        repack_hap.repack(self.path, "zlib", rawfiles=True)
        self.check_entries({LIB, *self.resources})

    def test_corrupt_output_does_not_replace_input(self):
        original = self.path.read_bytes()
        with patch.object(repack_hap, "load_libdeflate", return_value=object()), \
                patch.object(repack_hap, "deflate12", return_value=bytes.fromhex("03 00")):
            with self.assertRaises(ValueError):
                repack_hap.repack(self.path)
        self.assertEqual(self.path.read_bytes(), original)
