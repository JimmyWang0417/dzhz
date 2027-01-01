"""Keep Harmony Tips connected to the shared announcement history flow."""

import json
import unittest
from pathlib import Path


HARMONY = Path(__file__).resolve().parents[2]
REPO = HARMONY.parent
KTOR_MOBILE = REPO / "data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile"
ANDROID_NAV = REPO / "app/src/main/java/com/xjtu/toolbox/nav/AppNavHost.kt"
TIPS = REPO / "feature/home/src/commonMain/kotlin/com/xjtu/toolbox/tips/TipsUi.kt"
HISTORY = REPO / "feature/home/src/commonMain/kotlin/com/xjtu/toolbox/bulletin/BulletinHistory.kt"


class BulletinHistoryWiringTest(unittest.TestCase):
    def test_harmony_passes_the_shared_source_to_tips(self):
        self.assertFalse((HARMONY / "client/src/ohosMain/kotlin/PhoneApp.kt").exists())
        android = ANDROID_NAV.read_text()
        self.assertIn("TipsScreen(", android)
        self.assertIn("BulletinHistorySource(", android)

        mobile_sources = "\n".join(path.read_text() for path in sorted(KTOR_MOBILE.glob("*.kt")))
        self.assertIn("BulletinHistorySource(", mobile_sources)

        tips = TIPS.read_text()
        self.assertIn("history: BulletinHistorySource? = null", tips)
        self.assertIn("title = strings.bulletinHistoryTitle", tips)
        catalog = REPO / "feature/home/src/commonMain/l10n/zh-CN.json"
        self.assertEqual(json.loads(catalog.read_text())["bulletin_history_title"], "历史通知")
        self.assertIn("BulletinHistoryScreen(history,", tips)

    def test_shared_history_owns_cache_refresh_and_offline_projection(self):
        history = HISTORY.read_text()
        self.assertIn("BulletinStore().cachedHistory(version, versionCode)", history)
        self.assertIn("BulletinStore().refreshFeed(", history)
        self.assertIn("source.cached()", history)
        self.assertIn("source.refresh()", history)


if __name__ == "__main__":
    unittest.main()
