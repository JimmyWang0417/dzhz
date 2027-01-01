import hashlib
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from unittest.mock import Mock, patch
from xml.etree import ElementTree
from xml.parsers import expat

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'tools'))
import smoke


PAGES = {
    'home': ('首页', '我的', '日程', '常用功能'),
    'profile': ('首页', '设置', '登录以使用全部功能', '统一身份认证',
                '用学号（或手机号）和统一认证密码登录', '学号 / 手机号', '密码', '登录'),
    'settings': ('设置', '外观', '返回'),
    'schedule': ('日程', '首页', '查看学校课表需要登录', '去登录'),
    'accounts': ('账号管理', '当前账号', '未登录', '已保存 0', '还没有保存账号', '新增账号', '添加账号'),
    'add': ('添加账号', '学号 / 手机号', '密码', '登录并添加', '取消'),
}
TRANSITIONS = {
    ('home', '日程'): 'schedule', ('schedule', '去登录'): 'accounts',
    ('accounts', 'Back'): 'schedule', ('schedule', '首页'): 'home',
    ('home', '我的'): 'profile', ('profile', '设置'): 'settings',
    ('settings', 'Back'): 'profile', ('profile', '首页'): 'home',
    ('accounts', '添加账号'): 'add', ('add', '取消'): 'accounts',
}


