#!/usr/bin/env python3
"""Exercise the unsigned build on a dedicated local emulator. Never submit credentials."""
import argparse
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
BUNDLE = 'com.xjtu.toolbox.harmony'
parser = argparse.ArgumentParser()
parser.add_argument('--hdc', default=os.environ.get('HDC', 'hdc'))
parser.add_argument('--device', default='127.0.0.1:15555')
parser.add_argument('--install', action='store_true')
parser.add_argument('--first-launch', action='store_true', help='Check first launch without accepting the agreement.')
parser.add_argument('--login-page', action='store_true', help='Only on a fresh emulator. Open CAS, then cancel it.')
parser.add_argument('--extended', action='store_true', help='Run deep links and foreground recovery on a clean emulator.')
parser.add_argument('--output', type=Path, default=ROOT / 'build' / 'smoke')
args = parser.parse_args()
args.output.mkdir(parents=True, exist_ok=True)
if not re.fullmatch(r'127\.0\.0\.1:\d+', args.device):
    parser.error('Use a local emulator, not a personal device.')


def hdc(*parts):
    result = subprocess.run([*shlex.split(args.hdc), '-t', args.device, *map(str, parts)],
                            text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            timeout=60, check=True)
    if '[Fail]' in result.stdout or 'error:' in result.stdout.lower():
        raise RuntimeError('hdc failed at ' + str(parts[0]))
    return result.stdout


def snapshot(name):
    path = '/data/local/tmp/dzhz-test.jpeg'
    hdc('shell', 'snapshot_display', '-w', '456', '-h', '980', '-f', path)
    hdc('file', 'recv', path, args.output / (name + '.jpg'))
    hdc('shell', 'rm', '-f', path)


def nodes(root):
    attr = root.get('attributes', {})
    if attr:
        yield attr
    for child in root.get('children', []):
        yield from nodes(child)


def locate(label):
    """Return the center of a visible exact label or full regex match in one layout."""
    pattern = label if isinstance(label, re.Pattern) else re.compile(re.escape(label))
    with tempfile.TemporaryDirectory(dir=args.output) as tmp:
        dest = Path(tmp) / 'ui.json'
        remote = '/data/local/tmp/dzhz-test.json'
        hdc('shell', 'uitest', 'dumpLayout', '-p', remote)
        try:
            hdc('file', 'recv', remote, dest)
        finally:
            hdc('shell', 'rm', '-f', remote)
        for attr in nodes(json.loads(dest.read_text())):
            labels = (attr.get('text'), attr.get('description'), attr.get('accessibilityText'))
            if not any(isinstance(value, str) and pattern.fullmatch(value) for value in labels):
                continue
            bounds = list(map(int, re.findall(r'-?\d+', attr['bounds'])))
            if len(bounds) == 4:
                left, top, right, bottom = bounds
                if right > left and bottom > top and min(left, top) >= 0:
                    return (left + right) // 2, (top + bottom) // 2
    return None


def find(label, wait=35, *, absent=False):
    deadline = time.monotonic() + wait
    while time.monotonic() < deadline:
        point = locate(label)
        if (point is None) == absent:
            return point
        time.sleep(0.5)
    raise RuntimeError(('Expected hidden control ' if absent else 'Expected visible control ') + str(label))


def click(label):
    hdc('shell', 'uitest', 'uiInput', 'click', *find(label))
    time.sleep(0.75)


def back():
    hdc('shell', 'uitest', 'uiInput', 'keyEvent', 'Back')
    time.sleep(0.75)


def start(uri=None):
    extra = ['-U', uri] if uri else []
    hdc('shell', 'aa', 'start', '-b', BUNDLE, '-a', 'EntryAbility', *extra)


def pid():
    value = hdc('shell', 'pidof', BUNDLE).strip()
    if not value.isdigit():
        raise RuntimeError('Expected a running UI process')
    return value


def check_guest_profile():
    click('我的')
    find('登录以使用全部功能')
    find('统一身份认证')
    snapshot('profile')
    print('PASS shared guest profile')
    # The guest identity card is disabled. Settings exposes the shared account manager.
    click('设置')
    find('外观')
    snapshot('settings')
    click('账号管理')
    find('已登录 0 个服务')
    find('教务尚未登录')
    find('添加账号')
    snapshot('accounts')
    print('PASS guest account manager')
    if args.login_page:
        click('添加账号')
        find('完成登录')
        try:
            find('login.xjtu.edu.cn')
            time.sleep(3)
            if locate('加载失败，请检查网络连接') or locate('学校网站的证书验证未通过'):
                raise RuntimeError('CAS failed to load')
            snapshot('cas')
        finally:
            click('取消')
        find('完成登录', absent=True)
        find('已登录 0 个服务')
        find('添加账号')
        print('PASS CAS navigation and cancellation')
    back()
    find('外观')
    back()
    find('登录以使用全部功能')
    print('PASS settings and system Back')
    click('首页')
    find('常用功能')
    print('PASS return home')


