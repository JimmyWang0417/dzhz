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


def find(label, wait=35, *, absent=False):
    deadline = time.monotonic() + wait
    with tempfile.TemporaryDirectory(dir=args.output) as tmp:
        dest = Path(tmp) / 'ui.json'
        remote = '/data/local/tmp/dzhz-test.json'
        while time.monotonic() < deadline:
            hdc('shell', 'uitest', 'dumpLayout', '-p', remote)
            hdc('file', 'recv', remote, dest)
            hdc('shell', 'rm', '-f', remote)
            found = False
            for attr in nodes(json.loads(dest.read_text())):
                if label not in (attr.get('text'), attr.get('description'), attr.get('accessibilityText')):
                    continue
                bounds = list(map(int, re.findall(r'-?\d+', attr['bounds'])))
                if len(bounds) == 4:
                    left, top, right, bottom = bounds
                    if right > left and bottom > top and min(left, top) >= 0:
                        if not absent:
                            return (left + right) // 2, (top + bottom) // 2
                        found = True
                        break
            if absent and not found:
                return
            time.sleep(0.5)
    raise RuntimeError(('Expected hidden control ' if absent else 'Expected visible control ') + label)


def click(label):
    hdc('shell', 'uitest', 'uiInput', 'click', *find(label))
    time.sleep(0.75)


def start(uri=None):
    extra = ['-U', uri] if uri else []
    hdc('shell', 'aa', 'start', '-b', BUNDLE, '-a', 'EntryAbility', *extra)


def pid():
    value = hdc('shell', 'pidof', BUNDLE).strip()
    if not value.isdigit():
        raise RuntimeError('Expected a running UI process')
    return value


def extra_checks():
    previous = pid()
    click('小岱')
    find('先接一个模型')
    snapshot('orb')
    hdc('shell', 'uitest', 'uiInput', 'keyEvent', 'Back')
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
    for route, label in [('score', '登录教务'), ('campus_card', '登录校园卡'),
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
    start('xjtu://schedule')
    find('登录教务')
    snapshot('schedule')
    click('更多')
    click('系统日历与导入')
    find('从 ICS 文件导入')
    find('查看或清理已同步课表')
    time.sleep(1)
    snapshot('calendar-panel')
    hdc('shell', 'uitest', 'uiInput', 'keyEvent', 'Back')
    find('从 ICS 文件导入', absent=True)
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
    click('我的')
    find('设置')
    snapshot('profile')
    print('PASS profile')
    click('设置')
    find('外观')
    snapshot('settings')
    hdc('shell', 'uitest', 'uiInput', 'keyEvent', 'Back')
    time.sleep(1)
    find('账号管理')
    print('PASS settings and system Back')
    if args.login_page:
        click('账号管理')
        click('登录教务')
        find('login.xjtu.edu.cn', wait=35)
        time.sleep(3)
        snapshot('cas')
        click('取消')
        find('完成登录', absent=True)
        find('登录教务')
        hdc('shell', 'uitest', 'uiInput', 'keyEvent', 'Back')
        time.sleep(1)
        find('账号管理')
        print('PASS CAS navigation and cancellation')
    click('首页')
    find('常用功能')
    print('PASS return home')
    if args.extended:
        extra_checks()
        check_home_scroll()
