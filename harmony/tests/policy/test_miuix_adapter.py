"""Exercise the source-generation tasks against the pinned offline inputs.

Run with a Gradle 9.6.1 executable and the cached MaterialKolor source JAR:
    python harmony/tests/policy/test_miuix_adapter.py GRADLE KOLOR_SOURCES_JAR
"""

import argparse
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile


HARMONY = Path(__file__).resolve().parents[2]
PACKAGE = Path("top/yukonga/miuix/kmp")


class MiuixAdapterTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not hasattr(cls, "gradle"):
            raise unittest.SkipTest("Run this test directly with Gradle and the cached MaterialKolor JAR")
        sandbox = tempfile.TemporaryDirectory(prefix="dzhz-miuix-test-")
        cls.addClassCleanup(sandbox.cleanup)
        cls.root = Path(sandbox.name)
        cls.deps = cls.root / ".deps"
        cls.miuix = cls.deps / "miuix"
        for module in ("core", "material", "icons-symbol", "ui", "preference", "nav", "blur", "glass"):
            name = f"miuix-{module}"
            shutil.copytree(HARMONY / ".deps/miuix" / name / "src", cls.miuix / name / "src")
        shutil.copyfile(HARMONY / ".deps/miuix-squircle.jar", cls.deps / "miuix-squircle.jar")
        shutil.copyfile(HARMONY / "miuix.gradle.kts", cls.root / "miuix.gradle.kts")
        artifact = cls.root / "repo/com/materialkolor/material-color-utilities/6.1.0"
        artifact.mkdir(parents=True)
        shutil.copyfile(cls.kolor, artifact / "material-color-utilities-6.1.0-sources.jar")
        (cls.root / "settings.gradle.kts").write_text('rootProject.name = "miuix-adapter-test"\n')
        (cls.root / "build.gradle.kts").write_text(
            'configurations.create("commonMainImplementation")\n'
            'repositories { maven { url = uri("repo"); metadataSources { artifact() } } }\n'
            'apply(from = "miuix.gradle.kts")\n'
        )

    def run_gradle(self, *tasks):
        return subprocess.run(
            [str(self.gradle), "--offline", "--no-daemon", "--console=plain",
             "-g", str(self.root / "gradle-home"), *tasks],
            cwd=self.root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
            timeout=180,
        )

    def test_generation_and_drift(self):
        probe = self.miuix / "miuix-ui/src/commonMain/kotlin" / PACKAGE / "basic/CompatibilityProbe.kt"
        probe.write_text("// computedStateOf remains unchanged outside the pinned files.\n")
        result = self.run_gradle("miuixCommon", "miuixOhos")
        self.assertEqual(result.returncode, 0, result.stdout)
        generated = self.root / "build/generated/miuix"
        common = generated / "common" / PACKAGE
        ohos = generated / "ohos" / PACKAGE
        self.assertEqual((common / "basic/CompatibilityProbe.kt").read_bytes(), probe.read_bytes())
        for base, output in (("commonMain", "common"), ("skikoMain", "ohos")):
            for kotlin_root in self.miuix.glob(f"*/src/{base}/kotlin"):
                for source in kotlin_root.rglob("*.kt"):
                    path = source.relative_to(kotlin_root)
                    self.assertTrue((generated / output / path).is_file(), str(source))
        rail = Path("glass/GlassNavigationRail.kt")
        original = (self.miuix / "miuix-glass/src/commonMain/kotlin" / PACKAGE / rail).read_text()
        self.assertEqual((common / rail).read_text(), original.replace(
            "import androidx.compose.runtime.computedStateOf\n",
            "import androidx.compose.runtime.derivedStateOf as computedStateOf\n",
        ))
        imports = (common / "basic/SearchBar.kt").read_text().splitlines()
        self.assertIn("import androidx.compose.animation.AnimatedVisibility as CapturedAnimatedVisibility", imports)
        self.assertIn("import androidx.compose.runtime.derivedStateOf as computedStateOf", imports)
        self.assertIn("    HarmonyOS,", (common / "utils/Utils.kt").read_text().splitlines())
        self.assertIn("    return bounds.isEmpty", (ohos / "blur/internal/RenderEffectCompat.skiko.kt").read_text())
        utils_ohos = (ohos / "utils/Utils.skiko.kt").read_text()
        self.assertIn("@get:androidx.annotation.RestrictTo", utils_ohos)
        self.assertIn("val LocalSystemCornerRadiusPx = compositionLocalOf { 0f }", utils_ohos)
        self.assertIn("LocalDensity.current", utils_ohos)
        self.assertIn("actual fun getRoundedCorner(): Dp = with(LocalDensity.current)", utils_ohos)
        nav_corner = (ohos / "nav/core/NavSystemCornerRadius.skiko.kt").read_text()
        self.assertIn("top.yukonga.miuix.kmp.utils.getRoundedCorner()", nav_corner)
        self.assertTrue((ohos / "utils/PagerNonTouchScroll.ios.kt").is_file())
        dynamic = (generated / "common/commonMain/dynamiccolor/DynamicColor.kt").read_text()
        self.assertNotIn("internal fun copy", dynamic)
        self.assertNotIn("copyDynamicColor", dynamic)
        self.assertIn("return copy(", dynamic)
        with ZipFile(self.kolor) as archive:
            unchanged = "commonMain/dynamiccolor/ColorSpec2025.kt"
            self.assertEqual((generated / "common" / unchanged).read_bytes(), archive.read(unchanged))

        for task, relative, changed in (
            ("miuixCommon", Path("miuix-glass/src/commonMain/kotlin") / PACKAGE / rail, True),
            ("miuixOhos", Path("miuix-core/src/skikoMain/kotlin") / PACKAGE / "utils/Utils.skiko.kt", False),
            ("miuixOhos", Path("miuix-nav/src/skikoMain/kotlin") / PACKAGE / "nav/core/NavSystemCornerRadius.skiko.kt", True),
        ):
            with self.subTest(task=task, relative=str(relative)):
                source = self.miuix / relative
                content = source.read_bytes()
                if changed:
                    source.write_bytes(content + b"\n// upstream drift\n")
                else:
                    source.unlink()
                try:
                    result = self.run_gradle(task)
                    self.assertNotEqual(result.returncode, 0, result.stdout)
                    self.assertIn(f"Miuix 0.9.5-rc03 compatibility source changed: {relative.as_posix()}", result.stdout)
                finally:
                    source.write_bytes(content)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("gradle", type=Path)
    parser.add_argument("kolor", type=Path)
    args = parser.parse_args()
    MiuixAdapterTest.gradle = args.gradle.resolve()
    MiuixAdapterTest.kolor = args.kolor.resolve()
    unittest.main(argv=[__file__])
