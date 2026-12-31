#!/usr/bin/env python3
"""Unit tests for tools/plugin_release_manifest.py."""

from __future__ import annotations

import hashlib
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import plugin_release_manifest as prm  # noqa: E402


def _create_plugin_zip(
    path: Path,
    manifest: dict,
    *,
    signature: bytes | None = b"MEUCIQFakeSignatureBytes==",
) -> str:
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("dzhz.plugin.json", json.dumps(manifest, ensure_ascii=False))
        if signature is not None:
            zf.writestr("dzhz.plugin.sig", signature)
        zf.writestr("payload.bin", b"plugin-data")
    return hashlib.sha256(path.read_bytes()).hexdigest()


def _base_manifest(**overrides) -> dict:
    doc = {
        "manifestVersion": 1,
        "id": "top.dzhz.plugin.pomodoro",
        "name": "Pomodoro",
        "summary": "Focus timer",
        "version": "1.2.0",
        "versionCode": 120,
        "minAppVersionCode": 110,
        "author": {"name": "Alice", "url": "https://github.com/alice"},
        "projectUrl": "https://github.com/alice/pomodoro",
        "pubkey": "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEFakeKey==",
        "requiredCapabilities": ["ui.render"],
        "optionalCapabilities": ["timer.background"],
        "tags": ["study"],
    }
    doc.update(overrides)
    return doc


