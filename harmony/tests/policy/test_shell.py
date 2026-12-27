from pathlib import Path
import subprocess
import tempfile
import re
import unittest
from check_shell import ROOT, REPORT_ARKTS, REPORT_KOTLIN, VIDEO_KOTLIN, VIDEO_ARKTS, findings, allowances, event_base, history_limit


class ShellChecks(unittest.TestCase):
    def test_shared_glass_lifetime(self):
        design = ROOT.parent / "shared/designsystem/src"
        seam = next(design.rglob("CouiGlassBarSeam.kt")).read_text()
        self.assertIn("val shell = rememberCouiPageBackdrop()", seam)
        self.assertIn("remember(shell) { shell.createBarBackdrop() }", seam)
        shell = (ROOT.parent / "core/src/commonMain/kotlin/com/xjtu/toolbox/shell/AppShell.kt").read_text()
        self.assertIn("if (showNavigation && layout.glassBarPresent) rememberCouiGlassBarBackdrop()", shell)
        for folder in [design, ROOT / "client/src/ohosMain/kotlin"]:
            for source in folder.rglob("CouiGlassBarSeam.*.kt"):
                self.assertNotIn("actual fun rememberCouiGlassBarBackdrop", source.read_text())


    def test_bottom_bar_uses_shared_slot_and_selection_binding(self):
        design = ROOT.parent / "shared/designsystem/src"
        common = next(design.rglob("CouiGlassBarSeam.kt")).read_text()
        self.assertIn("tabs[index].content(this, selected)", common)
        self.assertIn("onSelection = onTabSelected", common)
        for folder in [design, ROOT / "client/src/ohosMain/kotlin"]:
            for source in folder.rglob("CouiGlassBarSeam.*.kt"):
                self.assertNotIn("actual fun CouiGlassBottomBar", source.read_text())
        host = (ROOT / "client/src/ohosMain/kotlin/CouiEffectSupport.ohos.kt").read_text()
        skiko = (design / "skikoMain/kotlin/com/xjtu/toolbox/ui/glass/CouiGlassBarSeam.skiko.kt").read_text()
        for source in (host, skiko):
            for token in ("GlassTab", "selectedIndex", "AccessoryPull", "MobileGlassNavigation("):
                self.assertNotIn(token, source)

    def test_skiko_pages_use_one_renderer_and_only_a_platform_flag(self):
        design = ROOT.parent / 'shared/designsystem/src'
        host = (ROOT / 'client/src/ohosMain/kotlin/CouiEffectSupport.ohos.kt').read_text()
        self.assertEqual(host.strip().splitlines(), [
            'package com.xjtu.toolbox.ui.glass.coui', '',
            'actual val couiEffectsSupported: Boolean = true',
        ])
        skiko = (design / 'skikoMain/kotlin/com/xjtu/toolbox/ui/glass/CouiGlassBarSeam.skiko.kt').read_text()
        self.assertIn('actual fun couiGlassBarPlatformSupported(): Boolean = couiEffectsSupported', skiko)
        for platform, expected in (
            ('jvmMain', 'actual val couiEffectsSupported: Boolean get() = DesktopGraphics.accelerated'),
            ('wasmJsMain', 'actual val couiEffectsSupported: Boolean by lazy { hasHardwareWebGl() }'),
        ):
            flags = next((design / platform).rglob('CouiEffectSupport.*.kt')).read_text()
            self.assertIn(expected, flags)
        seam_backends = [path for path in design.rglob('*.kt') if 'actual fun couiGlassBarPlatformSupported(' in path.read_text()]
        self.assertCountEqual([path.relative_to(design).parts[0] for path in seam_backends], ['androidMain', 'skikoMain'])
        page_backends = [path for path in design.rglob('*.kt') if 'actual fun rememberCouiPageBackdrop(' in path.read_text()]
        self.assertEqual(page_backends, [])
        self.assertIn('fun rememberCouiPageBackdrop(', (design / 'commonMain/kotlin/com/xjtu/toolbox/ui/glass/CouiPageBackdrop.kt').read_text())

    def test_mobile_reader_keeps_local_books_outside_the_online_session(self):
        ktor_mobile = ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile'
        phone = (ktor_mobile / 'KtorMobileSession.kt').read_text()
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/nav/AppNavHost.kt').read_text()
        common = (ROOT.parent / 'feature/jiaocai/src/commonMain/kotlin/com/xjtu/toolbox/jiaocai/MobileTextbookPage.kt').read_text()
        for host in (phone, android):
            self.assertEqual(host.count('MobileTextbookReader('), 1)
            for call in ('Jiaocai1ReaderScreen(', 'LocalPdfJiaocai1Source(', 'isLocalPdfSsno('):
                self.assertNotIn(call, host)
        self.assertIn('if (local) reader(null) else withLibrary(reader)', common)
        self.assertIn('onOpenPageTools = if (local) localPageTools else null', common)
        self.assertIn('ssno = route.ssno, fallbackTitle = route.title', common)
        self.assertEqual(phone.count('accounts.textbookLibrary('), 1)

    def test_mobile_qr_entries_share_the_session_boundary(self):
        ktor_mobile = ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile'
        phone = (ktor_mobile / 'KtorMobileSession.kt').read_text()
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/qrlogin/QrLoginScreen.kt').read_text()
        common = (ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/qrlogin/MobileQrLoginScreen.kt').read_text()
        for host in (phone, android):
            self.assertEqual(host.count('MobileQrLoginScreen('), 1)
            self.assertEqual(host.count('.qrTransport('), 1)
        self.assertIn('key(epoch, username, sessionKey)', common)
        self.assertIn('if (sessionKey == null) null else transport()', common)
        self.assertIn('homeAccount?.takeIf { homeReady }', phone.split('val scanner:', 1)[1].split('MobileQrLoginScreen(', 1)[0])
        self.assertRegex(phone, r'scan = \{\s+scanner\(::back\)')
        self.assertIn('scanner = scanner,', phone)

    def test_chat_full_window_overlays_belong_to_the_shared_mobile_page(self):
        android = ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/main'
        ktor_mobile = ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile'
        phone = (ktor_mobile / 'KtorMobileSession.kt').read_text()
        common = (ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileStandalonePage.kt').read_text()
        for host in (phone, (android / 'BarPages.kt').read_text()):
            self.assertIn('MobileAgentPage(', host)
            self.assertIn('MobileAgentScreen(', host)
            self.assertIn('header = header', host)
            self.assertNotIn('AgentOverlays()', host)
        screen = (ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileAgentScreen.kt').read_text()
        for binding in ('overlays = header.overlays', 'PidaiHero(', 'PokeWhisper(', 'MobilePidaiAppearancePanel('):
            self.assertIn(binding, screen)
        page = common.split('fun MobileAgentPage(', 1)[1].split('class ScheduleHeader', 1)[0]
        self.assertLess(page.index('MobileStandalonePage('), page.index('header.overlays.Content()'))
        self.assertIn('if (!inHoverPanel) BackButton(onBack)', page)

    def test_mobile_schedule_and_accounts_use_the_shared_entry(self):
        android = ROOT.parent / 'app/src/main/java/com/xjtu/toolbox'
        ktor_mobile = ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile'
        phone = (ktor_mobile / 'KtorMobileSession.kt').read_text()
        for code in (phone, (android / 'main/MainScreen.kt').read_text()):
            self.assertIn('MobileSchedulePage(', code)
            self.assertNotIn('ScheduleScreen(', code)
        for code in (phone, (android / 'nav/AppNavHost.kt').read_text()):
            self.assertIn('MobileAccountManagerScreen(', code)
            self.assertNotRegex(code, r'\bAccountManagerScreen\(')
            self.assertNotIn('canManageRealAccounts =', code)
        common = (ROOT.parent / 'feature/account/src/commonMain/kotlin/com/xjtu/toolbox/account/AccountManagerScreen.kt').read_text()
        self.assertIn('val allowChanges = storageReady && !demo', common)
        self.assertIn('canAddAccount = allowChanges', common)
        self.assertIn('canManageRealAccounts = allowChanges', common)
        self.assertIn('onOpenSettings = if (hasCredentials) null else onOpenSettings', common)

    def test_shared_mobile_root_cannot_be_replaced_by_a_host_lambda(self):
        for code in ('val hidden = { AppShell(nav) }', 'NavDisplay(stack) {}',
                     'internal val page: @Composable () -> Unit = {}',
                     'when { current is AppRoute.Lms -> Unit }'):
            self.assertTrue(list(findings('other.kt', code)), code)
        main = ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/main'
        android = ROOT.parent / 'app/src/main/java/com/xjtu/toolbox'
        single = (main / 'MobileApplication.kt').read_text()
        phone = (ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobileSession.kt').read_text()
        self.assertFalse((ROOT / 'client/src/ohosMain/kotlin/PhoneApp.kt').exists())
        self.assertNotIn('fun PhoneApp(', phone)
        self.assertNotIn('when (destination)', phone)
        self.assertNotIn('MobilePageCatalog', phone)
        self.assertIn('content.pages.Content(route)', single)
        for mobile in (single, (android / 'main/MainScreen.kt').read_text()):
            self.assertIn('MobileMainShell(', mobile)
            self.assertNotIn('MainTopBar(', mobile)
        self.assertIn('MainTopBar(', (main / 'MobileMainShell.kt').read_text())
        self.assertIn('page.target == ShellTarget.App(AppRoute.Agent)', single)
        self.assertIn('savedTabs.SaveableStateProvider("page:agent"', single)

    def test_all_mobile_routes_registered_once_at_the_shared_source(self):
        main = ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/main'
        routes = (ROOT.parent / 'shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/nav/AppRoute.kt').read_text()
        definitions = re.findall(r'@Serializable\s+data (?:object|class) (\w+)', routes)
        catalog = (main / 'MobilePageCatalog.kt').read_text()
        entries = re.findall(r'(?:page<|game\()AppRoute\.(\w+)', catalog)
        # SchoolLinks is Android-only (registered in AppNavHost.kt) to avoid an unused HarmonyOS route slot.
        self.assertCountEqual(definitions, entries + ['Main', 'PaymentCode', 'SchoolLinks'])
        self.assertEqual(len(entries), len(set(entries)))
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/nav/AppNavHost.kt').read_text()
        self.assertIn('MobilePageCatalog.install(', android)
        self.assertIn('entry<AppRoute.SchoolLinks>', android)
        self.assertNotIn('page<AppRoute.', android)
        for route in ('Browser', 'Jiaocai1Reader', 'TermReport'):
            self.assertIn(f'page<AppRoute.{route}>(disableSwipe = true)', catalog)
        self.assertIn('page<T>(destination.disableSwipe)', catalog)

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

    def test_event_base_for_pr_push_and_manual_build(self):
        self.assertEqual(event_base({'pull_request': {'base': {'sha': 'b' * 40}}, 'before': 'a' * 40}), 'b' * 40)
        self.assertEqual(event_base({'before': 'a' * 40}), 'a' * 40)
        self.assertEqual(event_base({'inputs': {}}), '')
        with self.assertRaises(KeyError):
            event_base({'pull_request': {'base': {}}})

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
            commit(name, '2 a ArkUI Button')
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
        ktor_mobile = ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile'
        phone = (ktor_mobile / 'KtorMobileSession.kt').read_text()
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/termreport/TermReportMusic.kt').read_text()
        audio = (mobile / 'PublicAudio.ohos.kt').read_text()
        shared = (ROOT.parent / 'data/src/reportMain/kotlin/com/xjtu/toolbox/termreport/ReportMusic.kt').read_text()
        for adapter in (phone, android, audio, (ROOT / REPORT_ARKTS).read_text()):
            self.assertNotIn('music.163.com', adapter)
            self.assertNotIn('music.126.net', adapter)
        self.assertIn('music.163.com', shared)
        self.assertIn('ReportMusic(', android)
        self.assertIn('ReportMusic(', phone)
        self.assertNotIn('music = null', phone)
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
        self.assertIn('fun ProfileLoginCard(', sources)

    def test_production_host_wires_shared_accounts_and_never_requests_browser_login(self):
        kotlin = ROOT / 'client/src/ohosMain/kotlin'
        ktor_mobile = ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile'
        app = '\n'.join((ktor_mobile / name).read_text() for name in (
            'KtorMobileSession.kt', 'KtorMobileHomeWiring.kt', 'KtorCampusPagesWiring.kt',
        ))
        self.assertIn('AccountManagerScreen(', app)
        self.assertIn('accountManager = accounts', app)
        self.assertIn('MfaDialogHost(accounts.mfa)', app)
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/profile/ProfileTab.kt').read_text()
        shared = (ROOT.parent / 'feature/account/src/commonMain/kotlin/com/xjtu/toolbox/account/ProfileTabContent.kt').read_text()
        self.assertFalse((kotlin / 'PhoneProfile.kt').exists())
        for source in (android, app):
            self.assertIn('ProfileTabContent(', source)
            self.assertNotIn('ProfileLoginCard(', source)
        self.assertIn('ProfileLoginCard(', shared)
        self.assertIn('SettingsColors.', shared)
        self.assertNotIn('ProfileMenuColors', shared)
        for source in (app, (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/home/AppHomeHost.kt').read_text()):
            self.assertIn('rememberMobileHome(', source)
            self.assertIn('rememberMobileDashboard(', source)
            self.assertNotIn('PhoneHome(', source)
            self.assertNotIn('object : MobileHomeEntry(', source)
            self.assertNotIn('override fun onOpenLink(', source)
        mobile_home = (ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/home/MobileHomeEntry.kt').read_text()
        self.assertIn('object : MobileHomeEntry(', mobile_home)
        self.assertIn('MobileHomeSummary.glances(', mobile_home)
        android_gate = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/main/LoginGate.kt').read_text()
        common = ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/main'
        gate = (common / 'MobileRouteEntry.kt').read_text()
        self.assertIn('route?.mobileRouteGate(', gate)
        self.assertIn('gate.showsContent(login.hasCredentials(), online)', gate)
        self.assertIn('SharedLoginGate(', (common / 'MobilePaymentOverlay.kt').read_text())
        for source in (app, android_gate):
            self.assertEqual(1, source.count('MobileLoginSession('))
            self.assertEqual(1, source.count('MobilePaymentOverlay('))
            self.assertNotIn('SharedLoginGate(', source)
            self.assertNotIn('SiteLoginGate(', source)
        self.assertIn('accounts.mfa.awaitingMfaInput', app)
        self.assertIn('accounts.siteLogin(', app)
        self.assertNotRegex(app, r'loginProgress\s*=\s*\d')
        router = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/main/AppRouter.kt').read_text()
        for source in (router, app):
            self.assertIn('navigator.openMobileRoute(', source)
        self.assertIn('mobileRoutePolicy.open(', gate)
        self.assertIn('land(tabs, destination, asPage, showPayment)', gate)
        self.assertNotIn('mutableStateListOf<ShellTarget>', app)
        host = (ROOT / 'host/entry/src/main/ets/pages/Index.ets').read_text()
        for marker in ('完成登录', 'WebCookieManager.fetchCookie', 'requestBody(', "case 'login'", "case 'http'"):
            self.assertNotIn(marker, host)
        for file in kotlin.glob('*.kt'):
            self.assertNotRegex(file.read_text(), r'(?:Host\.call|browse)\(\s*"(?:login|http)"|accountManager\s*=\s*null')

    def test_official_service_taps_use_the_explicit_browser_login_scope(self):
        app = (ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobileSession.kt').read_text()
        official = app.split('official = {', 1)[1].split('},\n                        lms = {', 1)[0]
        self.assertIn('directory.browserSession(destination, BrowserLoginScope.DIRECTORY_TAP)', official)

    def test_destroying_a_window_does_not_log_out_the_account(self):
        source = (ROOT / 'client/src/ohosMain/kotlin/Host.kt').read_text()
        for marker in ('resetPhoneAccount', 'endPhoneSession', 'clearPhoneInbox', 'logoutCurrent'):
            self.assertNotIn(marker, source)

    def test_shared_download_and_share_surfaces(self):
        kotlin = ROOT / 'client/src/ohosMain/kotlin'
        ktor_data = ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox'
        host = ROOT / 'host/entry/src/main/ets/pages'
        files = (host / 'Files.ets').read_text()
        app = (ktor_data / 'mobile/KtorMobileSession.kt').read_text()
        ktor_settings = (ktor_data / 'mobile/KtorMobileSettings.kt').read_text()
        study = (kotlin / 'Study.kt').read_text()
        self.assertIn('DownloadManagerScreen(', app)
        self.assertIn('focusFileUri = current.focusFileUri', app)
        self.assertIn('agent.receiveSharedText(', app)
        settings = (ROOT.parent / 'feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/SettingsHost.kt').read_text()
        apk_settings = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/settings/AppSettings.kt').read_text()
        for host_src in (ktor_settings, apk_settings):
            self.assertIn(': MobileSettingsHost {', host_src)
            self.assertNotIn('override val honoredRows', host_src)
            self.assertNotRegex(host_src, r'override\s+val\s+changelog\b')
        self.assertIn('get() = ChangelogSource.entries', settings)
        self.assertIn('SettingsRow.entries.filterTo', settings)
        self.assertIn('HAPTICS,', settings)
        self.assertIn('SCHEDULE_ATTENDANCE,', settings)
        schedule = (ktor_data / 'schedule/KtorScheduleHost.kt').read_text()
        self.assertIn(': MobileScheduleHost,', schedule)
        self.assertIn('accounts.courseLinks(', schedule)
        self.assertIn('ScheduleCapability.ATTENDANCE', schedule)
        self.assertIn('ScheduleCapability.LMS_LINK', schedule)
        shared_root = (ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileAppRoot.kt').read_text()
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/main/AppRoot.kt').read_text()
        self.assertIn('LocalIsWideLayout provides calculateIsWideLayout()', shared_root)
        self.assertIn('rememberNavBackStack<AppRoute>', shared_root)
        shared_root_path = ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/main'
        window = (shared_root_path / 'MobileApplication.kt').read_text()
        host_kt = (kotlin / 'Host.kt').read_text()
        self.assertIn('MobileApplication(', host_kt)
        self.assertIn('ktorMobileSession(HarmonyMobilePlatform', host_kt)
        self.assertIn('MobileSession(', app)
        for host_src in (android, window):
            for entry in ('MobileAppRoot(', 'MobileWindow(', 'FirstRunLogin(', 'mobileAgreementAccepted('):
                self.assertIn(entry, host_src)
            self.assertNotIn('rememberNavBackStack', host_src)
        self.assertIn('AgentShareStore(', (kotlin / 'PhoneAgent.kt').read_text())
        self.assertNotIn('object ZyxfApi', study)
        for old in ('RemoteCommunicationKit', 'studyDownload', 'defaultFilePathUri', 'zyxf.top'):
            self.assertNotIn(old, files + study)

    def test_mobile_home_and_public_sources_are_shared(self):
        ktor_mobile = ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile'
        app = ROOT.parent / 'app/src/main/java/com/xjtu/toolbox'
        for entry in [app / 'main/MainScreen.kt', ktor_mobile / 'KtorMobileHomeWiring.kt']:
            code = entry.read_text()
            self.assertIn('MobileHomePage(', code)
            for duplicated in ('ServiceSearchContent(', 'HomeTopActions(', 'HomeSettingsSheet('):
                self.assertNotIn(duplicated, code)
        for entry in [ROOT.parent / 'shared/data/src/jvmAndAndroidMain/kotlin/com/xjtu/toolbox/calendar/SchoolCalendarApi.kt', ktor_mobile / 'KtorPublicFeeds.kt']:
            self.assertIn('SchoolCalendarSourceCore(', entry.read_text())
        self.assertIn('CdnRoomSource(', (ROOT.parent / 'shared/data/src/jvmAndAndroidMain/kotlin/com/xjtu/toolbox/emptyroom/AppEmptyRoomSource.kt').read_text())
        self.assertIn('publicRoomSource(', (ktor_mobile / 'KtorPublicFeeds.kt').read_text())
        self.assertNotIn('parseRooms(', (ROOT / 'client/src/commonMain/kotlin/Campus.kt').read_text())

    def test_mobile_bulletins_share_startup_and_detail_without_a_second_http_path(self):
        kotlin = ROOT / 'client/src/ohosMain/kotlin'
        android = ROOT.parent / 'app/src/main/java/com/xjtu/toolbox'
        phone = (ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobileSession.kt').read_text()
        shared = (ROOT.parent / 'data/src/commonMain/kotlin/com/xjtu/toolbox/bulletin/MobileBulletins.kt').read_text()
        for host_src in (phone, (android / 'main/LaunchNotices.kt').read_text()):
            self.assertIn('MobileBulletins(', host_src)
            self.assertNotIn('BulletinRules.parsePayload(', host_src)
        for host_src in (phone, (android / 'nav/AppNavHost.kt').read_text()):
            self.assertIn('MobileBulletinDetail(', host_src)
            self.assertNotIn('NoticeDetailScreen(', host_src)
        for source in kotlin.glob('*.kt'):
            self.assertNotIn('BulletinFileRequest(', source.read_text(), source.name)
        detail = phone.split('bulletin = { current ->', 1)[1].split('schedule = {', 1)[0]
        self.assertIn('LocalUriHandler provides links', detail)
        self.assertIn('openBrowser(AppRoute.Browser(it), staticLink = true)', detail)
        self.assertIn('BulletinFeed.absorbInboxClears(', shared)
        self.assertIn('BulletinLaunchDialog(', shared)

    def test_mobile_campus_routes_use_one_shared_screen_dispatcher(self):
        kotlin = ROOT / 'client/src/ohosMain/kotlin'
        ktor_mobile = ROOT.parent / 'data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile'
        app = (ktor_mobile / 'KtorMobileSession.kt').read_text() + (ktor_mobile / 'KtorCampusPagesWiring.kt').read_text()
        pages = (ktor_mobile / 'KtorPublicFeeds.kt').read_text()
        shared = (ROOT.parent / 'data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt').read_text()
        android = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/nav/AppNavHost.kt').read_text()
        for host_src in (android, app):
            self.assertIn('MobileCampusPage.pages.getValue(', host_src)
        routes = re.findall(r'\b[A-Z_]+\(AppRoute\.(\w+)\)', shared)
        self.assertGreaterEqual(len(routes), 24)
        self.assertIn('Library', routes)
        self.assertIn('binding.MobileLibraryPage(onBack)', shared)
        for mobile in (android, app):
            self.assertNotIn('MobileLibraryPage(', mobile)
            self.assertIn('MobileLmsPage(', mobile)
        bar = (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/main/MainScreen.kt').read_text()
        main = ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/main'
        window = (main / 'MobileApplication.kt').read_text()
        catalog = (main / 'MobilePageCatalog.kt').read_text()
        for mobile in (android, window, bar):
            self.assertIn('MobileRouteContent(', mobile)
            self.assertNotIn('mobileRouteGate(', mobile)
            self.assertNotIn('gate.showsContent(', mobile)
        self.assertCountEqual(routes, re.findall(r'page<AppRoute\.(\w+)> \{ campus\(it\) \}', catalog))
        for route in routes:
            self.assertNotIn(f'current == AppRoute.{route} ->', app)
        self.assertIn('glass = LocalGlassStyle.current', shared)
        self.assertIn('onOpenCoupon = { onNavigate(AppRoute.Coupon) }', shared)
        inbox = (kotlin / 'PhoneInbox.kt').read_text()
        self.assertNotIn('@Composable', inbox)
        self.assertNotIn('collectLmsDeadlines', inbox)
        self.assertIn('loadLmsHome(', app)
        self.assertIn('loadLmsHome(', (ROOT.parent / 'app/src/main/java/com/xjtu/toolbox/home/HomeStatsRefresher.kt').read_text())
        for screen in ('StudentInfoContent', 'MobileMatchScreen', 'MobileInboxPage', 'CampusCardScreen', 'AttendanceScreen', 'MobileJudgeScreen', 'SsActivityScreen', 'IclassfaceScreen', 'MobileVenuePage', 'JwappScoreScreen', 'TranscriptScreen', 'DegreeScreen', 'CouponScreen',
                       'SchoolCourseScreen', 'SchoolCalendarScreen', 'CertificatesScreen',
                       'TipsScreen', 'WebVpnConverterScreen', 'FacultyScreen', 'BusScreen', 'YellowPageScreen', 'NotificationScreen', 'EmptyRoomScreen'):
            self.assertIn(screen + '(', shared)
            self.assertNotIn(screen + '(', pages + app + android)
        self.assertNotIn('moreRoutes', app + pages)
        self.assertIn('FacultyPhotoContent(', app)
        self.assertNotRegex(app + pages, r'AppRoute[.](?:SchoolCourse|Faculty)\s+to\s+"')
        self.assertNotIn('CampusFacultyApi(', app + pages)
        self.assertNotIn('CampusSchoolCourseApi(', app + pages)

    def test_harmony_shell_excludes_deleted_business_and_ui_files(self):
        kotlin = ROOT / 'client/src/ohosMain/kotlin'
        deleted = (
            'PhoneApp.kt', 'PhoneSourcesLms.kt', 'PhoneSources.kt', 'MorePages.kt',
            'KtorDirectory.kt', 'CampusHostsLibrary.kt', 'Schedule.kt', 'HomeSources.ohos.kt',
            'Match.ohos.kt', 'AgentAttendance.ohos.kt', 'CouponAgent.ohos.kt',
            'FacultyAgent.ohos.kt', 'FitnessAgent.ohos.kt', 'SchoolCourseAgent.ohos.kt',
            'ScheduleAgent.ohos.kt', 'TextbookAgent.ohos.kt', 'ZyxfAgent.ohos.kt',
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
