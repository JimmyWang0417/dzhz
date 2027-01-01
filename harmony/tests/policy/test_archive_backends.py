"""Static checks for the platform archive binding and its data boundary."""

import json
import re
import unittest
from pathlib import Path


HARMONY = Path(__file__).resolve().parents[2]
REPO = HARMONY.parent
BACKEND = HARMONY / "client/src/ohosMain/kotlin/ArchiveBackends.ohos.kt"
SHARED = REPO / "feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive"


class ArchiveBackendPolicyTest(unittest.TestCase):
    def test_archive_source_and_actuals_are_connected(self):
        build = (HARMONY / "client/build.gradle.kts").read_text()
        self.assertIn('"feature/settings"', build)
        self.assertNotIn('"**/archive/**"', build)
        self.assertIn('kotlin.exclude("**/ui/markdown/GithubCoil.kt")', build)
        expected = set()
        for name in ("ArchiveStoreBackend.kt", "ArchiveFileBackend.kt"):
            expected.update(re.findall(r"expect fun (\w+\(\): [\w?]+)", (SHARED / name).read_text()))
        self.assertEqual(len(expected), 4)
        source = BACKEND.read_text()
        self.assertEqual(expected, set(re.findall(r"actual fun (\w+\(\): [\w?]+)", source)))
        self.assertIn("return StoreArchive.export(", source)
        self.assertIn("stores.storeNames().mapNotNull(stores::readStore)", source)
        self.assertIn("files.read(suffix, path)", source)
        self.assertIn("buildPhoneSettingsArchiveZip", source)

    def test_projection_is_read_only_and_uses_only_public_term_metadata(self):
        source = BACKEND.read_text()
        self.assertIn("accountList()", source)
        self.assertIn("!entry.credential", source)
        self.assertIn("readCustomCourses", source)
        self.assertIn("readJiaocaiShelf", source)
        self.assertIn("StoreLmsCache.withoutTemporaryMedia", source)
        self.assertIn("PhoneAgentFiles", source)
        self.assertIn("ArchiveRegistry.isStringSet(base, key)", source)
        self.assertNotIn("includeCredentials", source)
        self.assertNotIn("Host.call(", source)
        self.assertNotIn("Host.post(", source)
        # Download rows are intentionally omitted from the Harmony projection because
        # their Android shape contains a device file path and temporary media URL.
        self.assertNotIn("readDownloadTasks", source)
        self.assertNotIn("videoUrl", source)
        self.assertNotIn("filePath", source)
        self.assertIn('suffix != "default"', source)
        self.assertIn('readPrivateFile("${Host.directory}/$name",', source)
        reader = (HARMONY / "client/src/ohosMain/kotlin/StagedExport.ohos.kt").read_text()
        self.assertIn("open(path, O_RDONLY or O_NOFOLLOW)", reader)

    def test_settings_export_is_explicitly_partial(self):
        self.assertFalse((HARMONY / "client/src/ohosMain/kotlin/PhoneApp.kt").exists())
        self.assertTrue((SHARED / "ArchiveStoreBackend.kt").is_file())
        self.assertTrue((SHARED / "ArchiveFileBackend.kt").is_file())
        source = BACKEND.read_text()
        self.assertIn("StoreArchive.export(", source)
        self.assertIn("!entry.credential", source)
        self.assertNotIn("includeCredentials", source)
        self.assertNotIn("readDownloadTasks", source)
        miuix_pkg = "top.yukonga." + "miuix"
        ktor_dir = REPO / "data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile"
        if ktor_dir.is_dir():
            for path in ktor_dir.glob("*.kt"):
                self.assertNotIn(miuix_pkg, path.read_text())


if __name__ == "__main__":
    unittest.main()