class SyntheticEmulator:
    """Feed the real script UI trees and reject any tap outside the guest sequence."""

    def __init__(self, platform, pages):
        self.android = platform == 'android'
        self.pages = pages
        self.page = 'home'
        self.actions = []
        self.dumps = set()
        self.images = []

    def tree(self):
        labels = self.pages[self.page]
        if self.android:
            root = ElementTree.Element('hierarchy')
            for index, label in enumerate(labels):
                ElementTree.SubElement(root, 'node', {
                    'content-desc' if label in ('设置', '新增账号') else 'text': label,
                    'bounds': f'[0,{index * 20}][40,{index * 20 + 20}]',
                })
            return ElementTree.tostring(root, encoding='unicode')
        return json.dumps({'children': [{'attributes': {
            'description' if label in ('设置', '新增账号') else 'text': label,
            'bounds': f'[0,{index * 20}][40,{index * 20 + 20}]',
        }} for index, label in enumerate(labels)]})

    def run(self, command, **kwargs):
        if self.android:
            assert command[:5] == ['adb', '-H', '127.0.0.1', '-s', 'emulator-5554'], command
            parts = command[5:]
        else:
            assert command[:3] == ['hdc', '-t', '127.0.0.1:15555'], command
            parts = command[3:]
        stdout = ''
        if parts[:2] == ['shell', 'am'] or parts[:2] == ['shell', 'aa']:
            assert parts[2] in ('force-stop', 'start'), parts
        elif parts[:3] in (['shell', 'uiautomator', 'dump'], ['shell', 'uitest', 'dumpLayout']):
            self.dumps.add(parts[-1])
        elif parts[:2] in (['exec-out', 'cat'], ['shell', 'cat']):
            assert parts[-1] in self.dumps, parts
            stdout = self.tree()
        elif parts[:3] == ['shell', 'rm', '-f']:
            self.dumps.discard(parts[-1])
        elif parts[:3] == ['shell', 'input', 'tap'] or parts[:4] == ['shell', 'uitest', 'uiInput', 'click']:
            assert parts[-2] == '20', parts
            self.act(self.pages[self.page][int(parts[-1]) // 20])
        elif parts in (['shell', 'input', 'keyevent', '4'], ['shell', 'uitest', 'uiInput', 'keyEvent', 'Back']):
            self.act('Back')
        elif parts[:2] == ['shell', 'snapshot_display']:
            self.images.append(self.page)
        elif parts[:2] == ['file', 'recv'] and parts[2].endswith('.jpeg'):
            Path(parts[-1]).write_bytes(b'synthetic image')
        else:
            raise AssertionError(parts)
        return subprocess.CompletedProcess(command, 0, stdout=stdout)

    def act(self, label):
        transition = self.page, label
        self.page = TRANSITIONS[transition]
        self.actions.append(transition)


class VerifiedInstallTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.folder = root / 'build/actions/42/arm64-v8a'
        self.folder.mkdir(parents=True)
        self.hap = self.folder / 'dzhz-arm64-v8a-unsigned.hap'
        self.hap.write_bytes(b'fixture')
        self.source = self.folder / 'source.txt'
        self.source.write_text('source=fixture/dzhz@' + 'a'*40 +
                               '\nabi=arm64-v8a\nsigning=unsigned\nrun=https://github.com/fixture/dzhz/actions/runs/42'
                               '\nversionName=1.0\nversionCode=1\n')
        self.report = self.folder / 'verified.txt'
        self.report.write_bytes(b'ELF identity')
        self.hash_files()
        root_patch = patch.object(smoke, 'ROOT', root)
        root_patch.start()
        self.addCleanup(root_patch.stop)

    def hash_files(self):
        (self.folder / 'SHA256SUMS.sha256').write_text(''.join(
            f'{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n'
            for p in (self.hap, self.source, self.report)))

    def test_reject_wrong_abi_even_with_current_hashes_and_phone_filename(self):
        self.source.write_text(self.source.read_text().replace('abi=arm64-v8a', 'abi=wrong'))
        self.hash_files()
        with patch.object(smoke.subprocess, 'check_output', return_value='a'*40) as command:
            with self.assertRaisesRegex(ValueError, 'ARM64'):
                smoke.verified_phone_hap('42')
            self.assertEqual(command.call_count, 1)

    def test_current_run_and_report_only(self):
        with patch.object(smoke.subprocess, 'check_output', side_effect=['a'*40, b'ELF identity']):
            self.assertEqual(smoke.verified_phone_hap('42'), self.hap)
        with patch.object(smoke.subprocess, 'check_output', side_effect=['a'*40, b'other library']):
            with self.assertRaisesRegex(ValueError, 'identity'):
                smoke.verified_phone_hap('42')

    def test_old_checkout_and_mixed_files_stop_before_verification(self):
        with patch.object(smoke.subprocess, 'check_output', return_value='b'*40) as command:
            with self.assertRaisesRegex(ValueError, 'current checkout'):
                smoke.verified_phone_hap('42')
            self.assertEqual(command.call_count, 1)
        self.hap.write_bytes(b'old staging file')
        with patch.object(smoke.subprocess, 'check_output', return_value='a'*40):
            with self.assertRaisesRegex(ValueError, 'checksum'):
                smoke.verified_phone_hap('42')

    def test_untrusted_run_path_is_rejected(self):
        for run in ('../42', '/42', '1/2', '0'):
            with self.assertRaises(ValueError):
                smoke.verified_phone_hap(run)


class GuestSmokeTest(unittest.TestCase):
    def test_android_layout_accepts_nodes_but_rejects_document_types(self):
        self.assertEqual(smoke.android_nodes('<hierarchy><node text="demo"/></hierarchy>'), [{'text': 'demo'}])
        for raw in ('<!DOCTYPE hierarchy><hierarchy/>', '<hierarchy><node/>'):
            with self.subTest(raw=raw), self.assertRaises(expat.ExpatError):
                smoke.android_nodes(raw)

    @patch.object(smoke.time, 'sleep')
    def test_guest_links_preserve_screen_and_distinguish_unobserved_toast(self, _):
        ui = Mock()
        ui.pid.return_value = '123'
        ui.controls.return_value = {'CampusTest': (1, 1), '发送': (2, 2)}
        with redirect_stdout(io.StringIO()) as capture:
            smoke.check_guest_deep_links(ui)
        self.assertEqual(ui.start.call_count, 5)
        self.assertEqual(capture.getvalue().count('UNVERIFIED system login notice'), 5)
        ui.controls.return_value['请先登录后使用校园卡'] = (3, 3)
        with self.assertRaisesRegex(RuntimeError, 'Unexpected authentication notice'):
            smoke.check_guest_deep_links(ui)
        ui.controls.return_value = {'请先在「我的」里登录校园账号': (3, 3)}
        with self.assertRaisesRegex(RuntimeError, 'Unexpected guest login screen'):
            smoke.check_guest_deep_links(ui)
        ui.controls.return_value = {'常用功能': (1, 1)}
        with self.assertRaisesRegex(RuntimeError, 'displaced guest draft'):
            smoke.check_guest_deep_links(ui)

    def exercise(self, platform, changed=None, *, mismatch=None, launch_flag=None):
        emulator = SyntheticEmulator(platform, PAGES | (changed or {}))
        if launch_flag in ('--onboarding', '--login-page'):
            emulator.page = 'accounts'
        serial = 'emulator-5554' if emulator.android else '127.0.0.1:15555'
        with tempfile.TemporaryDirectory() as output, redirect_stdout(io.StringIO()) as log:
            args = ['--platform', platform, '--device', serial, '--adb', 'adb', '--hdc', 'hdc',
                    '--output', output]
            if launch_flag:
                args.append(launch_flag)
            with patch.object(smoke.subprocess, 'run', side_effect=emulator.run), patch.object(smoke.time, 'sleep'):
                with patch.object(smoke.time, 'monotonic', side_effect=range(0, 10000, 10)):
                    if mismatch:
                        with self.assertRaisesRegex(RuntimeError, mismatch):
                            smoke.main(args)
                    else:
                        smoke.main(args)
            self.assertFalse(emulator.dumps)
            if mismatch:
                self.assertEqual(emulator.images, [])
                self.assertFalse(list(Path(output).iterdir()))
                self.assertNotIn('PASS', log.getvalue())
        return emulator

    def test_webvpn_uses_a_synthetic_site_and_never_opens_it(self):
        ui = Mock()
        ui.find.return_value = (400, 1520)
        ui.locate.return_value = (400, 730)
        page = {'网址转换': (1, 1), '校内网址（如 kq.xjtu.edu.cn/）': (20, 40),
                '转换': (4, 4), 'WebVPN → 原始': (8, 8)}
        expected = 'https://webvpn.xjtu.edu.cn/https/77726476706e69737468656265737421fae05988692862446b468ca88d1b203b/'
        ui.controls.side_effect = [page, {'转换结果': (5, 5), expected: (6, 6), '用 WebVPN 打开': (7, 7)}]
        smoke.check_webvpn(ui)
        ui.click.assert_called_once_with('转换')
        ui.command.assert_called_once_with('shell', 'uitest', 'uiInput', 'inputText', 20, 40, 'jwxt.xjtu.edu.cn/')
        ui.snapshot.assert_not_called()

    def test_webvpn_does_not_accept_stale_or_incorrect_output(self):
        page = {'网址转换': (1, 1), '校内网址（如 kq.xjtu.edu.cn/）': (20, 40),
                '转换': (4, 4), 'WebVPN → 原始': (8, 8)}
        wrong = {'转换结果': (5, 5), 'https://example.org/': (6, 6), '用 WebVPN 打开': (7, 7)}
        for stale in (True, False):
            with self.subTest(stale=stale):
                ui = Mock()
                ui.find.return_value = (400, 1520)
                ui.locate.return_value = (400, 730)
                ui.controls.side_effect = [dict(page, **wrong) if stale else page] + [wrong] * 100
                with patch.object(smoke.time, 'sleep'), patch.object(smoke.time, 'monotonic', side_effect=range(1000)):
                    with self.assertRaisesRegex(RuntimeError, 'already contains' if stale else 'WebVPN local output'):
                        smoke.check_webvpn(ui)
                if stale:
                    ui.command.assert_not_called()
                    ui.click.assert_not_called()
                else:
                    ui.click.assert_called_once_with('转换')

    def test_webvpn_fails_before_typing_if_the_tile_opens_a_website(self):
        ui = Mock()
        ui.find.return_value = (400, 1520)
        ui.locate.return_value = (400, 730)
        ui.controls.return_value = {'WebVPN': (1, 1), '返回': (2, 2)}
        with patch.object(smoke.time, 'sleep'), patch.object(smoke.time, 'monotonic', side_effect=range(0, 1000, 10)):
            with self.assertRaisesRegex(RuntimeError, 'WebVPN converter'):
                smoke.check_webvpn(ui)
        ui.command.assert_not_called()
        ui.click.assert_not_called()

    def test_faculty_sheet_requires_visible_content_and_one_back_to_dismiss(self):
        ui = Mock()
        ui.find.return_value = (400, 1520)
        ui.locate.return_value = (400, 730)
        page = {'搜索教师姓名': (1, 1), '职称': (2, 2)}
        ui.controls.side_effect = [page, {'不限': (3, 3), '筛选': (4, 4)}, page, {'首页': (5, 5), '我的': (6, 6)}]
        smoke.check_faculty_sheet(ui)
        self.assertEqual(ui.back.call_count, 2)
        self.assertEqual([c.args[0] for c in ui.tap.call_args_list], [(400, 730), (2, 2)])
        ui.snapshot.assert_not_called()

    def test_faculty_dim_layer_without_options_is_not_a_sheet(self):
        ui = Mock()
        ui.find.return_value = (400, 1520)
        ui.locate.return_value = (400, 730)
        ui.controls.return_value = {'搜索教师姓名': (1, 1), '职称': (2, 2)}
        with patch.object(smoke.time, 'sleep'), patch.object(smoke.time, 'monotonic', side_effect=range(0, 1000, 10)):
            with self.assertRaisesRegex(RuntimeError, 'faculty rank sheet.*不限'):
                smoke.check_faculty_sheet(ui)
        ui.back.assert_not_called()
        ui.snapshot.assert_not_called()

    def test_cold_draft_reopens_from_schedule_and_never_sends(self):
        ui = Mock()
        ui.pid.side_effect = ['11', '12', '12']
        draft = {'GuestTestDraft': (3, 4), '发送': (5, 6), '返回': (1, 1)}
        tabs = {'首页': (2, 2), '日程': (3, 3), '小岱助手': (4, 4), '重试': (5, 5)}
        ui.controls.side_effect = [draft, tabs, draft]
        smoke.check_cold_draft(ui)
        ui.start.assert_called_once_with('xjtu://agent?q=GuestTestDraft')
        ui.back.assert_called_once_with()
        ui.tap.assert_called_once_with(tabs['小岱助手'])
        ui.snapshot.assert_not_called()

    def test_harmony_settings_need_no_decorative_title(self):
        self.exercise('harmony', {'settings': ('外观', '返回')})

    def test_harmony_schedule_login_opens_empty_accounts_without_decorative_text(self):
        controls = ('当前账号', '未登录', '还没有保存账号', '新增账号', '添加账号')
        emulator = self.exercise('harmony', {'accounts': controls})
        self.assertEqual(emulator.actions[1:3], [('schedule', '去登录'), ('accounts', 'Back')])

    def test_native_guest_sequence(self):
        emulator = self.exercise('harmony')
        self.assertEqual(emulator.actions, list(TRANSITIONS)[:8])
        self.assertEqual(emulator.images, ['home'])

    def test_onboarding_checks_open_dialog_without_starting_from_schedule(self):
        emulator = self.exercise('harmony', launch_flag='--onboarding')
        self.assertEqual(emulator.actions, list(TRANSITIONS)[8:])
        self.assertEqual(emulator.images, [])

    def test_tab_wins_over_same_named_tile_and_text(self):
        controls = smoke.visible_controls([
            {'type': kind, 'text': '日程', 'bounds': bounds}
            for kind, bounds in [('Button', '[0,0][100,60]'), ('Tab', '[100,200][140,260]'),
                                 ('Text', '[0,0][10,10]')]
        ])
        self.assertEqual(controls['日程'], (120, 230))

    def test_guest_schedule_rejects_retry_and_legacy_shortcuts(self):
        for marker in ('重试', '登录教务', '登录教务后同步课程与考试', '还没有课表'):
            emulator = self.exercise('harmony', {'schedule': PAGES['schedule'] + (marker,)},
                                     mismatch='guest schedule.*' + marker)
            self.assertEqual(emulator.actions, [('home', '日程')])

    def test_old_profile_cannot_pass_with_shared_headings(self):
        old_profile = PAGES['profile'][:4] + ('请在学校页面完成认证，再点「完成登录」', '登录')
        emulator = self.exercise('harmony', {'profile': old_profile}, mismatch='guest profile.*完成登录')
        self.assertNotIn(('profile', '设置'), emulator.actions)

    def test_settings_shortcut_is_rejected_without_tapping_it(self):
        emulator = self.exercise('harmony', {'settings': PAGES['settings'] + ('账号管理',)},
                                 mismatch='guest settings.*账号管理')
        self.assertEqual(emulator.actions[-1], ('profile', '设置'))

    def test_web_account_manager_is_rejected_before_add(self):
        old_accounts = ('账号管理', '当前账号', '未登录', '已登录 0 个服务', '教务尚未登录', '新增账号', '添加账号')
        emulator = self.exercise('harmony', {'accounts': old_accounts}, mismatch='account manager.*已登录',
                                 launch_flag='--onboarding')
        self.assertEqual(emulator.actions, [])

    def test_web_completion_screen_is_rejected_even_with_native_controls(self):
        emulator = self.exercise('harmony', {'add': PAGES['add'] + ('完成登录',)},
                                 mismatch='add-account dialog.*完成登录', launch_flag='--onboarding')
        self.assertEqual(emulator.actions, [('accounts', '添加账号')])

    def test_partial_native_account_page_cannot_trigger_add(self):
        incomplete = tuple(label for label in PAGES['accounts'] if label != '还没有保存账号')
        emulator = self.exercise('harmony', {'accounts': incomplete},
                                 mismatch='account manager.*还没有保存账号', launch_flag='--onboarding')
        self.assertEqual(emulator.actions, [])

    def test_first_launch_never_accepts_agreement(self):
        for platform in ('android', 'harmony'):
            with self.subTest(platform=platform):
                eula = ('用户协议与免责声明', '我已阅读并同意')
                emulator = self.exercise(platform, {'home': eula}, launch_flag='--first-launch')
                self.assertEqual(emulator.actions, [])

    def test_page_check_does_not_combine_controls_from_different_layouts(self):
        ui = Mock(platform='harmony')
        ui.controls.side_effect = [{'已保存 0': (20, 10)}, {'还没有保存账号': (20, 10)}]
        with patch.object(smoke.time, 'monotonic', side_effect=[0, 1, 35]), patch.object(smoke.time, 'sleep'):
            with self.assertRaisesRegex(RuntimeError, 'account manager.*已保存 0'):
                smoke.expect_guest(ui, 'account manager', '已保存 0', '还没有保存账号')

    def test_cli_rejects_non_local_targets_before_running_transport(self):
        for platform, serial in (('android', '192.0.2.1:5555'), ('android', 'usb-serial'),
                                 ('android', None), ('harmony', '192.0.2.1:15555')):
            with self.subTest(platform=platform, serial=serial), redirect_stderr(io.StringIO()):
                with patch.object(smoke.subprocess, 'run') as run, self.assertRaises(SystemExit) as error:
                    args = ['--platform', platform]
                    if serial is not None:
                        args.extend(['--device', serial])
                    smoke.main(args)
                self.assertEqual(error.exception.code, 2)
                run.assert_not_called()


class GuestKeyboardTest(unittest.TestCase):
    def test_hidden_panel_with_nonzero_size_is_not_visible(self):
        ui = Mock()
        for z, size, visible in [(-1, 1000, False), (80, 0, False), (80, 1000, True)]:
            ui.command.return_value = f'SCBKeyboardPanel 0 1101 38 2134 1 0 {z} 0 [ 0 0 {size} 2400 ]'
            self.assertEqual((visible, size // 2), smoke.keyboard_panel(ui))
        ui.command.return_value = 'No panel information'
        with self.assertRaisesRegex(RuntimeError, 'visibility'):
            smoke.keyboard_panel(ui)

    def exercise(self, opened, returned):
        ui = Mock(android=False, platform='harmony')
        home = {'常用功能': (200, 800), '我的': (800, 2100)}
        form = dict.fromkeys(smoke.GUEST_PROFILE, (800, 780))
        form.update({'学号 / 手机号': (200, 750), '密码': (200, 970), '首页': (220, 2100)})
        ui.controls.side_effect = [home, form, form, form, form if returned else home, home]
        with patch.object(smoke, 'keyboard_panel', side_effect=[(False, 500), (opened, 500), (False, 500)]), \
             patch.object(smoke.time, 'monotonic', side_effect=[0, 0, 0, 4, 4, 5, 5, 16, 16, 16, 60, 61]):
            smoke.check_guest_keyboard(ui)
        ui.back.assert_called_once_with()
        ui.tap.assert_any_call((500, 750))
        ui.snapshot.assert_not_called()

    def test_requires_keyboard_and_one_back_on_profile(self):
        self.exercise(True, True)

    def test_missing_keyboard_is_not_a_back_regression(self):
        with self.assertRaisesRegex(RuntimeError, 'did not open'):
            self.exercise(False, True)

    def test_back_leaving_profile_fails(self):
        with self.assertRaisesRegex(RuntimeError, 'keyboard closed with one Back'):
            self.exercise(True, False)


if __name__ == '__main__':
    unittest.main()