class PluginReleaseManifestTest(unittest.TestCase):
    def test_multi_artifact_generates_manifest_and_sha256sums(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            dex_zip = tmp_dir / "pomodoro-dex.zip"
            js_zip = tmp_dir / "pomodoro-js.zip"
            dex_sha = _create_plugin_zip(dex_zip, _base_manifest(type="dex"))
            js_sha = _create_plugin_zip(js_zip, _base_manifest(type="js-v1", minHostVersionCode=120))

            notes_file = tmp_dir / "notes.md"
            notes_file.write_text("Bug fixes and JS support", encoding="utf-8")
            out_json = tmp_dir / "dzhz.plugin-release.json"
            out_sums = tmp_dir / "SHA256SUMS"

            rc = prm.main(
                [
                    "--artifact",
                    f"dex={dex_zip}",
                    "--artifact",
                    f"harmonyos=js={js_zip}",
                    "--base-url",
                    "https://github.com/alice/pomodoro/releases/download/v1.2.0/",
                    "--channel",
                    "stable",
                    "--notes-file",
                    str(notes_file),
                    "--notes-url",
                    "https://github.com/alice/pomodoro/releases/tag/v1.2.0",
                    "--out",
                    str(out_json),
                    "--sha256sums",
                    str(out_sums),
                ]
            )
            self.assertEqual(rc, 0)

            doc = json.loads(out_json.read_text(encoding="utf-8"))
            self.assertEqual(doc["schema"], 1)
            self.assertEqual(doc["id"], "top.dzhz.plugin.pomodoro")
            self.assertEqual(doc["version"], "1.2.0")
            self.assertEqual(doc["versionCode"], 120)
            self.assertEqual(doc["channel"], "stable")
            self.assertEqual(doc["type"], "dex")
            self.assertEqual(doc["author"], "Alice")
            self.assertEqual(doc["authorUrl"], "https://github.com/alice")
            self.assertEqual(doc["notes"], "Bug fixes and JS support")
            self.assertEqual(doc["download"], "https://github.com/alice/pomodoro/releases/download/v1.2.0/pomodoro-dex.zip")
            self.assertEqual(doc["sha256"], dex_sha)
            self.assertEqual(doc["size"], dex_zip.stat().st_size)

            self.assertEqual(len(doc["artifacts"]), 2)
            dex_art, js_art = doc["artifacts"]
            self.assertEqual(dex_art["platform"], "android")
            self.assertEqual(dex_art["runtime"], "dex")
            self.assertEqual(dex_art["sha256"], dex_sha)
            self.assertEqual(js_art["platform"], "harmonyos")
            self.assertEqual(js_art["runtime"], "js-v1")
            self.assertEqual(js_art["minHostVersionCode"], 120)
            self.assertEqual(js_art["sha256"], js_sha)

            sums_lines = out_sums.read_text(encoding="utf-8").splitlines()
            self.assertEqual(
                sums_lines,
                [
                    f"{dex_sha}  pomodoro-dex.zip",
                    f"{js_sha}  pomodoro-js.zip",
                ],
            )

    def test_js_only_omits_legacy_top_level_download(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            js_zip = tmp_dir / "pomodoro-js-v1.zip"
            js_sha = _create_plugin_zip(js_zip, _base_manifest(type="js-v1"))

            doc, checksums = prm.build_release_manifest(
                specs=[prm.parse_artifact_spec(f"js-v1={js_zip}")],
                base_url="https://example.com/releases/v1.2.0",
                channel="beta",
                notes="Beta JS build",
            )
            self.assertEqual(doc["type"], "js-v1")
            self.assertEqual(doc["channel"], "beta")
            self.assertNotIn("download", doc)
            self.assertNotIn("sha256", doc)
            self.assertEqual(len(doc["artifacts"]), 1)
            self.assertEqual(doc["artifacts"][0]["platform"], "all")
            self.assertEqual(doc["artifacts"][0]["sha256"], js_sha)
            self.assertEqual(checksums, [(js_sha, "pomodoro-js-v1.zip")])

    def test_rejects_missing_or_empty_signature(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            missing_sig = tmp_dir / "missing.zip"
            empty_sig = tmp_dir / "empty.zip"
            _create_plugin_zip(missing_sig, _base_manifest(), signature=None)
            _create_plugin_zip(empty_sig, _base_manifest(), signature=b"   \n")

            with self.assertRaises(prm.ManifestError):
                prm.build_release_manifest(
                    [prm.parse_artifact_spec(f"dex={missing_sig}")],
                    base_url="https://example.com/releases",
                )
            with self.assertRaises(prm.ManifestError):
                prm.build_release_manifest(
                    [prm.parse_artifact_spec(f"dex={empty_sig}")],
                    base_url="https://example.com/releases",
                )

    def test_rejects_mismatched_identity_fields(self) -> None:
        cases = [
            ("id", {"id": "top.dzhz.plugin.other"}),
            ("version", {"version": "1.2.1"}),
            ("versionCode", {"versionCode": 121}),
            ("pubkey", {"pubkey": "DIFFERENT_KEY=="}),
        ]
        for field, override in cases:
            with self.subTest(field=field):
                with tempfile.TemporaryDirectory() as tmp:
                    tmp_dir = Path(tmp)
                    dex_zip = tmp_dir / "a-dex.zip"
                    js_zip = tmp_dir / "b-js.zip"
                    _create_plugin_zip(dex_zip, _base_manifest())
                    _create_plugin_zip(js_zip, _base_manifest(**override))
                    with self.assertRaises(prm.ManifestError) as ctx:
                        prm.build_release_manifest(
                            [
                                prm.parse_artifact_spec(f"dex={dex_zip}"),
                                prm.parse_artifact_spec(f"js-v1={js_zip}"),
                            ],
                            base_url="https://example.com/releases",
                        )
                    self.assertIn(field, str(ctx.exception))

    def test_rejects_non_https_base_url(self) -> None:
        unsafe_urls = [
            "http://example.com/releases",
            "https://localhost/releases",
            "https://127.0.0.1/releases",
            "https://127.0.0.0x1/releases",
            "https://0177.0.0.1/releases",
            "https://127.1/releases",
            "https://2130706433/releases",
            "https://169.254.169.254/releases",
            "https://10.0.0.1/releases",
            "https://172.16.0.1/releases",
            "https://192.168.1.1/releases",
            "https://100.64.0.1/releases",
            "https://[::1]/releases",
            "https://[::ffff:127.0.0.1]/releases",
            "https://user:pass@example.com/releases",
            "https://example.com:8443/releases",
        ]
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            dex_zip = tmp_dir / "a-dex.zip"
            _create_plugin_zip(dex_zip, _base_manifest())
            for bad in unsafe_urls:
                with self.subTest(base_url=bad):
                    with self.assertRaises(prm.ManifestError):
                        prm.build_release_manifest(
                            [prm.parse_artifact_spec(f"dex={dex_zip}")],
                            base_url=bad,
                        )
                with self.subTest(notes_url=bad):
                    with self.assertRaises(prm.ManifestError):
                        prm.build_release_manifest(
                            [prm.parse_artifact_spec(f"dex={dex_zip}")],
                            base_url="https://example.com/releases",
                            notes_url=bad,
                        )

    def test_rejects_duplicate_artifact_filenames(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            dir_a = tmp_dir / "a"
            dir_b = tmp_dir / "b"
            dir_a.mkdir()
            dir_b.mkdir()
            zip_a = dir_a / "plugin.zip"
            zip_b = dir_b / "plugin.zip"
            _create_plugin_zip(zip_a, _base_manifest())
            _create_plugin_zip(zip_b, _base_manifest())
            with self.assertRaises(prm.ManifestError):
                prm.build_release_manifest(
                    [
                        prm.parse_artifact_spec(f"dex={zip_a}"),
                        prm.parse_artifact_spec(f"js-v1={zip_b}"),
                    ],
                    base_url="https://example.com/releases",
                )


if __name__ == "__main__":
    unittest.main()
