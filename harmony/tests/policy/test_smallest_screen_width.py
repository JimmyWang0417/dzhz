import unittest
from pathlib import Path


class SmallestScreenWidthChecks(unittest.TestCase):
    def test_harmony_measures_the_short_edge_of_the_compose_window(self):
        harmony = Path(__file__).resolve().parents[2]
        host = (harmony / 'client/src/ohosMain/kotlin/Host.kt').read_text()
        self.assertIn('LocalSkikoWindow provides remember(rootBack) { PhoneWindow(rootBack) }', host)
        self.assertIn('override val useShortEdge = true', host)
        submodule = harmony.parent / 'thirdparty/compose-dzhz-ui/ui/src/skikoMain/kotlin/io/github/dzhz/ui/platform/SkikoWindow.kt'
        fallback = harmony / '.deps/dzhz-ui/ui/src/skikoMain/kotlin/io/github/dzhz/ui/platform/SkikoWindow.kt'
        source = (submodule if submodule.is_file() else fallback).read_text()
        self.assertIn('if (useShortEdge) minOf(width, height) else width', source)
        self.assertIn('actual fun smallestScreenWidthDp(): Int', source)
        self.assertIn('val size = LocalWindowInfo.current.containerSize', source)
        self.assertIn('val window = LocalSkikoWindow.current ?: defaultSkikoWindow()', source)
        self.assertIn('val width = size.layoutWidth(window?.useShortEdge == true)', source)
        self.assertIn('return with(LocalDensity.current) { width.toDp().value.toInt() }', source)
