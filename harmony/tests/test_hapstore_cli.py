"""Offline unit and CI guardrail tests for HAP Store CLI and publishing pipeline."""

from __future__ import annotations

import contextlib
import hashlib
import http.client
import io
import json
import os
from pathlib import Path
import re
import sys
import tempfile
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT / "harmony" / "tools"
if str(TOOLS) not in sys.path:
    sys.path.insert(0, str(TOOLS))

import hapstore_cli  # noqa: E402
import hapstore_publish  # noqa: E402

VALID_KEY = "hso_" + "a" * 64
CHANGELOG = ROOT / "shared" / "model" / "src" / "commonMain" / "resources" / "content" / "changelog.json"
WORKFLOW = ROOT / ".github" / "workflows" / "harmonyos.yml"


class _FakeResponse:
    def __init__(self, status: int, body: bytes = b"") -> None:
        self.status = status
        self._body = body

    def read(self, size: int = -1) -> bytes:
        return self._body if size < 0 else self._body[:size]


class _FakeHTTPSConnection:
    """In-memory mock replacement for http.client.HTTPSConnection."""

    def __init__(self, host: str, timeout: int, response: _FakeResponse, log: list[dict]) -> None:
        self.host = host
        self.timeout = timeout
        self._response = response
        self._log = log
        self._entry: dict = {"host": host, "timeout": timeout, "body": bytearray(), "closed": False}
        self._log.append(self._entry)

    def request(self, method: str, url: str, headers: dict | None = None) -> None:
        self._entry["method"] = method
        self._entry["url"] = url
        self._entry["headers"] = dict(headers or {})

    def send(self, data: bytes) -> None:
        self._entry["body"].extend(data)

    def getresponse(self) -> _FakeResponse:
        return self._response

    def close(self) -> None:
        self._entry["closed"] = True


def _make_connection_factory(responses: list[_FakeResponse], log: list[dict]):
    iterator = iter(responses)

    def factory(host: str, timeout: int = 660) -> _FakeHTTPSConnection:
        return _FakeHTTPSConnection(host, timeout, next(iterator), log)

    return factory


