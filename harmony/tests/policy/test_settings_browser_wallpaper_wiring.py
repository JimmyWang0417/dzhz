"""Wiring checks for Harmony Settings, Embedded Browser, Updates, and Schedule Wallpaper."""

import json
import re
import unittest
from pathlib import Path


HARMONY = Path(__file__).resolve().parents[2]
REPO = HARMONY.parent
KTOR_MOBILE = REPO / "data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile"
KTOR_MAIN = REPO / "data/src/ktorMain/kotlin/com/xjtu/toolbox/main"
SETTINGS = (KTOR_MOBILE / "KtorMobileSettings.kt")
APP = (KTOR_MOBILE / "KtorMobileApp.kt")
PAGES = (KTOR_MOBILE / "KtorMobilePages.kt")
BROWSER_PAGE = (KTOR_MAIN / "MobileEmbeddedBrowserPage.kt")
PLATFORM = HARMONY / "client/src/ohosMain/kotlin/HarmonyMobilePlatform.kt"
L10N_ZH = REPO / "data/src/commonMain/l10n/zh-CN.json"
L10N_EN = REPO / "data/src/commonMain/l10n/en.json"


class SettingsBrowserWallpaperWiringTest(unittest.TestCase):
    def test_notice_section_uses_shared_preferences_and_quiet_controls(self):
        text = SETTINGS.read_text(encoding="utf-8")
        self.assertIn("MobileNotificationPreferences(", text)
        self.assertIn("DynamicSchedulePreferenceContent(", text)
        self.assertIn("timing = ScheduleTiming.PROXY", text)
        self.assertIn("BulletinQuietPreference(", text)
        self.assertIn("notifications.openSceneSettings()", text)
        self.assertIn("SystemCalendarReadPreferences(", text)
        self.assertIn("MobileBackgroundCheckPreferences(", text)
        self.assertIn("LmsReminderFilterPreference(", text)
        self.assertIn("ktorSettingsProxyReminderNote", text)

    def test_data_privacy_section_preserves_shared_groups_and_archives(self):
        text = SETTINGS.read_text(encoding="utf-8")
        self.assertIn("DataPrivacySections(", text)
        for slot in ("localData =", "individual = null", "cloudBackup =", "privacy ="):
            self.assertIn(slot, text)
        self.assertIn("WebDavBackupPreference(", text)
        self.assertIn("visitAppCache(", text)
        self.assertIn("buildSettingsArchiveZip()", text)
        self.assertIn("SharedArchiveImport.plan(", text)
        self.assertIn("skipCredentialStores = true", text)
        self.assertIn("ArchiveImportDialog(", text)
        self.assertIn("ScheduleCards.showExamPlace()", text)
        self.assertIn("ScheduleCards.setShowExamPlace(", text)
        self.assertIn("SystemCalendarReadPreferences(", text)

    def test_shortcuts_and_updates_are_wired(self):
        settings = SETTINGS.read_text(encoding="utf-8")
        app = APP.read_text(encoding="utf-8")
        self.assertIn("override val launcherShortcutPreference:", settings)
        self.assertIn("KtorLauncherShortcutPreference(", settings)
        self.assertIn("workspace.platform.shortcuts", settings)
        self.assertIn("KtorUpdateSection(", settings)
        self.assertIn("platform.marketChannelEnabled", settings)
        self.assertIn("val updates: MobileUpdates = platform.createUpdates", app)
        self.assertIn("resolveKtorHeroNotice(", app)
        self.assertIn("isAndroidPackageLink()", app)

    def test_embedded_browser_restores_share_agent_and_in_app_webvpn(self):
        pages = PAGES.read_text(encoding="utf-8")
        browser_page = BROWSER_PAGE.read_text(encoding="utf-8")
        platform = PLATFORM.read_text(encoding="utf-8")
        self.assertIn("fun load(url: String)", browser_page)
        self.assertIn("override fun load(url: String) = page.load(url)", platform)
        view = pages.split("internal fun KtorEmbeddedBrowserView(", 1)[1].split("\n@Composable", 1)[0]
        self.assertIn("rememberShareLink()", view)
        self.assertIn("shareLink(page.shareTitle(target), target)", view)
        self.assertNotIn("onAskAgent = null", view)
        self.assertIn("buildBrowserAgentForward(", view)
        self.assertIn("page.load(target)", view)
        self.assertNotIn("openExternalBrowser(target)\n            }) else null", view)

    def test_schedule_content_wires_wallpaper_editor_with_album_bridges(self):
        pages = PAGES.read_text(encoding="utf-8")
        sched = pages.split("internal fun KtorScheduleContent(", 1)[1].split("\n@Composable", 1)[0]
        self.assertIn("wallpaperEditor =", sched)
        self.assertIn("ScheduleWallpaperEditor(", sched)
        self.assertIn("workspace.platform.savePngToAlbum(", sched)
        self.assertIn("workspace.platform.saveAndViewPng(", sched)

    def test_l10n_keys_match_and_have_no_missing_entries(self):
        zh = json.loads(L10N_ZH.read_text(encoding="utf-8"))
        en = json.loads(L10N_EN.read_text(encoding="utf-8"))
        self.assertEqual(set(zh.keys()), set(en.keys()))
        placeholder = re.compile(r"\{([a-zA-Z0-9_]+)(?:,[^}]*)?\}")
        for key in zh:
            if key.startswith(("ktor_settings_", "ktor_browser_")):
                self.assertEqual(
                    set(placeholder.findall(zh[key])),
                    set(placeholder.findall(en[key])),
                    f"placeholder mismatch for {key}",
                )

    def test_settings_uses_harmony_bundled_material_icons(self):
        text = SETTINGS.read_text(encoding="utf-8")
        self.assertNotIn("Icons.Default.SystemUpdate", text)
        self.assertNotIn("Icons.Default.CloudDownload", text)


if __name__ == "__main__":
    unittest.main()
