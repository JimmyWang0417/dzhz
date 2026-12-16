import unittest
from check_shell import ROOT, findings


class ShellChecks(unittest.TestCase):
    def test_shared_schedule_has_no_migration_only_login_button(self):
        source = ROOT.parent / 'feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleScreen.kt'
        for label in ('"登录教务"', '"登录教务后同步课程与考试"', '"还没有课表"'):
            self.assertNotIn(label, source.read_text())

    def test_new_login_is_flagged_even_inside_existing_host(self):
        self.assertEqual(list(findings('PhoneApp.kt', '@Composable\nprivate fun LoginPage() {}')),
                         ['Compose LoginPage'])
        self.assertEqual(list(findings('Index.ets', "Button('完成登录')")), ['ArkUI Button', 'login 完成登录'])

    def test_site_and_parser_extraction_are_flagged(self):
        self.assertTrue(list(findings('Transport.kt', 'val url = "https://campus.example.test/auth"')))
        self.assertTrue(list(findings('tools/parser.gradle.kts', 'source.substring(1, end)')))
        self.assertTrue(list(findings('client/build.gradle.kts', 'filter { it.replace("login", "") }')))

    def test_platform_callbacks_and_shared_source_roots_are_allowed(self):
        self.assertFalse(list(findings('Index.ets', 'onPageHide(): void { this.unsubscribe() }')))
        self.assertFalse(list(findings('Platform.kt', 'actual fun showBriefMessage(message: String) = Host.notify(message)')))
        self.assertFalse(list(findings('client/build.gradle.kts', 'kotlin.srcDir(repo.resolve("shared/model"))')))
