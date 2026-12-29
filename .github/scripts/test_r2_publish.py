import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import r2_publish as r2


def release(number, code=120):
    version = f"6.7.0-dev.{number}"
    return {
        "draft": False, "prerelease": True, "name": f"Dev-{version}",
        "tag_name": f"v{version}", "body": f"<!-- versionCode: {code} -->",
        "created_at": f"2026-12-27T12:00:{number:02d}Z",
        "published_at": "2026-12-27T12:00:00Z",
        "assets": [{
            "state": "uploaded", "digest": "sha256:" + "a" * 64, "size": 1234,
            "browser_download_url": (
                f"https://github.com/xjtu-dzhz/dzhz/releases/download/v{version}/xjtu-toolbox-dev-{version}.apk"
            ),
        }],
    }


class DevManifestTest(unittest.TestCase):
    def test_rerun_does_not_roll_back_manifest(self):
        releases = [release(9), release(10), release(11, code=119)]
        latest = r2.dev_manifest(releases, releases[0]["tag_name"])
        self.assertEqual(latest["versionName"], "6.7.0-dev.10")
        self.assertEqual(latest["versionCode"], 120)
        self.assertEqual(latest["apkUrl"], releases[1]["assets"][0]["browser_download_url"])

    def test_rejects_wrong_package_and_incomplete_releases(self):
        for change in ({"digest": None}, {"state": "new"}, {"browser_download_url": "https://example.org/app.apk"}):
            current = release(10)
            current["assets"][0].update(change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                r2.dev_manifest([current, release(9)], current["tag_name"])

    def test_pruning_protects_manifest_even_after_three_incomplete_builds(self):
        selected = release(10)
        incomplete = [dict(release(n), assets=[]) for n in (11, 12, 13)]
        releases = incomplete + [selected, release(9), dict(release(8), tag_name="legacy-dev-transition")]
        manifest = r2.dev_manifest(releases, selected["tag_name"])
        self.assertEqual(r2.old_dev_tags(releases, "v" + manifest["versionName"]),
                         ["v6.7.0-dev.11", "v6.7.0-dev.9"])

    def test_publishes_only_dev_json_and_checks_readback(self):
        current = release(10)
        client = Mock()
        client.get_object.side_effect = lambda **kw: {"Body": io.BytesIO(client.put_object.call_args.kwargs["Body"])}
        with tempfile.TemporaryDirectory() as folder, \
                patch.dict("os.environ", {"GITHUB_OUTPUT": str(Path(folder) / "out")}), \
                patch.object(r2, "require_r2_config", return_value={"R2_BUCKET": "test"}), \
                patch.object(r2, "build_client", return_value=client), \
                patch("sys.argv", ["r2_publish.py", "dev", "--tag", current["tag_name"]]), \
                patch("sys.stdin", io.StringIO(json.dumps([current, release(9), release(8), release(7)]))):
            self.assertEqual(r2.main(), 0)
            self.assertEqual((Path(folder) / "out").read_text().strip(), "prune_tags=v6.7.0-dev.7")
        client.upload_file.assert_not_called()
        client.put_object.assert_called_once()
        client.get_object.assert_called_once_with(Bucket="test", Key="dev.json")
        sent = client.put_object.call_args.kwargs
        self.assertEqual(sent["Key"], "dev.json")
        self.assertEqual(sent["CacheControl"], "no-cache")
        manifest = json.loads(sent["Body"])
        self.assertEqual(manifest["channel"], "dev")
        self.assertEqual(manifest["sha256"], "a" * 64)


if __name__ == "__main__":
    unittest.main()
