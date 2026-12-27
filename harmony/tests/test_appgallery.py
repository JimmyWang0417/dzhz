"""Offline AppGallery checks. No SDK, real passwords or network calls."""
import hashlib
import io
import json
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "harmony/tools"))
import app_pack
import appgallery
import sign_appgallery


class AppPackTest(unittest.TestCase):
    def archive(self, *, bundle=app_pack.BUNDLE, debug=False, target=app_pack.BUNDLE):
        stream = io.BytesIO()
        summary = {"bundleName": bundle, "version": {"name": "6.7.0", "code": 120}}
        meta = {"app": {"bundleName": bundle, "versionName": "6.7.0", "versionCode": 120,
                        "buildMode": "release", "debug": debug},
                "module": {"name": "entry", "deviceTypes": ["phone"]}}
        with zipfile.ZipFile(stream, "w") as hap:
            hap.writestr("module.json", json.dumps(meta))
            hap.writestr("pack.info", json.dumps({"summary": {"app": summary},
                                                "packages": [{"name": "entry-default"}]}))
            shortcuts = {"shortcuts": [{"wants": [{"bundleName": target}]}]}
            hap.writestr("resources/base/profile/shortcuts_config.json", json.dumps(shortcuts))
        return zipfile.ZipFile(stream)

    def test_bundle_and_versions(self):
        with self.archive() as package:
            self.assertEqual(app_pack.inspect_hap(package, "6.7.0", "120")["bundleName"],
                             "com.xjtu.toolbox.hm")
            for version, code in (("6.6.6", 120), ("6.7.0", 109)):
                with self.assertRaises(ValueError):
                    app_pack.inspect_hap(package, version, code)
        for changes in ({"debug": True}, {"bundle": "another.app"}, {"target": "another.app"}):
            with self.archive(**changes) as package, self.assertRaises(ValueError):
                app_pack.inspect_hap(package)

    def test_release_profile_rejects_wrong_distribution_and_identity(self):
        bundle = {"bundle-name": app_pack.BUNDLE, "app-identifier": sign_appgallery.APP_ID,
                  "distribution-certificate": "dummy"}
        content = {"type": "release", "app-distribution-type": "app_gallery", "bundle-info": bundle,
                   "validity": {"not-before": 1, "not-after": 5000000000}}
        with patch.object(sign_appgallery, "certificate_hashes", return_value={sign_appgallery.CERT_SHA256}):
            sign_appgallery.verify_profile({"verifiedPassed": True, "content": content})
            for changes in ({"type": "debug"}, {"app-distribution-type": "enterprise"},
                            {"bundle-info": dict(bundle, **{"app-identifier": "123"})},
                            {"validity": {"not-before": 1, "not-after": 2}}):
                with self.assertRaises(ValueError):
                    sign_appgallery.verify_profile({"verifiedPassed": True, "content": content | changes})


