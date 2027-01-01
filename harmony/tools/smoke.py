#!/usr/bin/env python3
"""Check guest UI on dedicated local emulators with no personal data or sessions."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time
from uuid import uuid4
from xml.parsers import expat

ROOT = Path(__file__).resolve().parents[1]
ANDROID_PACKAGE = 'com.xjtu.toolbox'
HARMONY_BUNDLE = 'com.xjtu.toolbox.hm'


def android_nodes(raw):
    # UiAutomator emits only a hierarchy and node attributes. Reject DTDs before
    # processing any declarations and keep only the attributes needed for taps.
    nodes = []

    def start(name, attrs):
        if name == 'node':
            nodes.append(attrs)

    def reject_doctype(*_):
        raise expat.ExpatError('Unexpected doctype in device layout')

    parser = expat.ParserCreate()
    parser.StartDoctypeDeclHandler = reject_doctype
    parser.StartElementHandler = start
    parser.Parse(raw, True)
    return nodes


def harmony_nodes(root):
    yield root.get('attributes', {})
    for child in root.get('children', []):
        yield from harmony_nodes(child)


def visible_controls(nodes):
    controls = {}
    for attrs in nodes:
        if attrs.get('visible') in ('false', False) or attrs.get('visible-to-user') == 'false':
            continue
        bounds = list(map(int, re.findall(r'-?\d+', attrs.get('bounds', ''))))
        if len(bounds) != 4:
            continue
        left, top, right, bottom = bounds
        if right <= left or bottom <= top or min(left, top) < 0:
            continue
        point = (left + right) // 2, (top + bottom) // 2
        for key in ('text', 'description', 'accessibilityText', 'content-desc'):
            label = attrs.get(key)
            if isinstance(label, str) and label:
                # A service tile and a bottom tab can share the same name.
                if attrs.get('type') == 'Tab':
                    controls[label] = point
                else:
                    controls.setdefault(label, point)
    return controls


def point_for(controls, label):
    if isinstance(label, re.Pattern):
        return next((point for text, point in controls.items() if label.fullmatch(text)), None)
    return controls.get(label)


class Emulator:
    def __init__(self, args):
        self.platform = args.platform
        self.android = args.platform == 'android'
        self.output = args.output
        self.remote = f'/data/local/tmp/dzhz-smoke-{uuid4().hex}'
        if self.android:
            self.package = args.android_package
            self.prefix = [*shlex.split(args.adb), '-H', '127.0.0.1', '-s', args.device]
        else:
            self.package = HARMONY_BUNDLE
            self.prefix = [*shlex.split(args.hdc), '-t', args.device]

    def command(self, *parts):
        operation = ' '.join(map(str, parts[:3]))
        try:
            result = subprocess.run([*self.prefix, *map(str, parts)], encoding='utf-8', stdout=subprocess.PIPE,
                                    stderr=subprocess.STDOUT, timeout=60, check=False)
        except (OSError, UnicodeError, subprocess.TimeoutExpired):
            raise RuntimeError(f'{self.platform}: command failed at {operation}') from None
        if result.returncode or '[Fail]' in result.stdout or re.search(r'^error:', result.stdout, re.I | re.M):
            raise RuntimeError(f'{self.platform}: command failed at {operation}')
        return result.stdout

    def controls(self):
        # UiAutomator and UITest write to the emulator. Read into memory and remove
        # the remote dump even when dumping or reading fails. Never log a tree.
        path = self.remote + ('.xml' if self.android else '.json')
        try:
            if self.android:
                self.command('shell', 'uiautomator', 'dump', path)
                raw = self.command('exec-out', 'cat', path)
            else:
                self.command('shell', 'uitest', 'dumpLayout', '-p', path)
                raw = self.command('shell', 'cat', path)
        finally:
            self.command('shell', 'rm', '-f', path)
        try:
            if self.android:
                return visible_controls(android_nodes(raw))
            return visible_controls(harmony_nodes(json.loads(raw)))
        except (expat.ExpatError, json.JSONDecodeError):
            raise RuntimeError(f'{self.platform}: invalid UI hierarchy') from None

    def locate(self, label):
        return point_for(self.controls(), label)

    def find(self, label, wait=35, *, absent=False):
        deadline = time.monotonic() + wait
        while time.monotonic() < deadline:
            point = self.locate(label)
            if (point is None) == absent:
                return point
            time.sleep(0.5)
        raise RuntimeError(('Expected hidden control ' if absent else 'Expected visible control ') + str(label))

    def tap(self, point):
        command = ('input', 'tap') if self.android else ('uitest', 'uiInput', 'click')
        self.command('shell', *command, *point)
        time.sleep(0.75)

    def click(self, label):
        self.tap(self.find(label))

    def back(self):
        command = ('input', 'keyevent', '4') if self.android else ('uitest', 'uiInput', 'keyEvent', 'Back')
        self.command('shell', *command)
        time.sleep(0.75)

    def stop(self):
        manager = 'am' if self.android else 'aa'
        self.command('shell', manager, 'force-stop', self.package)

    def start(self, uri=None):
        if self.android:
            self.command('shell', 'am', 'start', '-n', f'{self.package}/{ANDROID_PACKAGE}.MainActivity')
        else:
            extra = ['-A', 'ohos.want.action.viewData', '-U', uri] if uri else []
            self.command('shell', 'aa', 'start', '-b', self.package, '-a', 'EntryAbility', *extra)

    def pid(self):
        value = self.command('shell', 'pidof', self.package).strip()
        if not value.isdigit():
            raise RuntimeError('Expected a running UI process')
        return value

    def snapshot(self, name):
        self.output.mkdir(parents=True, exist_ok=True)
        path = self.remote + '.jpeg'
        try:
            self.command('shell', 'snapshot_display', '-w', '456', '-h', '980', '-f', path)
            self.command('file', 'recv', path, self.output / (name + '.jpg'))
        finally:
            self.command('shell', 'rm', '-f', path)


LEGACY_AUTH = (
    '登录教务', '登录教务后同步课程与考试', '还没有课表',
    re.compile(r'已登录 \d+ 个服务'), '教务尚未登录', '完成登录', '请在学校页面完成认证，再点「完成登录」',
)
GUEST_PROFILE = (
    '登录以使用全部功能', '统一身份认证', '用学号（或手机号）和统一认证密码登录', '学号 / 手机号', '密码', '登录',
)
GUEST_SCHEDULE = ('查看学校课表需要登录', '去登录')
EMPTY_ACCOUNTS = ('账号管理', '当前账号', '未登录', '已保存 0', '还没有保存账号', '新增账号', '添加账号')
ADD_ACCOUNT = ('添加账号', '学号 / 手机号', '密码', '登录并添加', '取消')


def expect_guest(ui, stage, *required, absent=()):
    """Confirm the APK controls in one layout before taking the next action."""
    context = f'{ui.platform} guest parity: {stage} differs from APK'
    deadline = time.monotonic() + 35
    while True:
        controls = ui.controls()
        for label in LEGACY_AUTH:
            if point_for(controls, label) is not None:
                marker = label.pattern if isinstance(label, re.Pattern) else label
                raise RuntimeError(f'{context} (legacy control: {marker})')
        missing = [label for label in required if label not in controls]
        unexpected = [label for label in absent if label in controls]
        if not (missing or unexpected):
            return controls
        if time.monotonic() >= deadline:
            details = []
            if missing:
                details.append('missing ' + ', '.join(missing))
            if unexpected:
                details.append('unexpected ' + ', '.join(unexpected))
            raise RuntimeError(f'{context} ({". ".join(details)})')
        time.sleep(0.5)


def empty_account_controls(ui):
    # The Harmony layout can omit decorative titles and the saved-count badge.
    if ui.android:
        return EMPTY_ACCOUNTS
    return tuple(label for label in EMPTY_ACCOUNTS if label not in ('账号管理', '已保存 0'))


def check_onboarding(ui):
    # Upstream AppRoot.FirstRunLogin opens Accounts once after EULA acceptance.
    # Inspect the already-open screen without accepting the EULA or relaunching.
    accounts = expect_guest(ui, 'account manager', *empty_account_controls(ui))
    # The old browser-session manager uses the same button label to open CAS.
    # Tap only once the APK's empty saved-account page has been confirmed.
    ui.tap(accounts['添加账号'])
    dialog = expect_guest(ui, 'add-account dialog', *ADD_ACCOUNT)
    ui.tap(dialog['取消'])
    expect_guest(ui, 'account manager after cancel', *empty_account_controls(ui), absent=('登录并添加', '取消'))


def check_schedule(ui):
    launch = expect_guest(ui, 'launch', '首页', '日程')
    ui.tap(launch['日程'])
    schedule = expect_guest(ui, 'guest schedule', *GUEST_SCHEDULE, '首页', absent=('重试',))
    ui.tap(schedule['去登录'])
    expect_guest(ui, 'schedule account manager', *empty_account_controls(ui))
    ui.back()
    schedule = expect_guest(ui, 'return to guest schedule', *GUEST_SCHEDULE, '首页', absent=('重试',))
    ui.tap(schedule['首页'])
    expect_guest(ui, 'return home', '常用功能')


def check_guest(ui):
    check_schedule(ui)
    home = expect_guest(ui, 'home', '常用功能', '我的')
    ui.tap(home['我的'])
    profile = expect_guest(ui, 'guest profile', *GUEST_PROFILE, '设置')
    ui.tap(profile['设置'])
    # CPF exposes the navigation button here but not the decorative page title.
    expect_guest(ui, 'guest settings', '设置' if ui.android else '返回', '外观', absent=('账号管理',))
    ui.back()
    profile = expect_guest(ui, 'return to guest profile', *GUEST_PROFILE, '首页')
    ui.tap(profile['首页'])
    expect_guest(ui, 'return home', '常用功能')


def keyboard_panel(ui):
    # A hidden panel can still occupy the full display rectangle. Check its Z order too.
    dump = ui.command('shell', 'hidumper', '-s', 'WindowManagerService', '-a', "'-a'")
    panel = re.search(
        r'^\s*SCBKeyboardPanel\s+(?:\d+\s+){6}(-?\d+)\s+\d+\s+'
        r'\[\s*(-?\d+)\s+(-?\d+)\s+(\d+)\s+(\d+)\s*\]', dump, re.M)
    if not panel:
        raise RuntimeError('Cannot determine HarmonyOS keyboard visibility')
    z, x, _, width, height = map(int, panel.groups())
    return z >= 0 and width > 0 and height > 0, x + width // 2


def check_guest_keyboard(ui):
    home = expect_guest(ui, 'before keyboard test', '常用功能', '我的')
    ui.tap(home['我的'])
    profile = expect_guest(ui, 'blank guest form', *GUEST_PROFILE, '首页')
    shown, center = keyboard_panel(ui)
    if shown:
        raise RuntimeError('Keyboard was already visible before focusing the blank form')
    # The first tap on the hint can leave CPF's input unfocused. Only retry on
    # the same empty form, then verify the keyboard before sending any Back.
    ui.tap(profile['学号 / 手机号'])
    for attempt in range(2):
        deadline = time.monotonic() + (3 if not attempt else 10)
        while time.monotonic() < deadline:
            shown, center = keyboard_panel(ui)
            if shown:
                break
            time.sleep(0.3)
        if shown:
            break
        if attempt:
            raise RuntimeError('Keyboard did not open')
        profile = expect_guest(ui, 'blank guest form retry', *GUEST_PROFILE, '首页')
        x, y = profile['学号 / 手机号']
        if not (0 < y < profile['密码'][1] < profile['首页'][1] and 0 < x <= center):
            raise RuntimeError('Cannot locate the blank guest input safely')
        ui.tap((center, y))
    expect_guest(ui, 'keyboard open', *GUEST_PROFILE)
    ui.back()
    deadline = time.monotonic() + 10
    while keyboard_panel(ui)[0]:
        if time.monotonic() >= deadline:
            raise RuntimeError('Keyboard remained after Back')
        time.sleep(0.3)
    profile = expect_guest(ui, 'keyboard closed with one Back', *GUEST_PROFILE, '首页')
    ui.tap(profile['首页'])
    expect_guest(ui, 'home after keyboard', '常用功能')
    print('PASS guest keyboard appeared and one Back kept the profile open')


def check_home_actions(ui):
    ui.click('搜索')
    ui.find('搜索功能')
    ui.find('常用入口')
    ui.snapshot('search')
    ui.back()
    # When the IME consumes Back, the search field stays open for one more Back.
    if ui.locate('搜索功能'):
        ui.back()
    ui.find('搜索功能', absent=True)
    ui.find('常用功能')
    print('PASS shared home search and Back')

    ui.click(re.compile(r'消息(?:，\d+ 条未处理)?'))
    ui.find('收纳设置')
    ui.find('新建待办')
    ui.snapshot('inbox')
    ui.back()
    ui.find('常用功能')
    print('PASS inbox bell and Back')

    ui.click('学辅')
    ui.find('仲英学辅资料站')
    ui.find('搜课件、历年卷、笔记…')
    ui.find('默认')
    ui.snapshot('study')
    ui.click('日程')
    expect_guest(ui, 'guest schedule', *GUEST_SCHEDULE, absent=('重试',))
    ui.click('首页')
    ui.find('常用功能')
    print('PASS study and guest schedule tabs')


def check_cold_draft(ui):
    # Run only after verifying a dedicated guest profile. The shared default
    # tab is Schedule. Back must return to that tab and leave the draft intact.
    previous = ui.pid()
    ui.stop()
    marker = 'GuestTestDraft'
    ui.start('xjtu://agent?q=' + marker)
    expect_guest(ui, 'cold draft', marker, '发送', '返回')
    pid = ui.pid()
    if pid == previous:
        raise RuntimeError('Expected a cold start')
    ui.back()
    tabs = expect_guest(ui, 'return to configured tabs', '首页', '日程', '小岱助手', absent=(marker, '发送'))
    ui.tap(tabs['小岱助手'])
    expect_guest(ui, 'reopened draft', marker, '发送')
    if ui.pid() != pid:
        raise RuntimeError('Draft reopened in a different process')
    print('PASS cold link, Back to tabs and unsent draft on reopen')


def check_guest_deep_links(ui):
    """A protected link cannot replace the current guest page or discard its draft."""
    previous = ui.pid()
    for route, service in (('score', '移动教务'), ('campus_card', '校园卡'), ('lms', '思源学堂'),
                           ('library', '图书馆'), ('schedule', '教务系统')):
        ui.start('xjtu://' + route)
        expected = '请先登录后使用' + service
        toast_seen = False
        # System toasts are not always exposed by UITest. Never claim the text
        # was verified when we only saw the unchanged destination.
        for _ in range(3):
            time.sleep(0.45)
            controls = ui.controls()
            if any(label in controls for label in ('请先在「我的」里登录校园账号', '登录校园卡',
                                                    '登录思源学堂', '登录图书馆', '完成登录', '登录教务')):
                raise RuntimeError('Unexpected guest login screen for ' + route)
            for label in controls:
                if label.startswith('请先登录后使用'):
                    if label != expected:
                        raise RuntimeError('Unexpected authentication notice for ' + route)
                    toast_seen = True
        if not all(label in controls for label in ('CampusTest', '发送')) or ui.pid() != previous:
            raise RuntimeError('Protected link displaced guest draft for ' + route)
        print('PASS guest draft retained for ' + route)
        print(('PASS' if toast_seen else 'UNVERIFIED') + ' system login notice for ' + route)
        time.sleep(1)


def extra_checks(ui):
    previous = ui.pid()
    check_home_actions(ui)
    ui.click('小岱助手')
    ui.find('先接一个模型')
    ui.snapshot('orb')
    ui.back()
    ui.find('常用功能')
    print('PASS agent accessory and Back')
    ui.start('xjtu://agent?q=CampusTest')
    ui.find('CampusTest')
    ui.find('发送')
    ui.snapshot('agent-draft')
    if ui.pid() != previous:
        raise RuntimeError('Hot link restarted the app')
    print('PASS warm start and unsent draft')
    ui.command('shell', 'uitest', 'uiInput', 'keyEvent', 'Home')
    time.sleep(1)
    ui.start()
    ui.find('CampusTest')
    if ui.pid() != previous:
        raise RuntimeError('Unexpected process restart on resume')
    print('PASS foreground restore')
    check_guest_deep_links(ui)
    ui.stop()
    ui.start('xjtu://empty_room')
    ui.find('今天')
    ui.find('明天')
    if ui.pid() == previous:
        raise RuntimeError('Cold link did not start a new process')
    time.sleep(4)
    ui.snapshot('rooms')
    print('PASS cold start into empty room search')
    ui.start('xjtu://notification')
    ui.find('全部来源')
    time.sleep(5)
    ui.snapshot('notices')
    print('PASS notice screen (inspect connectivity separately)')
    ui.start('xjtu://notice_detail?id=smoke-no-such-bulletin')
    ui.find('未找到该公告，可能已过期或链接无效。', wait=50)
    print('PASS bulletin detail deep link and missing ID')
    # Opening the tab bypasses the deep-link credential check, as in the APK.
    ui.stop()
    ui.start()
    launch = expect_guest(ui, 'launch before calendar', '首页', '日程')
    ui.tap(launch['日程'])
    expect_guest(ui, 'guest schedule', *GUEST_SCHEDULE, absent=('重试',))
    ui.snapshot('schedule')
    ui.click('更多')
    ui.click('系统日历与导入')
    ui.find('导入日历文件 (ICS)')
    ui.find('查看或清理已同步课表', wait=3, absent=True)
    time.sleep(1)
    ui.snapshot('calendar-panel')
    ui.back()
    ui.find('导入日历文件 (ICS)', absent=True)
    expect_guest(ui, 'guest schedule', *GUEST_SCHEDULE, absent=('重试',))
    print('PASS calendar panel and Back to schedule')
    ui.click('首页')
    ui.find('常用功能')
    print('PASS guest schedule and return home')


def open_home_service(ui, label):
    """Only tap a visible grid cell between the top bar and bottom navigation."""
    x, bottom = ui.find('学辅')
    for attempt in range(9):
        tile = ui.locate(label)
        if tile and bottom // 7 < tile[1] < bottom * 9 // 10:
            ui.tap(tile)
            return
        if attempt == 8:
            raise RuntimeError(f'{label} tile not visible in the guest home grid')
        ui.command('shell', 'uitest', 'uiInput', 'swipe', x, bottom * 7 // 10, x, bottom * 4 // 10, 1050)
        time.sleep(1)


def check_webvpn(ui):
    """Compare the local converter with WebVpnUtilJvmTest. Do not open the resulting link."""
    open_home_service(ui, 'WebVPN')
    field = '校内网址（如 kq.xjtu.edu.cn/）'
    page = expect_guest(ui, 'WebVPN converter', '网址转换', field, '转换', 'WebVPN → 原始')
    expected = ('https://webvpn.xjtu.edu.cn/https/77726476706e69737468656265737421'
                'fae05988692862446b468ca88d1b203b/')
    # ArkUI can expose the field label but omit its editable text. Require a
    # transition from no result to the exact known answer after conversion.
    if '转换结果' in page or expected in page:
        raise RuntimeError('WebVPN converter already contains a result')
    x, y = page[field]
    ui.command('shell', 'uitest', 'uiInput', 'inputText', x, y, 'jwxt.xjtu.edu.cn/')
    ui.click('转换')
    expect_guest(ui, 'WebVPN local output', '转换结果', expected, '用 WebVPN 打开')
    print('PASS shared WebVPN converter and original APK known-answer vector')


def check_faculty_sheet(ui):
    """Exercise MIUIX content and dismissal. A dimmed background alone is insufficient."""
    open_home_service(ui, '教师主页')
    page = expect_guest(ui, 'faculty search', '搜索教师姓名', '职称', absent=('不限',))
    ui.tap(page['职称'])
    # The optional values depend on the public response. The unlimited row always exists.
    expect_guest(ui, 'faculty rank sheet', '不限', '筛选')
    ui.back()
    expect_guest(ui, 'dismiss faculty rank sheet', '搜索教师姓名', '职称', absent=('不限', '筛选'))
    ui.back()
    expect_guest(ui, 'return from faculty', '首页', '我的')
    print('PASS faculty rank sheet content and single Back dismissal')


def check_home_scroll(ui):
    # The tabs stay fixed. A successful swipe command alone does not prove
    # that the shared list moved (an unmeasured top app bar can consume it).
    x, bottom = ui.find('学辅')
    _, initial = ui.find('常用功能')
    for _ in range(2):
        ui.command('shell', 'uitest', 'uiInput', 'swipe', x, bottom * 4 // 5, x, bottom // 6, 1500)
        time.sleep(1)
    ui.find('常用功能', wait=8, absent=True)
    ui.find('我的')
    ui.snapshot('glass-scroll')
    ui.click('学辅')
    ui.find('仲英学辅资料站')
    ui.click('首页')
    time.sleep(1)
    ui.find('常用功能', wait=5, absent=True)
    print('PASS home scroll survives a tab switch')
    for _ in range(3):
        ui.command('shell', 'uitest', 'uiInput', 'swipe', x, bottom // 6, x, bottom * 4 // 5, 1500)
        time.sleep(1)
    _, restored = ui.find('常用功能')
    if abs(restored - initial) > bottom // 20:
        raise RuntimeError('Home did not scroll back to its original position')
    print('PASS home scroll under glass navigation and return')


def verified_phone_hap(run_id):
    """Refuse stale staging builds, including an old local libkn.so under build/artifacts."""
    if not re.fullmatch(r'[1-9][0-9]*', run_id):
        raise ValueError('Expected a numeric Actions run ID')
    commit = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip()
    folder = ROOT / 'build' / 'actions' / run_id / 'arm64-v8a'
    hap = folder / 'dzhz-arm64-v8a-unsigned.hap'
    source = folder / 'source.txt'
    report = folder / 'verified.txt'
    expected = []
    for path in (hap, source, report):
        with path.open('rb') as stream:
            expected.append(f'{hashlib.file_digest(stream, "sha256").hexdigest()}  {path.name}\n')
    if (folder / 'SHA256SUMS.sha256').read_text() != ''.join(expected):
        raise ValueError('Downloaded HAP or metadata checksum mismatch')
    metadata = dict(line.split('=', 1) for line in source.read_text().splitlines())
    repo, _, revision = metadata.get('source', '').partition('@')
    if (not re.fullmatch(r'[a-zA-Z0-9_.-]+/[a-zA-Z0-9_.-]+', repo) or revision != commit
            or metadata.get('run') != f'https://github.com/{repo}/actions/runs/{run_id}'
            or metadata.get('abi') != 'arm64-v8a' or metadata.get('signing') != 'unsigned'
            or not metadata.get('versionName') or not metadata.get('versionCode')):
        raise ValueError('Expected a downloaded ARM64 phone HAP from the selected run and current checkout')
    actual = subprocess.check_output([sys.executable, ROOT / 'tools/verify.py', hap, 'arm64-v8a', '--metadata', source])
    if actual != report.read_bytes():
        raise ValueError('Installed library identity differs from the Actions report')
    return hap.resolve()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--platform', choices=('harmony', 'android'), default='harmony')
    parser.add_argument('--hdc', default=os.environ.get('HDC', 'hdc'))
    parser.add_argument('--adb', default=os.environ.get('ADB', 'adb'))
    parser.add_argument('--device', help='Loopback HDC endpoint or explicit adb emulator serial.')
    parser.add_argument('--android-package', default=ANDROID_PACKAGE,
                        choices=(ANDROID_PACKAGE, ANDROID_PACKAGE + '.dev', ANDROID_PACKAGE + '.debug'))
    parser.add_argument('--install', metavar='RUN_ID', help='Install the verified Actions arm64-v8a HAP for HEAD.')
    parser.add_argument('--first-launch', action='store_true', help='Check first launch without accepting the agreement.')
    parser.add_argument('--onboarding', '--login-page', action='store_true',
                        help='Check the open first-run Accounts screen and cancel the native dialog.')
    parser.add_argument('--schedule-only', action='store_true', help='Check the original guest schedule and Back.')
    parser.add_argument('--webvpn', action='store_true', help='Check local URL conversion on a HarmonyOS guest device.')
    parser.add_argument('--faculty-sheet', action='store_true', help='Verify the HarmonyOS faculty picker after guest checks.')
    parser.add_argument('--extended', action='store_true', help='Run HarmonyOS deep links and foreground recovery.')
    parser.add_argument('--output', type=Path, default=ROOT / 'build' / 'smoke')
    args = parser.parse_args(argv)
    if args.webvpn and (args.platform != 'harmony' or args.first_launch or args.onboarding or args.schedule_only or args.extended or args.faculty_sheet):
        parser.error('Use --webvpn as a separate HarmonyOS guest run.')
    if args.faculty_sheet and (args.platform != 'harmony' or args.first_launch or args.onboarding or args.schedule_only or args.extended):
        parser.error('Use --faculty-sheet as a separate HarmonyOS guest run.')
    if args.platform == 'android':
        if not re.fullmatch(r'emulator-[0-9]+', args.device or ''):
            parser.error('Use --device emulator-PORT for a dedicated local Android emulator.')
        if args.install or args.extended:
            parser.error('Use an already-installed APK. --install and --extended are HarmonyOS only.')
    else:
        if args.device is None:
            args.device = '127.0.0.1:15555'
        if not re.fullmatch(r'127\.0\.0\.1:[0-9]+', args.device):
            parser.error('Use a local emulator, not a personal device.')

    ui = Emulator(args)
    if args.onboarding:
        if args.install or args.first_launch or args.extended or args.schedule_only:
            parser.error('Check the open onboarding screen separately.')
        check_onboarding(ui)
        print('PASS first-run native account dialog and cancellation')
        return
    if args.install:
        hap = verified_phone_hap(args.install)
        if 'successfully' not in ui.command('install', '-r', hap):
            raise RuntimeError('Emulator installation failed')
    ui.stop()
    ui.start()
    if args.first_launch:
        ui.find('用户协议与免责声明')
        if not ui.android:
            ui.snapshot('eula')
        print('PASS first launch. Review the agreement on the emulator before continuing.')
        return

    if args.schedule_only:
        check_schedule(ui)
        print('PASS guest schedule with shared login action')
        return
    check_guest(ui)
    print(f'PASS {ui.platform} guest schedule, profile, settings and return home')
    if not ui.android:
        ui.snapshot('home')
    if args.webvpn:
        check_webvpn(ui)
    if args.faculty_sheet:
        check_faculty_sheet(ui)
    if args.extended:
        check_guest_keyboard(ui)
        extra_checks(ui)
        check_home_scroll(ui)
        check_cold_draft(ui)


if __name__ == '__main__':
    main()
