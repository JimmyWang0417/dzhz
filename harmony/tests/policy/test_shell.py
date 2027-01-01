from pathlib import Path
import subprocess
import tempfile
import re
import unittest
from check_shell import ROOT, REPORT_ARKTS, REPORT_KOTLIN, VIDEO_KOTLIN, VIDEO_ARKTS, findings, allowances, ensure_push_base, event_base, history_limit


_SUBMODULE_UI_SRC = ROOT.parent / "thirdparty/compose-dzhz-ui/ui/src"
UI_SRC = _SUBMODULE_UI_SRC if (_SUBMODULE_UI_SRC / "commonMain/kotlin").is_dir() else ROOT / ".deps/dzhz-ui/ui/src"
OHOS_EFFECTS = UI_SRC / "ohosMain/kotlin/io/github/dzhz/ui/glass/live/GlassEffectSupport.ohos.kt"
KTOR_MOBILE = ROOT.parent / "data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile"


class ShellChecks(unittest.TestCase):
    def test_shared_glass_lifetime(self):
        seam = next(UI_SRC.rglob("GlassBarSeam.kt")).read_text()
        self.assertIn("val shell = rememberGlassPageBackdrop()", seam)
        self.assertIn("remember(shell) { shell.createBarBackdrop() }", seam)
        shell = (ROOT.parent / "core/src/commonMain/kotlin/com/xjtu/toolbox/shell/AppShell.kt").read_text()
        self.assertIn("if (glassStyle) rememberGlassBarBackdrop() else null", shell)
        self.assertIn("if (form == ShellForm.GLASS_BAR)", shell)
        for folder in [UI_SRC, ROOT / "client/src/ohosMain/kotlin"]:
            for source in folder.rglob("GlassBarSeam.*.kt"):
                self.assertNotIn("actual fun rememberGlassBarBackdrop", source.read_text())


    def test_bottom_bar_uses_shared_slot_and_selection_binding(self):
        common = next(UI_SRC.rglob("GlassBarSeam.kt")).read_text()
        self.assertIn("tabs[index].content(this, selected)", common)
        self.assertIn("onSelection = onTabSelected", common)
        for folder in [UI_SRC, ROOT / "client/src/ohosMain/kotlin"]:
            for source in folder.rglob("GlassBarSeam.*.kt"):
                self.assertNotIn("actual fun GlassBottomBar", source.read_text())
        host = OHOS_EFFECTS.read_text()
        skiko = (UI_SRC / "skikoMain/kotlin/io/github/dzhz/ui/glass/GlassBarSeam.skiko.kt").read_text()
        for source in (host, skiko):
            for token in ("GlassTab", "selectedIndex", "AccessoryPull", "MobileGlassNavigation("):
                self.assertNotIn(token, source)

    def test_skiko_pages_use_one_renderer_and_only_a_platform_flag(self):
        host = OHOS_EFFECTS.read_text()
        self.assertEqual([line for line in host.splitlines() if line and not line.startswith('/')], [
            'package io.github.dzhz.ui.glass.live',
            'actual val glassEffectsSupported: Boolean = true',
        ])
        skiko = (UI_SRC / 'skikoMain/kotlin/io/github/dzhz/ui/glass/GlassBarSeam.skiko.kt').read_text()
        self.assertIn('actual fun glassBarPlatformSupported(): Boolean = glassEffectsSupported', skiko)
        for platform, expected in (
            ('jvmMain', 'actual val glassEffectsSupported: Boolean get() = DesktopGraphics.accelerated'),
            ('wasmJsMain', 'actual val glassEffectsSupported: Boolean by lazy { hasHardwareWebGl() }'),
        ):
            flags = next((UI_SRC / platform).rglob('GlassEffectSupport.*.kt')).read_text()
            self.assertIn(expected, flags)
        seam_backends = [path for path in UI_SRC.rglob('*.kt') if 'actual fun glassBarPlatformSupported(' in path.read_text()]
        self.assertCountEqual([path.relative_to(UI_SRC).parts[0] for path in seam_backends], ['androidMain', 'skikoMain'])
        page_backends = [path for path in UI_SRC.rglob('*.kt') if 'actual fun rememberGlassPageBackdrop(' in path.read_text()]
        self.assertEqual(page_backends, [])
        self.assertIn('fun rememberGlassPageBackdrop(', (UI_SRC / 'commonMain/kotlin/io/github/dzhz/ui/glass/GlassPageBackdrop.kt').read_text())

    def _ktor_mobile_sources(self):
        return '\n'.join(path.read_text() for path in sorted(KTOR_MOBILE.glob('*.kt')))

    def test_mobile_reader_keeps_local_books_outside_the_online_session(self):
        phone = self._ktor_mobile_sources()
        common = (ROOT.parent / 'feature/jiaocai/src/commonMain/kotlin/com/xjtu/toolbox/jiaocai/MobileTextbookPage.kt').read_text()
        self.assertIn('MobileTextbookReader(', phone)
        for call in ('Jiaocai1ReaderScreen(', 'LocalPdfJiaocai1Source(', 'isLocalPdfSsno('):
            self.assertNotIn(call, phone)
        self.assertIn('if (local) reader(null) else withLibrary(reader)', common)
        self.assertIn('onOpenPageTools = if (local) localPageTools else null', common)
        self.assertIn('ssno = route.ssno, fallbackTitle = route.title', common)

    def test_mobile_qr_entries_share_the_session_boundary(self):
        phone = self._ktor_mobile_sources()
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/qrlogin/QrLoginScreen.kt').read_text()
        self.assertIn('fun QrLoginScreen(', android)
        self.assertIn('fun KtorQrScanPage(', phone)
        self.assertIn('context.platform.qrCamera', phone)
        self.assertNotIn('MobileQrLoginScreen(', phone)

    def test_chat_full_window_overlays_belong_to_the_shared_mobile_page(self):
        android = ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/main'
        phone = self._ktor_mobile_sources()
        self.assertIn('MobileMainScreen(', (android / 'MainScreen.kt').read_text())
        self.assertIn('MobileMainScreen(', phone)
        self.assertNotIn('AgentOverlays()', (android / 'BarPages.kt').read_text())
        self.assertNotIn('AgentOverlays()', phone)

    def test_mobile_schedule_and_accounts_use_the_shared_entry(self):
        android = ROOT.parent / 'app/src/main/java/com/xjtu/toolbox'
        phone = self._ktor_mobile_sources()
        self.assertIn('AccountManagerScreen(', (android / 'nav/AppNavHost.kt').read_text())
        self.assertIn('AccountManagerScreen(', phone)
        common = (ROOT.parent / 'feature/account/src/commonMain/kotlin/com/xjtu/toolbox/account/AccountManagerScreen.kt').read_text()
        self.assertIn('canAddAccount: Boolean = true', common)
        self.assertIn('canManageRealAccounts: Boolean = true', common)
        self.assertIn('onOpenSettings: (() -> Unit)? = null', common)

    def test_shared_mobile_root_cannot_be_replaced_by_a_host_lambda(self):
        for code in ('val hidden = { AppShell(nav) }', 'NavDisplay(stack) {}',
                     'internal val page: @Composable () -> Unit = {}',
                     'when { current is AppRoute.Lms -> Unit }'):
            self.assertTrue(list(findings('other.kt', code)), code)
        android_root = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/main/AppRoot.kt').read_text()
        android_nav = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/nav/AppNavHost.kt').read_text()
        host_kt = (ROOT / 'client/src/ohosMain/kotlin/Host.kt').read_text()
        phone = self._ktor_mobile_sources()
        self.assertFalse((ROOT / 'client/src/ohosMain/kotlin/PhoneApp.kt').exists())
        self.assertNotIn('fun PhoneApp(', phone)
        self.assertNotIn('when (destination)', phone)
        self.assertNotIn('MobilePageCatalog', phone)
        self.assertIn('KtorMobileApp(', host_kt)
        self.assertIn('fun KtorMobileApp(', phone)
        for mobile in (android_root, phone):
            self.assertIn('MobileWindowLayers(', mobile)
            self.assertIn('AppRouter(', mobile)
        for nav_host in (android_nav, phone):
            self.assertIn('MobileNavHost(', nav_host)
        self.assertIn('fun MobileWindowLayers(', (ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileWindow.kt').read_text())
        self.assertIn('fun MobileNavHost(', (ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileNavHost.kt').read_text())

    def test_all_mobile_routes_registered_once_at_the_shared_source(self):
        routes = (ROOT.parent / 'shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/nav/AppRoute.kt').read_text()
        definitions = re.findall(r'@Serializable\s+data (?:object|class) (\w+)', routes)
        self.assertIn('TermReport', definitions)
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/nav/AppNavHost.kt').read_text()
        phone = self._ktor_mobile_sources()
        self.assertIn('TermReportScreen(', android)
        self.assertIn('TermReportScreen(', phone)
        self.assertIn('AppRoute.SchoolLinks', android)
        self.assertTrue((ROOT.parent / 'feature/termreport/src/commonMain/kotlin/com/xjtu/toolbox/termreport/TermReportScreen.kt').is_file())

    def test_entry_component_and_web_remain_host_slots(self):
        # The bridge suite runs Index without build(). Check the omitted declarative tree here.
        path = 'host/entry/src/main/ets/pages/Index.ets'
        source = (ROOT / path).read_text()
        self.assertRegex(source, r'@Entry\s+@Component\s+struct Index\s*\{')
        tree = source.split('  build() {', 1)[1].split('\n  }', 1)[0]
        self.assertCountEqual(re.findall(r'^\s*([A-Z]\w*)\s*\(', tree, re.M),
                              ['Stack', 'Compose', 'Text', 'ForEach', 'Column', 'Web'])
        self.assertRegex(tree, r'if \(this.controller && !this.error\) \{\s*Compose\(')
        self.assertRegex(tree, r'else \{\s*Text\(this.error\)\s*\}')
        self.assertIn('ForEach(this.webRequests,', tree)
        self.assertIn('Web({ src: command.value, controller: this.web, incognitoMode: true })', tree)
        self.assertIn(".domStorageAccess(command.op !== 'gameSurface').fileAccess(false)", tree)
        self.assertIn('.blockNetwork(false)', tree)
        self.assertIn('.onlineImageAccess(true)', tree)
        self.assertIn('return this.gameResponse(command, event.request.getRequestUrl(), event.request.isMainFrame())', tree)
        game = source.split('  private gameResponse(', 1)[1].split('\n  }', 1)[0]
        self.assertIn('current && !main && localAsset(command.value, url, false)', game)
        self.assertIn('current && main && url === GAME_DOCUMENT && this.gameHtml.length > 0', game)
        self.assertIn('response.setResponseCode(ok ? 200 : 403)', game)
        self.assertIn("response.setResponseData(ok ? this.gameHtml : '')", game)
        self.assertIn('!localAsset(command.value, url, event.data.isMainFrame())', tree)
        self.assertIn('.mixedMode(MixedMode.None)', tree)
        self.assertIn('event.handler.handleCancel()', tree)
        web = source.split("case 'web': {", 1)[1].split("case 'webBounds':", 1)[0]
        self.assertLess(web.index('if (!this.allowsNavigation(command, command.value, area)) throw'),
                        web.index('this.webRequests = [command]'))

    def test_only_approved_launcher_template_is_a_system_form(self):
        for name in ('NoticeCard', 'TodoCard', 'BalanceCard', 'ScheduleCard', 'TwoDayCard', 'SmartCard', 'StackCard',
                     'DayColumn', 'BalanceBody', 'TodoBody', 'TwoDayBody'):
            path = f'host/entry/src/main/ets/forms/{name}.ets'
            template = (ROOT / path).read_text()
            self.assertFalse(list(findings(path, template)))
            if name.endswith('Card'):
                self.assertIn('ArkUI @Entry', list(findings(path, template + 'Button("extra")')))
                self.assertIn('ArkUI @Entry', list(findings(path.replace('forms/', 'pages/'), template)))
            self.assertIn('ArkUI @Component', list(findings(path, template + 'Button("extra")')))
            self.assertIn('ArkUI @Component', list(findings(path.replace('forms/', 'pages/'), template)))
            pages = (ROOT / 'host/entry/src/main/resources/base/profile/main_pages.json').read_text()
            self.assertNotIn(name, pages)

    def test_inventory_must_shrink_or_stay_unchanged(self):
        old = allowances("2 a ArkUI Button\n1 b URL https://example.test")
        self.assertFalse(allowances("1 a ArkUI Button") - old)
        self.assertTrue(allowances("3 a ArkUI Button") - old)
        self.assertTrue(allowances("1 x ArkUI Button") - old)
        with self.assertRaises(ValueError):
            allowances("1 x ArkUI Button\n1 x ArkUI Button")

    def test_comments_cannot_hide_routes_between_mime_patterns(self):
        for path, source in (
            ('Phone.kt', 'val mime = "image/*"; val url = "https://a.example"; val end = "*/"'),
            ('Host.ets', "const x = '/*'; const url = 'https://a.example'; const y = '*/'"),
        ):
            self.assertIn('URL https://a.example', list(findings(path, source)))
            self.assertFalse(list(findings(path, 'val x = 1 // https://ignored.test\n/* Web() */')))

    def test_force_push_fetches_only_the_missing_baseline(self):
        with tempfile.TemporaryDirectory() as checkout, tempfile.TemporaryDirectory() as origin:
            for folder in (checkout, origin):
                subprocess.run(['git', 'init', '-q'], cwd=folder, check=True)
            subprocess.run(['git', '-c', 'user.email=ci@example.test', '-c', 'user.name=CI',
                            '-c', 'commit.gpgsign=false', 'commit', '--allow-empty', '-qm', 'old'],
                           cwd=origin, check=True)
            old = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=origin, text=True).strip()
            subprocess.run(['git', 'remote', 'add', 'origin', origin], cwd=checkout, check=True)
            ensure_push_base(checkout, {'before': old})
            subprocess.run(['git', 'remote', 'remove', 'origin'], cwd=checkout, check=True)
            ensure_push_base(checkout, {'before': old})
            with self.assertRaises(ValueError):
                ensure_push_base(checkout, {'before': '--all'})

    def test_event_base_for_pr_push_and_manual_build(self):
        self.assertEqual(event_base({'pull_request': {'base': {'sha': 'b' * 40}}, 'before': 'a' * 40}), 'b' * 40)
        self.assertEqual(event_base({'before': 'a' * 40}), 'a' * 40)
        self.assertEqual(event_base({'inputs': {}}), '')
        with self.assertRaises(KeyError):
            event_base({'pull_request': {'base': {}}})

    def test_manual_build_only_bootstraps_the_reviewed_initial_inventory(self):
        with tempfile.TemporaryDirectory() as folder:
            def git(*args):
                subprocess.run(
                    ['git', '-c', 'user.email=ci@example.test', '-c', 'user.name=CI',
                     '-c', 'commit.gpgsign=false', *args], cwd=folder, check=True)

            git('init', '-q')
            name = 'shell-exceptions.txt'
            path = Path(folder) / name
            prefix = 'host/entry/src/main/ets/pages/Index.ets ArkUI '
            initial = ''.join('1 ' + prefix + key + '\n' for key in ('@Component', '@Entry', 'Web'))
            path.write_text(initial)
            git('add', name)
            git('commit', '-qm', 'initial import')
            self.assertEqual(history_limit(folder, name, ''), allowances(initial))
            path.write_text(initial + '1 x ArkUI Button\n')
            git('commit', '-qam', 'expanded list', '--amend')
            with self.assertRaisesRegex(ValueError, 'Missing previous'):
                history_limit(folder, name, '')

    def test_ci_rejects_growth_even_after_unrelated_commits(self):
        with tempfile.TemporaryDirectory() as folder:
            def git(*args):
                return subprocess.check_output(
                    ['git', '-c', 'user.email=ci@example.test', '-c', 'user.name=CI',
                     '-c', 'commit.gpgsign=false', *args], cwd=folder, text=True).strip()

            def commit(name, content):
                (Path(folder) / name).write_text(content)
                git('add', '--', name)
                git('commit', '-qm', 'fixture')
                return git('rev-parse', 'HEAD')

            git('init', '-q')
            upstream = commit('README', 'before HarmonyOS')
            name = 'shell-exceptions.txt'
            first = commit(name, '2 a ArkUI Button')
            # When upstream predates the exception file (or a new branch is created with all-zero before SHA),
            # allow that single initial snapshot. When base already contains the file, compare against base.
            # Empty base still requires a previous snapshot.
            self.assertEqual(history_limit(folder, name, upstream), {'a ArkUI Button': 2})
            self.assertEqual(history_limit(folder, name, '0' * 40), {'a ArkUI Button': 2})
            self.assertEqual(history_limit(folder, name, first), {'a ArkUI Button': 2})
            with self.assertRaises(ValueError):
                history_limit(folder, name, '')
            base = commit(name, '1 a ArkUI Button')
            self.assertFalse(allowances('1 a ArkUI Button') - history_limit(folder, name, upstream))
            commit(name, '2 a ArkUI Button\n1 b Compose CustomPage')
            commit('README', 'unrelated')
            expanded = allowances((Path(folder) / name).read_text())
            for ref in ('', '0' * 40, upstream, base):
                self.assertEqual(expanded - history_limit(folder, name, ref),
                                 {'a ArkUI Button': 1, 'b Compose CustomPage': 1})
            # A reduction from the preceding commit is still an increase over the PR base.
            commit(name, '1 a ArkUI Button\n1 b Compose CustomPage')
            self.assertEqual(history_limit(folder, name, base), {'a ArkUI Button': 1})
            with self.assertRaises(ValueError):
                history_limit(folder, name, '--all')

    def test_no_web_substitutes_or_hiding_original_controls(self):
        for sample in ('AppRoute.Judge to "https://a.example/"', 'showPlugins = false',
                       'showStudentInfo=false', 'override val openableRouteIds get() = supported',
                       'BottomBarRules(openableRouteIds = nativePages.map { it.id }.toSet())',
                       'override val bottomBarRules = localRules',
                       'private val nativePages = setOf(AppRoute.Main)'):
            self.assertTrue(list(findings('PhoneApp.kt', sample)))


    def test_mfa_dialog_is_shared_without_copying_android_sources(self):
        for sample in ('from(repo.resolve("app/src/main/java"))', 'kotlin.srcDir("../app/src/debug")'):
            self.assertIn("Android app sources in Harmony build", list(findings("client/build.gradle.kts", sample)))
        self.assertFalse(list(findings("client/build.gradle.kts", 'from(repo.resolve("core/src/commonMain"))')))
        path = "com/xjtu/toolbox/auth/MfaDialogHost.kt"
        self.assertTrue((ROOT.parent / "core/src/commonMain/kotlin" / path).is_file())
        self.assertFalse((ROOT.parent / "app/src/main/java" / path).exists())

    def test_shared_schedule_has_no_migration_only_login_button(self):
        source = ROOT.parent / 'feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleScreen.kt'
        for label in ('"登录教务"', '"登录教务后同步课程与考试"', '"还没有课表"'):
            self.assertNotIn(label, source.read_text())

    def test_h12e_surface_binding_does_not_authorize_controls_or_a_second_page(self):
        kotlin = (ROOT / VIDEO_KOTLIN).read_text()
        self.assertFalse(list(findings(VIDEO_KOTLIN, kotlin)))
        alternate = kotlin.replace('MobileVideoPlayer(request, backend, onClose)', 'AlternativePage()')
        self.assertIn('Compose Play', list(findings(VIDEO_KOTLIN, alternate)))
        added_control = kotlin.replace('val parameters = remember(id)', 'Button {}\n        val parameters = remember(id)')
        self.assertIn('Compose Surface', list(findings(VIDEO_KOTLIN, added_control)))

        arkts = (ROOT / VIDEO_ARKTS).read_text()
        self.assertFalse(list(findings(VIDEO_ARKTS, arkts)))
        added_title = arkts.replace("  build() {", "  build() {\n    Text('另一个页面')")
        self.assertIn('ArkUI @Component', list(findings(VIDEO_ARKTS, added_title)))
        added_click = arkts.replace(".hitTestBehavior(HitTestMode.None)", ".hitTestBehavior(HitTestMode.None)\n      .onClick(() => {})")
        self.assertIn('ArkUI @Component', list(findings('Other.ets', added_click)))

    def test_generic_texture_interop_slot_policy(self):
        pure_ark = """@Component
struct GenericSlot {
  @Require token: number
  build() {
    XComponent({ id: 'slot-' + this.token.toString(), type: XComponentType.TEXTURE, controller: this.slot })
      .width('100%')
      .height('100%')
      .hitTestBehavior(HitTestMode.None)
  }
}

@Builder
function genericSlot(args: Args) {
  GenericSlot({ token: args.token })
}"""
        self.assertEqual(list(findings('host/entry/src/main/ets/pages/AnySurface.ets', pure_ark)), [])
        self.assertIn('ArkUI @Component', list(findings('host/entry/src/main/ets/pages/AnySurface.ets',
            pure_ark.replace('XComponentType.TEXTURE', 'XComponentType.SURFACE'))))
        self.assertIn('ArkUI @Component', list(findings('host/entry/src/main/ets/pages/AnySurface.ets',
            pure_ark.replace('.hitTestBehavior(HitTestMode.None)', ''))))
        self.assertIn('ArkUI @Component', list(findings('host/entry/src/main/ets/pages/AnySurface.ets',
            pure_ark.replace("build() {", "build() {\n    Button('x')"))))
        self.assertIn('ArkUI @Component', list(findings('host/entry/src/main/ets/pages/AnySurface.ets',
            pure_ark.replace('.hitTestBehavior(HitTestMode.None)', '.hitTestBehavior(HitTestMode.None)\n      .onClick(() => {})'))))

        pure_kt = """@Composable
override fun Surface(modifier: Modifier) {
    val parameters = remember(token) { js { "token"(token) } }
    ArkUIView(
        name = "DzhzGenericSurface",
        modifier = modifier,
        parameter = parameters,
        background = Color.Transparent,
        interactive = false,
        stopPropagation = false,
    )
}"""
        self.assertEqual(list(findings('client/src/ohosMain/kotlin/AnySurface.ohos.kt', pure_kt)), [])
        self.assertIn('Compose Surface', list(findings('client/src/ohosMain/kotlin/AnySurface.ohos.kt',
            pure_kt.replace('interactive = false', 'interactive = true'))))
        self.assertIn('Compose Surface', list(findings('client/src/ohosMain/kotlin/AnySurface.ohos.kt',
            pure_kt.replace('val parameters', 'Button {}\n    val parameters'))))
        self.assertEqual(list(findings('host/entry/src/main/ets/pages/AnyLocal.ets',
            "const DOC = 'https://dzhz-sample.invalid/page'")), [])
        self.assertIn('URL https://example.com', list(findings('host/entry/src/main/ets/pages/AnyLocal.ets',
            "const DOC = 'https://example.com/page'")))

    def test_new_login_is_flagged_even_inside_existing_host(self):
        self.assertEqual(list(findings('PhoneApp.kt', '@Composable\nprivate fun LoginPage() {}')),
                         ['Compose LoginPage'])
        self.assertEqual(list(findings('Index.ets', "Button('完成登录')")), ['ArkUI Button', 'login 完成登录'])

    def test_site_and_parser_extraction_are_flagged(self):
        self.assertTrue(list(findings('Transport.kt', 'val url = "https://campus.example.test/auth"')))
        self.assertTrue(list(findings('tools/parser.gradle.kts', 'source.substring(1, end)')))
        self.assertTrue(list(findings('client/build.gradle.kts', 'filter { it.replace("login", "") }')))

    def test_shell_extraction_of_kotlin_is_visible_to_review(self):
        for snippet in ("sed -n '1,90p' shared/data/LmsApi.kt > output.kt",
                        "cat app/Account.kt | awk '{print $1}'",
                        "head -n 10 ./core/Home.kt"):
            self.assertEqual(list(findings('tools/build.sh', snippet)), ['shell source transformation'])
        source = (ROOT / 'tools/sources.sh').read_text()
        self.assertFalse(list(findings('tools/sources.sh', source)))
        previous = 'sed -n \'1,2p;5,6p;23,171p\' "$dir/miuix-squircle/build.gradle.kts" > .deps/bake.gradle.kts'
        self.assertEqual(list(findings('tools/sources.sh', previous)), ['shell source transformation'])
        self.assertEqual(list(findings('tools/log.sh', "compile | sed -u '/debug/d'")), [])

    def test_platform_callbacks_and_shared_source_roots_are_allowed(self):
        self.assertFalse(list(findings('Index.ets', 'onPageHide(): void { this.unsubscribe() }')))
        self.assertFalse(list(findings('Platform.kt', 'actual fun showBriefMessage(message: String) = Host.notify(message)')))
        self.assertFalse(list(findings('client/build.gradle.kts', 'kotlin.srcDir(repo.resolve("shared/model"))')))

    def test_report_allows_only_the_isolated_content_slot(self):
        arkts = (ROOT / REPORT_ARKTS).read_text()
        kotlin = (ROOT / REPORT_KOTLIN).read_text()
        self.assertEqual(list(findings(REPORT_ARKTS, arkts)), [])
        self.assertEqual(list(findings(REPORT_KOTLIN, kotlin)), [])
        for approved, tampered in [('blockNetwork(true)', 'blockNetwork(false)'),
                                    ('fileAccess(false)', 'fileAccess(true)'),
                                    ("get(component)", "get('other-component')"),
                                    ("'local-document-' + this.token", "'entire-window'"),
                                    ("incognitoMode: true", "incognitoMode: false")]:
            self.assertIn('ArkUI Web', findings(REPORT_ARKTS, arkts.replace(approved, tampered)))
        self.assertIn('Compose Mount', findings(REPORT_KOTLIN, kotlin.replace(
            'background = Color.Transparent', 'background = Color.White')))

    def test_local_game_only_exempts_synthetic_document_origin(self):
        path = 'host/entry/src/main/ets/pages/LocalGame.ets'
        source = (ROOT / path).read_text()
        self.assertEqual(list(findings(path, source)), [])
        self.assertIn('URL https://other.example', findings(path, source + "\nconst x = 'https://other.example'"))

    def test_report_music_uses_shared_policy_and_anonymous_transport(self):
        mobile = ROOT / 'client/src/ohosMain/kotlin'
        phone = self._ktor_mobile_sources()
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/termreport/TermReportMusic.kt').read_text()
        audio = (mobile / 'PublicAudio.ohos.kt').read_text()
        for adapter in (phone, audio, (ROOT / REPORT_ARKTS).read_text()):
            self.assertNotIn('music.163.com', adapter)
            self.assertNotIn('music.126.net', adapter)
        self.assertIn('music.163.com', android)
        self.assertIn('campusPublicClient.prepareGet(url)', audio)
        self.assertIn('HarmonyVideoLane(emptyMap()', audio)
        self.assertNotRegex(audio, r'(?i)cookie|authorization|campussession|ktoraccounts')

    def test_credentials_have_no_browser_alternative_in_shared_components(self):
        folder = ROOT.parent / 'feature/account/src/commonMain/kotlin/com/xjtu/toolbox/account'
        sources = '\n'.join(file.read_text() for file in folder.glob('*.kt'))
        for marker in ('BrowserAccountSession', 'browserSession', '已登录 ${', '完成登录'):
            self.assertNotIn(marker, sources)
        self.assertIn('accountManager: AccountsController,', sources)
        self.assertIn('accountManager.addAccount(', sources)
        self.assertIn('fun ProfileHeroCard(', sources)
        self.assertIn('fun AccountProfileContent(', sources)

    def test_production_host_wires_shared_accounts_and_never_requests_browser_login(self):
        kotlin = ROOT / 'client/src/ohosMain/kotlin'
        app = self._ktor_mobile_sources()
        self.assertIn('AccountManagerScreen(', app)
        self.assertIn('MfaDialogHost(', app)
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/profile/ProfileTab.kt').read_text()
        self.assertFalse((kotlin / 'PhoneProfile.kt').exists())
        self.assertIn('ProfileScreen(', android)
        self.assertIn('ProfileScreen(', app)
        self.assertNotRegex(app, r'loginProgress\s*=\s*\d')
        self.assertNotIn('mutableStateListOf<ShellTarget>', app)
        host = (ROOT / 'host/entry/src/main/ets/pages/Index.ets').read_text()
        for marker in ('完成登录', 'WebCookieManager.fetchCookie', 'requestBody(', "case 'login'", "case 'http'"):
            self.assertNotIn(marker, host)
        for file in kotlin.glob('*.kt'):
            self.assertNotRegex(file.read_text(), r'(?:Host\.call|browse)\(\s*"(?:login|http)"|accountManager\s*=\s*null')

    def test_official_service_taps_use_the_explicit_browser_login_scope(self):
        app = self._ktor_mobile_sources()
        self.assertIn('BrowserLoginScope.DIRECTORY_TAP', app)

    def test_destroying_a_window_does_not_log_out_the_account(self):
        source = (ROOT / 'client/src/ohosMain/kotlin/Host.kt').read_text()
        for marker in ('resetPhoneAccount', 'endPhoneSession', 'clearPhoneInbox', 'logoutCurrent'):
            self.assertNotIn(marker, source)

    def test_shared_download_and_share_surfaces(self):
        kotlin = ROOT / 'client/src/ohosMain/kotlin'
        host = ROOT / 'host/entry/src/main/ets/pages'
        files = (host / 'Files.ets').read_text()
        app = self._ktor_mobile_sources()
        study = (kotlin / 'Study.kt').read_text()
        self.assertIn('DownloadManagerScreen(', app)
        settings = (ROOT.parent / 'feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/SettingsHost.kt').read_text()
        self.assertIn('HAPTICS,', settings)
        self.assertIn('SCHEDULE_ATTENDANCE,', settings)
        host_kt = (kotlin / 'Host.kt').read_text()
        self.assertIn('KtorMobileApp(', host_kt)
        self.assertIn('platform = HarmonyMobilePlatform', host_kt)
        self.assertNotIn('MobileApplication(', host_kt)
        self.assertIn('AgentShareStore(', (kotlin / 'PhoneAgent.kt').read_text())
        self.assertNotIn('object ZyxfApi', study)
        for old in ('RemoteCommunicationKit', 'studyDownload', 'defaultFilePathUri', 'zyxf.top'):
            self.assertNotIn(old, files + study)

    def test_mobile_home_and_public_sources_are_shared(self):
        app = self._ktor_mobile_sources()
        android_main = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/main/MainScreen.kt').read_text()
        for code in (android_main, app):
            self.assertIn('MobileMainScreen(', code)
            for duplicated in ('ServiceSearchContent(', 'HomeTopActions(', 'HomeSettingsSheet('):
                self.assertNotIn(duplicated, code)
        self.assertIn('SchoolCalendarSourceCore(', (ROOT.parent / 'shared/data/src/jvmAndAndroidMain/kotlin/com/xjtu/toolbox/calendar/SchoolCalendarApi.kt').read_text())
        self.assertIn('SchoolCalendarSourceCore(', app)
        empty_room = (ROOT.parent / 'shared/data/src/commonMain/kotlin/com/xjtu/toolbox/emptyroom/AppEmptyRoomSource.kt').read_text()
        self.assertIn('RoomSource.CDN', empty_room)
        self.assertIn('RoomSource.DIRECT', empty_room)
        self.assertNotIn('parseRooms(', (ROOT / 'client/src/commonMain/kotlin/Campus.kt').read_text())

    def test_mobile_bulletins_share_startup_and_detail_without_a_second_http_path(self):
        kotlin = ROOT / 'client/src/ohosMain/kotlin'
        android_launch = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/main/LaunchNotices.kt').read_text()
        phone = self._ktor_mobile_sources()
        for host_src in (phone, android_launch):
            self.assertNotIn('BulletinRules.parsePayload(', host_src)
        for source in kotlin.glob('*.kt'):
            self.assertNotIn('BulletinFileRequest(', source.read_text(), source.name)

    def test_mobile_campus_routes_use_one_shared_screen_dispatcher(self):
        kotlin = ROOT / 'client/src/ohosMain/kotlin'
        app = self._ktor_mobile_sources()
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/nav/AppNavHost.kt').read_text()
        for host_src in (android, app):
            self.assertIn('MobileNavHost(', host_src)
            self.assertIn('TermReportScreen(', host_src)
        inbox = (kotlin / 'PhoneInbox.kt').read_text()
        self.assertNotIn('@Composable', inbox)
        self.assertNotIn('collectLmsDeadlines', inbox)
        self.assertIn('HomeStatsRefresher.refreshDue(', (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/home/HomeStats.kt').read_text())
        self.assertIn('loadLmsHome(', (ROOT.parent / 'data/src/commonMain/kotlin/com/xjtu/toolbox/home/SchoolHomeSources.kt').read_text())
        self.assertNotRegex(app, r'AppRoute[.](?:SchoolCourse|Faculty)\s+to\s+"')
        self.assertNotIn('CampusFacultyApi(', app)
        self.assertNotIn('CampusSchoolCourseApi(', app)

    def test_zero_miuix_in_harmony_and_ktor_mobile(self):
        miuix_pkg = 'top.yukonga.' + 'miuix'
        forbidden_modules = ('miuix-ui', 'miuix-glass', 'miuix-blur', 'miuix-preference', 'miuix-squircle', 'miuix.gradle.kts')
        for base in (ROOT, ROOT.parent / 'data/src/ktorMain'):
            if not base.exists():
                continue
            for path in base.rglob('*'):
                if not path.is_file():
                    continue
                parts = path.relative_to(base).parts
                if any(skip in parts for skip in ('.deps', 'build', 'oh_modules', '.hvigor', '.cxx', '__pycache__')):
                    continue
                if path.suffix in ('.kt', '.kts', '.py', '.sh', '.ets', '.json', '.json5', '.yml', '.yaml'):
                    text = path.read_text(errors='ignore')
                    if path.name == 'test_shell.py':
                        continue
                    rel = path.relative_to(ROOT.parent).as_posix()
                    for mod in forbidden_modules:
                        if rel == 'harmony/tools/ui-deps.sh' and mod == 'miuix-squircle':
                            continue
                        self.assertNotIn(mod, text, str(path))
                    # Only harmony/tests/build.gradle.kts may reference miuix-nav for compose-dzhz-ui PageRoute : NavKey.
                    if rel == 'harmony/tests/build.gradle.kts':
                        for line in text.splitlines():
                            if miuix_pkg in line:
                                self.assertIn('miuix-nav', line, str(path))
                    else:
                        self.assertNotIn(miuix_pkg, text, str(path))

    def test_harmony_shell_excludes_deleted_business_and_ui_files(self):
        kotlin = ROOT / 'client/src/ohosMain/kotlin'
        deleted = (
            'PhoneApp.kt', 'PhoneSourcesLms.kt', 'PhoneSources.kt', 'MorePages.kt',
            'KtorDirectory.kt', 'CampusHostsLibrary.kt', 'Schedule.kt', 'HomeSources.ohos.kt',
            'Match.ohos.kt', 'AgentAttendance.ohos.kt', 'CouponAgent.ohos.kt',
            'FacultyAgent.ohos.kt', 'FitnessAgent.ohos.kt', 'SchoolCourseAgent.ohos.kt',
            'ScheduleAgent.ohos.kt', 'TextbookAgent.ohos.kt', 'ZyxfAgent.ohos.kt',
            'Miuix.ohos.kt',
        )
        for name in deleted:
            self.assertFalse((kotlin / name).exists(), f'{name} must remain deleted from HarmonyOS shell')
        platform = (kotlin / 'HarmonyMobilePlatform.kt').read_text()
        self.assertNotIn('@Composable', platform)
        forbidden_screens = (
            'MobileHomePage(', 'ProfileTabContent(', 'MobileCampusPage', 'MobileSchedulePage(',
            'MobileLmsPage(', 'MobileSettingsPage(', 'MobileBrowserToolbar(', 'MobileSportsRunWebScreen(',
            'DownloadManagerScreen(', 'OfficialServicesDirectoryScreen(', 'MobileAccountManagerScreen(',
            'MobileCommunityPage(', 'MobileTextbookPage(', 'TermReportPage(',
        )
        for path in kotlin.glob('*.kt'):
            content = path.read_text()
            for marker in forbidden_screens:
                self.assertNotIn(marker, content, f'{path.name} must not compose shared screen {marker}')
