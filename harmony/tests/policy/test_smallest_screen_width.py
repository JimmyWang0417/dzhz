import unittest
from pathlib import Path


class SmallestScreenWidthChecks(unittest.TestCase):
    def test_harmony_measures_the_short_edge_of_the_compose_window(self):
        harmony = Path(__file__).resolve().parents[2]
        actual = harmony / 'client/src/ohosMain/kotlin/SmallestScreenWidth.ohos.kt'
        self.assertTrue(actual.is_file(), 'HarmonyOS needs its own smallestScreenWidthDp actual')
        source = actual.read_text(encoding='utf-8')
        self.assertIn('actual fun smallestScreenWidthDp(): Int', source)
        self.assertRegex(
            source,
            r'val (\w+) = LocalWindowInfo\.current\.containerSize\s+'
            r'return with\(LocalDensity\.current\) \{ minOf\(\1\.width, \1\.height\)\.toDp\(\)'
            r'\.value\.toInt\(\)',
        )
