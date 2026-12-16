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

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'tools'))
import smoke


PAGES = {
    'home': ('首页', '我的', '日程', '常用功能'),
    'profile': ('日程', '设置', '登录以使用全部功能', '统一身份认证',
                '用学号（或手机号）和统一认证密码登录', '学号 / 手机号', '密码', '登录'),
    'settings': ('设置', '外观'),
    'schedule': ('日程', '首页', '还没有课表', '登录教务后同步课程与考试', '登录教务'),
    'accounts': ('账号管理', '当前账号', '未登录', '已保存 0', '还没有保存账号', '新增账号', '添加账号'),
    'add': ('添加账号', '学号 / 手机号', '密码', '登录并添加', '取消'),
}
TRANSITIONS = {
    ('home', '首页'): 'home', ('home', '我的'): 'profile',
    ('profile', '设置'): 'settings', ('settings', 'Back'): 'profile',
    ('profile', '日程'): 'schedule', ('schedule', '登录教务'): 'accounts',
    ('accounts', '添加账号'): 'add', ('add', '取消'): 'accounts',
    ('accounts', 'Back'): 'schedule', ('schedule', '首页'): 'home',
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


class GuestSmokeTest(unittest.TestCase):
    def exercise(self, platform, changed=None, *, mismatch=None, launch_flag=None):
        emulator = SyntheticEmulator(platform, PAGES | (changed or {}))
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

    def test_native_guest_sequence_on_both_transports(self):
        for platform in ('android', 'harmony'):
            with self.subTest(platform=platform):
                flag = '--login-page' if platform == 'harmony' else None
                emulator = self.exercise(platform, launch_flag=flag)
                self.assertEqual(emulator.actions, list(TRANSITIONS))
                self.assertEqual(emulator.images, [] if emulator.android else ['home'])

    def test_old_profile_cannot_pass_with_shared_headings(self):
        old_profile = PAGES['profile'][:4] + ('请在学校页面完成认证，再点「完成登录」', '登录')
        for platform in ('android', 'harmony'):
            with self.subTest(platform=platform):
                emulator = self.exercise(platform, {'profile': old_profile}, mismatch='guest profile.*完成登录')
                self.assertNotIn(('profile', '设置'), emulator.actions)

    def test_settings_shortcut_is_rejected_without_tapping_it(self):
        for platform in ('android', 'harmony'):
            with self.subTest(platform=platform):
                emulator = self.exercise(platform, {'settings': PAGES['settings'] + ('账号管理',)},
                                         mismatch='guest settings.*账号管理')
                self.assertEqual(emulator.actions[-1], ('profile', '设置'))

    def test_web_account_manager_is_rejected_before_add(self):
        old_accounts = ('账号管理', '当前账号', '未登录', '已登录 0 个服务', '教务尚未登录', '新增账号', '添加账号')
        for platform in ('android', 'harmony'):
            with self.subTest(platform=platform):
                emulator = self.exercise(platform, {'accounts': old_accounts}, mismatch='account manager.*已登录')
                self.assertEqual(emulator.actions[-1], ('schedule', '登录教务'))

    def test_web_completion_screen_is_rejected_even_with_native_controls(self):
        for platform in ('android', 'harmony'):
            with self.subTest(platform=platform):
                old_form = PAGES['add'] + ('完成登录',)
                emulator = self.exercise(platform, {'add': old_form}, mismatch='add-account dialog.*完成登录')
                self.assertEqual(emulator.actions[-1], ('accounts', '添加账号'))

    def test_partial_native_account_page_cannot_trigger_add(self):
        incomplete_accounts = tuple(label for label in PAGES['accounts'] if label != '还没有保存账号')
        emulator = self.exercise('android', {'accounts': incomplete_accounts},
                                 mismatch='account manager.*还没有保存账号')
        self.assertEqual(emulator.actions[-1], ('schedule', '登录教务'))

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


if __name__ == '__main__':
    unittest.main()