def check_home_actions():
    click('搜索')
    find('搜索功能')
    find('常用入口')
    snapshot('search')
    back()
    # When the IME consumes Back, the search field stays open for one more Back.
    if locate('搜索功能'):
        back()
    find('搜索功能', absent=True)
    find('常用功能')
    print('PASS shared home search and Back')

    click(re.compile(r'消息(?:，\d+ 条未处理)?'))
    find('收纳设置')
    find('新建待办')
    snapshot('inbox')
    back()
    find('常用功能')
    print('PASS inbox bell and Back')

    click('学辅')
    find('仲英学辅资料站')
    find('搜课件、历年卷、笔记…')
    find('默认')
    snapshot('study')
    click('日程')
    find('还没有课表')
    find('登录教务')
    click('首页')
    find('常用功能')
    print('PASS study and guest schedule tabs')


def extra_checks():
    previous = pid()
    check_home_actions()
    click('小岱助手')
    find('先接一个模型')
    snapshot('orb')
    back()
    find('常用功能')
    print('PASS agent accessory and Back')
    start('xjtu://agent?q=CampusTest')
    find('CampusTest')
    find('发送')
    snapshot('agent-draft')
    if pid() != previous:
        raise RuntimeError('Hot link restarted the app')
    print('PASS warm start and unsent draft')
    hdc('shell', 'uitest', 'uiInput', 'keyEvent', 'Home')
    time.sleep(1)
    start()
    find('CampusTest')
    if pid() != previous:
        raise RuntimeError('Unexpected process restart on resume')
    print('PASS foreground restore')
    for route, label in [('score', '请先在「我的」里登录校园账号'), ('campus_card', '登录校园卡'),
                         ('lms', '登录思源学堂'), ('library', '登录图书馆')]:
        start('xjtu://' + route)
        find(label)
        print('PASS authentication gate ' + route)
    hdc('shell', 'aa', 'force-stop', BUNDLE)
    start('xjtu://empty_room')
    find('今天')
    find('明天')
    if pid() == previous:
        raise RuntimeError('Cold link did not start a new process')
    time.sleep(4)
    snapshot('rooms')
    print('PASS cold start into empty room search')
    start('xjtu://notification')
    find('全部来源')
    time.sleep(5)
    snapshot('notices')
    print('PASS notice screen (inspect connectivity separately)')
    start('xjtu://notice_detail?id=smoke-no-such-bulletin')
    find('公告详情')
    find('未找到该公告，可能已过期或链接无效。', wait=50)
    print('PASS bulletin detail deep link and missing ID')
    start('xjtu://schedule')
    find('登录教务')
    snapshot('schedule')
    click('更多')
    click('系统日历与导入')
    find('导入日历文件 (ICS)')
    find('查看或清理已同步课表', wait=3, absent=True)
    time.sleep(1)
    snapshot('calendar-panel')
    back()
    find('导入日历文件 (ICS)', absent=True)
    find('登录教务')
    print('PASS calendar panel and Back to schedule')
    click('首页')
    find('常用功能')
    print('PASS guest schedule and return home')


def check_home_scroll():
    # The tabs stay fixed. A successful swipe command alone does not prove
    # that the shared list moved (an unmeasured top app bar can consume it).
    x, bottom = find('学辅')
    _, initial = find('常用功能')
    for _ in range(2):
        hdc('shell', 'uitest', 'uiInput', 'swipe', x, bottom * 4 // 5, x, bottom // 6, 1500)
        time.sleep(1)
    find('常用功能', wait=8, absent=True)
    find('我的')
    snapshot('glass-scroll')
    click('学辅')
    find('仲英学辅资料站')
    click('首页')
    time.sleep(1)
    find('常用功能', wait=5, absent=True)
    print('PASS home scroll survives a tab switch')
    for _ in range(3):
        hdc('shell', 'uitest', 'uiInput', 'swipe', x, bottom // 6, x, bottom * 4 // 5, 1500)
        time.sleep(1)
    _, restored = find('常用功能')
    if abs(restored - initial) > bottom // 20:
        raise RuntimeError('Home did not scroll back to its original position')
    print('PASS home scroll under glass navigation and return')


if __name__ == '__main__':
    if args.install:
        hap = ROOT / 'build/artifacts/x86_64/dzhz-x86_64-unsigned.hap'
        if 'successfully' not in hdc('install', '-r', hap):
            raise RuntimeError('Emulator installation failed')
    hdc('shell', 'aa', 'force-stop', BUNDLE)
    start()
    if args.first_launch:
        find('用户协议与免责声明')
        snapshot('eula')
        print('PASS first launch. Review the agreement on the emulator before continuing.')
        raise SystemExit(0)
    find('日程')
    snapshot('launch')
    click('首页')
    find('常用功能')
    snapshot('home')
    print('PASS shared home')
    check_guest_profile()
    if args.extended:
        extra_checks()
        check_home_scroll()