class PublishTest(unittest.TestCase):
    def setUp(self):
        self.client = object.__new__(appgallery.Gallery)
        self.client.auth = "Bearer not-for-storage"

    @patch("appgallery.token", return_value="offline")
    @patch("appgallery.request")
    def test_wrong_repo_ref_event_or_tag_cannot_submit(self, send, _token):
        env = {"GITHUB_REPOSITORY": "xjtu-dzhz/dzhz", "GITHUB_EVENT_NAME": "push",
               "GITHUB_REF": "refs/heads/main", "RELEASE_TAG": "v6.7.0", "HUAWEI_SERVICE_B64": "e30="}
        for change in ({"GITHUB_REPOSITORY": "fork/dzhz"}, {"GITHUB_REF": "refs/tags/main"},
                       {"GITHUB_REF": "refs/heads/ci/harmony-appgallery"},
                       {"GITHUB_EVENT_NAME": "pull_request"}, {"RELEASE_TAG": "v6.7.1"}):
            with patch.dict(os.environ, env | change), patch.object(sys, "argv", [
                    "appgallery.py", "--signed", "release.app", "--version", "6.7.0", "--code", "120"]):
                with self.assertRaisesRegex(appgallery.PublishError, "upstream main"):
                    appgallery.main()
        send.assert_not_called()

    @patch("appgallery.token", return_value="offline")
    @patch("appgallery.request", return_value=b'{"ret":{"code":0},"appInfo":{"releaseState":0}}')
    def test_check_is_one_read_only_request(self, send, _token):
        with patch.dict(os.environ, {"HUAWEI_SERVICE_B64": "e30="}), patch("builtins.print"), \
                patch.object(sys, "argv", ["appgallery.py", "--check"]):
            appgallery.main()
        send.assert_called_once()
        self.assertEqual(send.call_args.args[2], "GET")
        self.assertIn("appId=" + sign_appgallery.APP_ID, send.call_args.args[1])

    @patch("appgallery.request")
    def test_obs_upload_does_not_forward_account_token(self, send):
        host = "files.example.com"
        digest = hashlib.sha256(b"app").hexdigest()
        result = {"ret": {"code": 0}, "urlInfo": {"url": "https://" + host + "/file",
                  "headers": {"Host": host, "Authorization": "object-only",
                              "x-amz-content-sha256": digest}, "method": "PUT", "objectId": "key"}}
        send.side_effect = [json.dumps(result), b"", '{"ret":{"code":0},"packageId":"10"}']
        with tempfile.TemporaryDirectory() as tmp:
            package = Path(tmp) / "release.app"
            package.write_bytes(b"app")
            self.assertEqual(self.client.upload(package), "10")
        first, storage, last = [call.args for call in send.call_args_list]
        self.assertIn("sha256=" + digest, first[1])
        self.assertEqual(storage[0], host)
        self.assertEqual(storage[3]["authorization"], "object-only")
        self.assertNotIn(self.client.auth, str(storage))
        self.assertEqual(last[2], "PUT")
        self.assertEqual(json.loads(last[4])["objectId"], "key")

    def test_no_upload_when_another_review_or_draft_exists(self):
        self.client.upload = Mock()
        for info in ({"releaseState": 4}, {"releaseState": 7, "versionCode": 100},
                     {"releaseState": 0, "onShelfVersionCode": 121}):
            self.client.info = Mock(return_value={"appInfo": info})
            with self.assertRaises(appgallery.PublishError):
                self.client.publish(None, "6.7.0", "120", "notes")
        self.client.upload.assert_not_called()

    @patch("appgallery.time.sleep")
    def test_poll_first_then_submit_exact_version_once(self, sleep):
        self.client.info = Mock(side_effect=[{"appInfo": {"releaseState": 0, "onShelfVersionCode": 119}},
                                             {"appInfo": {"releaseState": 7, "versionCode": 120}}])
        self.client.upload = Mock(return_value="pkg")
        self.client.api = Mock(side_effect=[
            {"pkgStateList": [{"pkgId": "pkg", "successStatus": status}]} for status in (1, 0)
        ] + [{"packageInfo": {"packageId": "pkg", "versionName": "6.7.0", "versionCode": 120}}, {}, {}])
        with patch("builtins.print"):
            self.client.publish(None, "6.7.0", "120", "notes")
        self.assertEqual(sleep.call_args_list[0].args, (120,))
        self.assertEqual([c.args[0] for c in self.client.api.call_args_list],
                         ["v3/package/compile/status"] * 2 + ["v2/app-package-info",
                                                             "v3/app-language-info", "v3/app-submit"])

    @patch("appgallery.time.sleep")
    def test_stop_on_failed_processing_or_wrong_version(self, _sleep):
        for response in ([{"pkgStateList": [{"pkgId": "pkg", "successStatus": 2}]}],
                         [{"pkgStateList": [{"pkgId": "pkg", "successStatus": 0}]},
                          {"packageInfo": {"packageId": "pkg", "versionName": "6.7.0", "versionCode": 1}}]):
            self.client.api = Mock(side_effect=response)
            with self.assertRaises(appgallery.PublishError):
                self.client.wait_for_package("pkg", "6.7.0", "120")

    @patch("appgallery.request", return_value=b'{"ret":{"code":42,"msg":"private payload"}}')
    def test_server_message_is_not_logged(self, _send):
        with self.assertRaisesRegex(appgallery.PublishError, "^v3/app-info: Huawei error 42$"):
            self.client.info()

    def test_secrets_scoped_to_main_environment(self):
        ci = (ROOT / ".github/workflows/harmonyos.yml").read_text(encoding="utf-8")
        release = (ROOT / ".github/workflows/build.yml").read_text(encoding="utf-8")
        gallery = release.split("\n  harmony-appgallery:\n")[1].split("\n  desktop-linux:")[0]
        self.assertIn("environment: harmony-appgallery", gallery)
        self.assertIn("github.repository == 'xjtu-dzhz/dzhz'", gallery)
        self.assertIn("github.ref == 'refs/heads/main'", gallery)
        self.assertNotIn("upload-artifact", gallery)
        self.assertNotIn("contents: write", gallery)
        for key in ("HARMONY_P12_B64", "HARMONY_KEY_PASSWORD", "HARMONY_CER_B64",
                    "HARMONY_P7B_B64", "HUAWEI_SERVICE_B64"):
            self.assertNotIn(key, ci)
            self.assertIn("secrets." + key, gallery)
            self.assertEqual(release.count("secrets." + key), 1)


if __name__ == "__main__":
    unittest.main()