class HapStoreCliTest(unittest.TestCase):
    def test_read_key_accepts_valid_key_and_rejects_invalid(self) -> None:
        with mock.patch.dict(os.environ, {"HAPSTORE_API_KEY": f"  {VALID_KEY}\n"}, clear=False):
            self.assertEqual(hapstore_cli.read_key(), VALID_KEY)

        fake_stdin = mock.Mock()
        fake_stdin.isatty.return_value = False
        with mock.patch.dict(os.environ, {"HAPSTORE_API_KEY": ""}, clear=False), mock.patch.object(
            sys, "stdin", fake_stdin
        ):
            with self.assertRaises(ValueError):
                hapstore_cli.read_key()

        for bad_key in (
            "hso_" + "A" * 64,
            "hso_" + "a" * 63,
            "hso_" + "a" * 65,
            "abc_" + "a" * 64,
            "not-a-key",
        ):
            with self.subTest(bad_key=bad_key), mock.patch.dict(
                os.environ, {"HAPSTORE_API_KEY": bad_key}, clear=False
            ):
                with self.assertRaises(ValueError) as ctx:
                    hapstore_cli.read_key()
                self.assertNotIn(bad_key, str(ctx.exception))

    def test_login_success_and_auth_failures(self) -> None:
        calls: list[dict] = []
        stdout = io.StringIO()
        with mock.patch.dict(os.environ, {"HAPSTORE_API_KEY": VALID_KEY}, clear=False), mock.patch.object(
            http.client,
            "HTTPSConnection",
            side_effect=_make_connection_factory([_FakeResponse(204)], calls),
        ), contextlib.redirect_stdout(stdout):
            rc = hapstore_cli.main(["login"])

        self.assertEqual(rc, 0)
        self.assertEqual(json.loads(stdout.getvalue())["status"], "success")
        self.assertEqual(len(calls), 1)
        self.assertEqual(calls[0]["host"], "www.sydxky.cn")
        self.assertEqual(calls[0]["method"], "HEAD")
        self.assertEqual(calls[0]["url"], "/api-open/upload_hap.php")
        self.assertEqual(calls[0]["headers"]["Authorization"], f"Bearer {VALID_KEY}")
        self.assertEqual(calls[0]["headers"]["User-Agent"], "HAP-Store-CLI/1.0")
        self.assertTrue(calls[0]["closed"])
        self.assertNotIn(VALID_KEY, stdout.getvalue())

        for status in (401, 403):
            calls = []
            stderr = io.StringIO()
            with self.subTest(status=status), mock.patch.dict(
                os.environ, {"HAPSTORE_API_KEY": VALID_KEY}, clear=False
            ), mock.patch.object(
                http.client,
                "HTTPSConnection",
                side_effect=_make_connection_factory([_FakeResponse(status)], calls),
            ), contextlib.redirect_stderr(stderr):
                rc = hapstore_cli.main(["login"])
            self.assertEqual(rc, 1)
            self.assertIn(f"HTTP {status}", stderr.getvalue())
            self.assertNotIn(VALID_KEY, stderr.getvalue())

    def test_update_streams_multipart_and_handles_errors(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            pkg = Path(tmp) / "app.hap"
            pkg_bytes = b"PK\x03\x04dummy-hap-payload"
            pkg.write_bytes(pkg_bytes)
            notes = Path(tmp) / "notes.md"
            notes.write_text("\ufeff## 更新\n- 优化包体积\n", encoding="utf-8")

            calls: list[dict] = []
            stdout = io.StringIO()
            resp_body = json.dumps(
                {"status": "success", "id": 123, "submission_status": 0, "edit_url": "https://www.sydxky.cn/edit/123"}
            ).encode("utf-8")
            with mock.patch.dict(os.environ, {"HAPSTORE_API_KEY": VALID_KEY}, clear=False), mock.patch.object(
                http.client,
                "HTTPSConnection",
                side_effect=_make_connection_factory([_FakeResponse(200, resp_body)], calls),
            ), contextlib.redirect_stdout(stdout):
                rc = hapstore_cli.main(["update", str(pkg), "--id", "123", "--notes-file", str(notes)])

            self.assertEqual(rc, 0)
            self.assertEqual(json.loads(stdout.getvalue())["id"], 123)
            entry = calls[0]
            self.assertEqual(entry["method"], "POST")
            self.assertEqual(entry["url"], "/api-open/upload_hap.php")
            body = bytes(entry["body"])
            self.assertEqual(int(entry["headers"]["Content-Length"]), len(body))
            self.assertIn(b'name="operation"\r\n\r\nupdate\r\n', body)
            self.assertIn(b'name="id"\r\n\r\n123\r\n', body)
            self.assertIn("## 更新\n- 优化包体积\n".encode("utf-8"), body)
            self.assertNotIn(b"\xef\xbb\xbf", body)
            self.assertIn(b'name="hap_file"; filename="package.hap"', body)
            self.assertIn(pkg_bytes, body)
            self.assertTrue(entry["closed"])

            for status, raw in (
                (404, json.dumps({"status": "error", "message": "not found"}).encode("utf-8")),
                (422, json.dumps({"status": "error", "message": "invalid hap"}).encode("utf-8")),
                (502, b"<html>Bad Gateway</html>"),
            ):
                stderr = io.StringIO()
                with self.subTest(status=status), mock.patch.dict(
                    os.environ, {"HAPSTORE_API_KEY": VALID_KEY}, clear=False
                ), mock.patch.object(
                    http.client,
                    "HTTPSConnection",
                    side_effect=_make_connection_factory([_FakeResponse(status, raw)], []),
                ), contextlib.redirect_stderr(stderr):
                    rc = hapstore_cli.main(["update", str(pkg), "--id", "123"])
                self.assertEqual(rc, 1)
                self.assertIn(f"HTTP {status}", stderr.getvalue())

    def test_submit_multipart_fields(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            pkg = Path(tmp) / "release.hsp"
            pkg_bytes = b"hsp-binary-content"
            pkg.write_bytes(pkg_bytes)
            desc = Path(tmp) / "desc.md"
            desc.write_text("# 岱宗盒子\n校园工具。", encoding="utf-8")
            notes = Path(tmp) / "notes.md"
            notes.write_text("- 首次提交", encoding="utf-8")

            calls: list[dict] = []
            stdout = io.StringIO()
            resp_body = json.dumps({"status": "success", "id": 77, "submission_status": 0}).encode("utf-8")
            with mock.patch.dict(os.environ, {"HAPSTORE_API_KEY": VALID_KEY}, clear=False), mock.patch.object(
                http.client,
                "HTTPSConnection",
                side_effect=_make_connection_factory([_FakeResponse(200, resp_body)], calls),
            ), contextlib.redirect_stdout(stdout):
                rc = hapstore_cli.main(
                    [
                        "submit",
                        str(pkg),
                        "--name",
                        "岱宗盒子",
                        "--description-file",
                        str(desc),
                        "--notes-file",
                        str(notes),
                        "--category",
                        "phone",
                        "--category",
                        "tablet",
                        "--developer",
                        "dzhz",
                        "--repo-url",
                        "https://github.com/xjtu-dzhz/dzhz",
                    ]
                )

            self.assertEqual(rc, 0)
            body = bytes(calls[0]["body"])
            self.assertEqual(int(calls[0]["headers"]["Content-Length"]), len(body))
            self.assertIn(b'name="operation"\r\n\r\nsubmit\r\n', body)
            self.assertIn("name=\"name\"\r\n\r\n岱宗盒子\r\n".encode("utf-8"), body)
            self.assertIn("name=\"description\"\r\n\r\n# 岱宗盒子\n校园工具。\r\n".encode("utf-8"), body)
            self.assertIn(b'name="categories"\r\n\r\nphone,tablet\r\n', body)
            self.assertIn(b'name="developer"\r\n\r\ndzhz\r\n', body)
            self.assertIn(b'name="repo_url"\r\n\r\nhttps://github.com/xjtu-dzhz/dzhz\r\n', body)
            self.assertIn(b'filename="package.hsp"', body)
            self.assertIn(pkg_bytes, body)

    def test_local_input_validations(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            bad_ext = Path(tmp) / "app.apk"
            bad_ext.write_bytes(b"apk")
            empty_hap = Path(tmp) / "empty.hap"
            empty_hap.write_bytes(b"")
            good_hap = Path(tmp) / "good.hap"
            good_hap.write_bytes(b"hap")
            too_long = Path(tmp) / "long.md"
            too_long.write_text("a" * 10001, encoding="utf-8")

            with mock.patch.dict(os.environ, {"HAPSTORE_API_KEY": VALID_KEY}, clear=False):
                with mock.patch.object(http.client, "HTTPSConnection", side_effect=AssertionError("no network")):
                    for argv in (
                        ["update", str(good_hap), "--id", "0"],
                        ["update", str(good_hap), "--id", "-1"],
                        ["update", str(good_hap), "--id", "1", "--notes-file", str(too_long)],
                    ):
                        stderr = io.StringIO()
                        with self.subTest(argv=argv), contextlib.redirect_stderr(stderr):
                            self.assertEqual(hapstore_cli.main(argv), 1)

                for path in (bad_ext, empty_hap):
                    stderr = io.StringIO()
                    with self.subTest(path=path.name), mock.patch.object(
                        http.client,
                        "HTTPSConnection",
                        side_effect=_make_connection_factory([_FakeResponse(204)], []),
                    ), contextlib.redirect_stderr(stderr):
                        self.assertEqual(hapstore_cli.main(["update", str(path), "--id", "1"]), 1)


class HapStorePublishTest(unittest.TestCase):
    def _create_fixture(self, tmp: str, content: bytes = b"PK\x03\x04fixture") -> dict[str, Path]:
        root = Path(tmp)
        pkg = root / "dzhz-arm64-v8a-unsigned.hap"
        pkg.write_bytes(content)
        digest = hashlib.sha256(content).hexdigest()
        checksums = root / "SHA256SUMS.sha256"
        checksums.write_text(f"{digest}  {pkg.name}\n", encoding="utf-8")
        marker = root / "verified.txt"
        marker.write_text('{"build_id": "abc"}\nHAP validation passed arm64-v8a\n', encoding="utf-8")
        source = root / "source.txt"
        source.write_text("source=repo@sha\nversionName=6.7.0\nversionCode=120\n", encoding="utf-8")
        return {
            "pkg": pkg,
            "checksums": checksums,
            "marker": marker,
            "source": source,
            "notes_out": root / "out" / "update-notes.md",
            "report_out": root / "out" / "report.json",
            "summary_out": root / "out" / "summary.md",
        }

    def test_ci_source_must_match_the_requested_build(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            fx = self._create_fixture(tmp)
            sha = "b" * 40
            metadata = (f"source=sample/project@{sha}\nabi=arm64-v8a\nsigning=unsigned\n"
                        "versionName=6.7.0\nversionCode=120\n")
            options = dict(
                mode="dry-run", operation="update", package=fx["pkg"], checksums=fx["checksums"],
                verified_marker=fx["marker"], version_properties=fx["source"], commit=sha,
                expected_repository="sample/project",
            )
            fx["source"].write_text(metadata, encoding="utf-8")
            self.assertFalse(hapstore_publish.run_publish(**options)["network_called"])
            for invalid in (
                metadata.replace("sample/project", "other/project"),
                metadata.replace(sha, "a" * 40),
                metadata.replace("arm64-v8a", "x86_64"),
                metadata.replace("unsigned", "signed"),
                metadata.replace("versionCode=120", ""),
                metadata + "source=other/project\n",
            ):
                fx["source"].write_text(invalid, encoding="utf-8")
                with self.assertRaises(ValueError):
                    hapstore_publish.run_publish(**options)

    def test_summary_includes_only_plain_hapstore_links_and_scalar_metadata(self) -> None:
        url = "https://www.sydxky.cn/edit/456"
        report = {"response": {"id": 456, "edit_url": url, "submission_status": 0}}
        self.assertIn(url, hapstore_publish.format_step_summary(report))
        for invalid in ("http://www.sydxky.cn/edit", "https://example.org/", url + "\n# extra", url + "](extra)"):
            report["response"] = {"edit_url": invalid, "id": "extra", "submission_status": ["extra"]}
            summary = hapstore_publish.format_step_summary(report)
            self.assertNotIn("编辑地址", summary)
            self.assertNotIn("extra", summary)

    def test_harmony_notes_exclude_other_platforms(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            history = Path(tmp) / "history.json"
            history.write_text(json.dumps([{"version": "1.0", "items": [["+", "Android"], ["+", "共享课表"]],
                                            "issues": ["桌面端", "鸿蒙桌面卡片"]}]), encoding="utf-8")
            notes = hapstore_publish.render_harmony_notes("1.0", history)
            self.assertIn("共享课表", notes)
            self.assertIn("鸿蒙桌面卡片", notes)
            self.assertNotIn("Android", notes)
            self.assertNotIn("桌面端", notes)

    def test_render_harmony_notes(self) -> None:
        notes_670 = hapstore_publish.render_harmony_notes(
            "6.7.0", CHANGELOG, version_code="120", commit="a7caa725deadbeef"
        )
        self.assertIn("## 岱宗盒子鸿蒙版 v6.7.0", notes_670)
        self.assertIn("### 更新内容", notes_670)
        self.assertIn("鸿蒙 ARM64 未签名安装包（versionCode: 120，commit: a7caa725）。", notes_670)
        self.assertNotIn("APK 已附在本 Release", notes_670)
        self.assertLessEqual(len(notes_670), 10000)

        notes_666 = hapstore_publish.render_harmony_notes("6.6.6", CHANGELOG)
        self.assertIn("### 已知问题", notes_666)
        self.assertNotIn("APK 已附在本 Release", notes_666)

        notes_missing = hapstore_publish.render_harmony_notes("99.99.99", CHANGELOG)
        self.assertIn("## 岱宗盒子鸿蒙版 v99.99.99", notes_missing)
        self.assertIn("本次更新见应用内「设置 → 关于 → 更新日志」。", notes_missing)

        with tempfile.TemporaryDirectory() as tmp:
            big_changelog = Path(tmp) / "changelog.json"
            big_changelog.write_text(
                json.dumps(
                    [{"version": "9.0.0", "items": [["🔧", "说明文字" * 40] for _ in range(120)]}],
                    ensure_ascii=False,
                ),
                encoding="utf-8",
            )
            truncated = hapstore_publish.render_harmony_notes("9.0.0", big_changelog, version_code="999")
            self.assertLessEqual(len(truncated), 10000)
            self.assertIn("完整更新日志请见应用内", truncated)
            self.assertIn("鸿蒙 ARM64 未签名安装包", truncated)

    def test_dry_run_without_credentials_and_with_credentials_never_calls_network(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            fx = self._create_fixture(tmp)
            env_clean = {"HAPSTORE_API_KEY": "", "HAPSTORE_APP_ID": ""}
            stdout = io.StringIO()
            with mock.patch.dict(os.environ, env_clean, clear=False), mock.patch.object(
                http.client,
                "HTTPSConnection",
                side_effect=AssertionError("network forbidden in dry-run"),
            ), contextlib.redirect_stdout(stdout):
                rc = hapstore_publish.main(
                    [
                        "--mode",
                        "dry-run",
                        "--operation",
                        "update",
                        "--package",
                        str(fx["pkg"]),
                        "--checksums",
                        str(fx["checksums"]),
                        "--verified-marker",
                        str(fx["marker"]),
                        "--version-properties",
                        str(fx["source"]),
                        "--changelog",
                        str(CHANGELOG),
                        "--commit",
                        "a7caa72500000000",
                        "--notes-out",
                        str(fx["notes_out"]),
                        "--report-out",
                        str(fx["report_out"]),
                        "--summary-out",
                        str(fx["summary_out"]),
                    ]
                )
            self.assertEqual(rc, 0)
            report = json.loads(stdout.getvalue())
            self.assertEqual(report["mode"], "dry-run")
            self.assertFalse(report["network_called"])
            self.assertTrue(report["checksum_verified"])
            self.assertTrue(report["verified_marker_checked"])
            self.assertFalse(report["ready_for_live_publish"])
            self.assertEqual(report["missing_for_live_publish"], ["HAPSTORE_APP_ID", "HAPSTORE_API_KEY"])
            self.assertEqual(report["version"], "6.7.0")
            self.assertEqual(report["version_code"], "120")
            self.assertTrue(fx["notes_out"].is_file())
            self.assertTrue(fx["report_out"].is_file())
            self.assertTrue(fx["summary_out"].is_file())

            env_ready = {"HAPSTORE_API_KEY": VALID_KEY, "HAPSTORE_APP_ID": "456"}
            stdout_ready = io.StringIO()
            stderr_ready = io.StringIO()
            fx["summary_out"].unlink()
            with mock.patch.dict(os.environ, env_ready, clear=False), mock.patch.object(
                http.client,
                "HTTPSConnection",
                side_effect=AssertionError("network forbidden in dry-run"),
            ), contextlib.redirect_stdout(stdout_ready), contextlib.redirect_stderr(stderr_ready):
                rc = hapstore_publish.main(
                    [
                        "--mode",
                        "dry-run",
                        "--operation",
                        "update",
                        "--package",
                        str(fx["pkg"]),
                        "--checksums",
                        str(fx["checksums"]),
                        "--verified-marker",
                        str(fx["marker"]),
                        "--version-properties",
                        str(fx["source"]),
                        "--changelog",
                        str(CHANGELOG),
                        "--notes-out",
                        str(fx["notes_out"]),
                        "--report-out",
                        str(fx["report_out"]),
                        "--summary-out",
                        str(fx["summary_out"]),
                    ]
                )
            self.assertEqual(rc, 0)
            report_ready = json.loads(stdout_ready.getvalue())
            self.assertTrue(report_ready["ready_for_live_publish"])
            self.assertEqual(report_ready["missing_for_live_publish"], [])
            self.assertFalse(report_ready["network_called"])
            for leaked_target in (
                stdout_ready.getvalue(),
                stderr_ready.getvalue(),
                fx["report_out"].read_text(encoding="utf-8"),
                fx["notes_out"].read_text(encoding="utf-8"),
                fx["summary_out"].read_text(encoding="utf-8"),
            ):
                self.assertNotIn(VALID_KEY, leaked_target)

    def test_dry_run_fail_closed_validations(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            fx = self._create_fixture(tmp)
            base_args = [
                "--mode",
                "dry-run",
                "--operation",
                "update",
                "--package",
                str(fx["pkg"]),
                "--checksums",
                str(fx["checksums"]),
                "--verified-marker",
                str(fx["marker"]),
            ]

            bad_sum = Path(tmp) / "bad.sha256"
            bad_sum.write_text(f"{'0' * 64}  {fx['pkg'].name}\n", encoding="utf-8")
            missing_sum = Path(tmp) / "missing.sha256"
            missing_sum.write_text(f"{'0' * 64}  other.hap\n", encoding="utf-8")
            bad_marker = Path(tmp) / "bad_verified.txt"
            bad_marker.write_text("failed\n", encoding="utf-8")

            for label, argv, env in (
                (
                    "checksum_mismatch",
                    ["--mode", "dry-run", "--package", str(fx["pkg"]), "--checksums", str(bad_sum)],
                    {"HAPSTORE_API_KEY": "", "HAPSTORE_APP_ID": ""},
                ),
                (
                    "checksum_missing_entry",
                    ["--mode", "dry-run", "--package", str(fx["pkg"]), "--checksums", str(missing_sum)],
                    {"HAPSTORE_API_KEY": "", "HAPSTORE_APP_ID": ""},
                ),
                (
                    "bad_marker",
                    ["--mode", "dry-run", "--package", str(fx["pkg"]), "--verified-marker", str(bad_marker)],
                    {"HAPSTORE_API_KEY": "", "HAPSTORE_APP_ID": ""},
                ),
                (
                    "malformed_api_key",
                    base_args,
                    {"HAPSTORE_API_KEY": "hso_badsecret123", "HAPSTORE_APP_ID": "456"},
                ),
                (
                    "app_id_zero",
                    base_args,
                    {"HAPSTORE_API_KEY": "", "HAPSTORE_APP_ID": "0"},
                ),
                (
                    "app_id_negative",
                    base_args,
                    {"HAPSTORE_API_KEY": "", "HAPSTORE_APP_ID": "-5"},
                ),
                (
                    "app_id_alpha",
                    base_args,
                    {"HAPSTORE_API_KEY": "", "HAPSTORE_APP_ID": "abc"},
                ),
            ):
                stdout = io.StringIO()
                stderr = io.StringIO()
                with self.subTest(case=label), mock.patch.dict(os.environ, env, clear=False), mock.patch.object(
                    http.client, "HTTPSConnection", side_effect=AssertionError("no network")
                ), contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                    rc = hapstore_publish.main(argv)
                self.assertEqual(rc, 1)
                self.assertNotIn("hso_badsecret123", stderr.getvalue())
                self.assertNotIn("hso_badsecret123", stdout.getvalue())

    def test_publish_mode_mocked_flow(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            fx = self._create_fixture(tmp)
            common_args = [
                "--mode",
                "publish",
                "--operation",
                "update",
                "--package",
                str(fx["pkg"]),
                "--checksums",
                str(fx["checksums"]),
                "--verified-marker",
                str(fx["marker"]),
                "--version-properties",
                str(fx["source"]),
                "--changelog",
                str(CHANGELOG),
                "--report-out",
                str(fx["report_out"]),
                "--summary-out",
                str(fx["summary_out"]),
            ]

            for missing_env in (
                {"HAPSTORE_API_KEY": "", "HAPSTORE_APP_ID": "456"},
                {"HAPSTORE_API_KEY": VALID_KEY, "HAPSTORE_APP_ID": ""},
            ):
                stderr = io.StringIO()
                with self.subTest(env=missing_env), mock.patch.dict(
                    os.environ, missing_env, clear=False
                ), mock.patch.object(
                    http.client, "HTTPSConnection", side_effect=AssertionError("no network")
                ), contextlib.redirect_stderr(stderr):
                    self.assertEqual(hapstore_publish.main(common_args), 1)

            calls: list[dict] = []
            stdout = io.StringIO()
            stderr = io.StringIO()
            responses = [
                _FakeResponse(204),
                _FakeResponse(
                    200,
                    json.dumps(
                        {
                            "status": "success",
                            "id": 456,
                            "submission_status": 0,
                            "edit_url": "https://www.sydxky.cn/edit/456",
                        }
                    ).encode("utf-8"),
                ),
            ]
            with mock.patch.dict(
                os.environ, {"HAPSTORE_API_KEY": VALID_KEY, "HAPSTORE_APP_ID": "456"}, clear=False
            ), mock.patch.object(
                http.client,
                "HTTPSConnection",
                side_effect=_make_connection_factory(responses, calls),
            ), contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                rc = hapstore_publish.main(common_args)
            self.assertEqual(rc, 0)
            self.assertEqual(len(calls), 2)
            self.assertEqual(calls[0]["method"], "HEAD")
            self.assertEqual(calls[1]["method"], "POST")
            report = json.loads(stdout.getvalue())
            self.assertTrue(report["network_called"])
            self.assertEqual(report["login_status"], "success")
            self.assertEqual(report["response"]["id"], 456)
            summary_text = fx["summary_out"].read_text(encoding="utf-8")
            self.assertIn("待审核", summary_text)
            for target in (
                stdout.getvalue(),
                stderr.getvalue(),
                fx["report_out"].read_text(encoding="utf-8"),
                summary_text,
            ):
                self.assertNotIn(VALID_KEY, target)

            calls_abort: list[dict] = []
            stderr_abort = io.StringIO()
            with mock.patch.dict(
                os.environ, {"HAPSTORE_API_KEY": VALID_KEY, "HAPSTORE_APP_ID": "456"}, clear=False
            ), mock.patch.object(
                http.client,
                "HTTPSConnection",
                side_effect=_make_connection_factory([_FakeResponse(401)], calls_abort),
            ), contextlib.redirect_stderr(stderr_abort):
                rc = hapstore_publish.main(common_args)
            self.assertEqual(rc, 1)
            self.assertEqual(len(calls_abort), 1)
            self.assertEqual(calls_abort[0]["method"], "HEAD")
            self.assertNotIn(VALID_KEY, stderr_abort.getvalue())


class HarmonyWorkflowGuardrailsTest(unittest.TestCase):
    def _extract_block(self, text: str, header_re: str, stop_re: str) -> str:
        match = re.search(header_re, text, re.M)
        self.assertIsNotNone(match, f"Missing block {header_re}")
        rest = text[match.end() :]
        stop = re.search(stop_re, rest, re.M)
        return rest[: stop.start()] if stop else rest

    def test_harmony_pr_branches_and_packaging_inputs(self) -> None:
        text = WORKFLOW.read_text(encoding="utf-8")
        pr = self._extract_block(text, r"^  pull_request:\n", r"^\w+:")
        branches = re.search(r"branches: \[([^]]+)\]", pr)
        self.assertIsNotNone(branches)
        self.assertTrue({"main", "dev", "feat/harmony-pr*"}.issubset(
            name.strip(" '\"") for name in branches.group(1).split(",")
        ))
        for dependency in ("app/src/main/assets/**", "core/**", "harmony/**"):
            self.assertIn(dependency, pr)
        self.assertNotIn("app/src/main/java/com/xjtu/toolbox/auth/MfaDialogHost.kt", pr)

    def test_workflow_opt_in_defaults_and_isolation(self) -> None:
        text = WORKFLOW.read_text(encoding="utf-8")
        dispatch_block = self._extract_block(text, r"^  workflow_dispatch:\n", r"^  \w+:")
        call_block = self._extract_block(text, r"^  workflow_call:\n", r"^  \w+:")
        for block_name, block in (("workflow_dispatch", dispatch_block), ("workflow_call", call_block)):
            with self.subTest(block=block_name):
                self.assertRegex(block, r"publish_hapstore:\n(?:      .*\n)*?        default: false\b")
                self.assertRegex(block, r"hapstore_dry_run:\n(?:      .*\n)*?        default: true\b")

        test_job = self._extract_block(text, r"^  test:\n", r"^  [\w-]+:\n")
        hap_job = self._extract_block(text, r"^  hap:\n", r"^  [\w-]+:\n")
        publish_job = self._extract_block(text, r"^  publish-hapstore:\n", r"^  [\w-]+:\n")

        self.assertIn("needs: hap", publish_job)
        self.assertIn("github.event_name != 'pull_request'", publish_job)
        self.assertIn("(github.event_name == 'workflow_dispatch' || github.event_name == 'push')", publish_job)
        self.assertNotIn("github.event_name == 'workflow_call'", publish_job)
        self.assertIn("inputs.publish_hapstore == true", publish_job)
        self.assertIn("inputs.hapstore_dry_run == false", publish_job)
        self.assertIn("github.repository == 'xjtu-dzhz/dzhz'", publish_job)
        self.assertIn("github.ref == 'refs/heads/main'", publish_job)
        self.assertIn("environment: harmony-hapstore", publish_job)
        self.assertIn("cancel-in-progress: false", publish_job)
        self.assertIn("!inputs.app_version && !inputs.publish_hapstore", text)
        self.assertIn("hapstore_ci.sh dry-run", hap_job)
        self.assertIn("hapstore_ci.sh publish", publish_job)
        self.assertIn('--expected-repository "$GITHUB_REPOSITORY" --commit "$GITHUB_SHA"',
                      (TOOLS / "hapstore_ci.sh").read_text(encoding="utf-8"))

        self.assertNotIn("HAPSTORE_API_KEY", test_job)
        self.assertNotIn("HAPSTORE_API_KEY", hap_job)
        self.assertIn("HAPSTORE_API_KEY: ${{ secrets.HAPSTORE_API_KEY }}", publish_job)
        self.assertIn("HAPSTORE_APP_ID: ${{ vars.HAPSTORE_APP_ID }}", publish_job)

        for match in re.finditer(r"        run: \|\n((?:          .*\n|\n)*)", publish_job):
            run_body = match.group(1)
            self.assertNotIn("${{", run_body)

        self.assertIn("permissions:\n  contents: read\n", text)
        self.assertNotIn("contents: write", text)

        uses_lines = re.findall(r"uses:\s*(\S+)", text)
        self.assertTrue(uses_lines)
        for action in uses_lines:
            self.assertRegex(action, r"@[0-9a-f]{40}$", f"Unpinned action: {action}")

    def test_release_provenance_waits_for_harmony_assets(self) -> None:
        text = (WORKFLOW.parent / "build.yml").read_text(encoding="utf-8")
        job = self._extract_block(text, r"^  release-provenance:\n", r"^  [\w-]+:\n")
        self.assertRegex(job, r"needs: \[[^\]]*harmony-release\]")
        self.assertIn("needs.harmony-release.result != 'success'", job)
        self.assertLess(job.index('sha256sum --strict --check "$file.sha256"'), job.index("LC_ALL=C sha256sum"))

    def test_no_hardcoded_hapstore_api_keys(self) -> None:
        key_re = re.compile(r"hso_[0-9a-f]{64}")
        targets = [WORKFLOW]
        targets.extend((ROOT / "harmony" / "tools").glob("*.py"))
        targets.extend((ROOT / "harmony" / "tests" / "policy").glob("*"))
        for path in targets:
            if path.is_file():
                self.assertIsNone(key_re.search(path.read_text(encoding="utf-8", errors="ignore")), str(path))


if __name__ == "__main__":
    unittest.main()
