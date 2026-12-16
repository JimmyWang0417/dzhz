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
parser.add_argument('--login-page', action='store_true', help='Only on a fresh emulator. Open CAS, then cancel it.')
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


def find(label, wait=22):
    deadline = time.monotonic() + wait
    with tempfile.TemporaryDirectory(dir=args.output) as tmp:
        dest = Path(tmp) / 'ui.json'
        remote = '/data/local/tmp/dzhz-test.json'
        while time.monotonic() < deadline:
            hdc('shell', 'uitest', 'dumpLayout', '-p', remote)
            hdc('file', 'recv', remote, dest)
            hdc('shell', 'rm', '-f', remote)
            for attr in nodes(json.loads(dest.read_text())):
                if label not in (attr.get('text'), attr.get('description'), attr.get('accessibilityText')):
                    continue
                bounds = list(map(int, re.findall(r'-?\d+', attr['bounds'])))
                if len(bounds) == 4:
                    left, top, right, bottom = bounds
                    if right > left and bottom > top and min(left, top) >= 0:
                        return (left + right) // 2, (top + bottom) // 2
            time.sleep(0.5)
    raise RuntimeError('Expected visible control ' + label)


def click(label):
    hdc('shell', 'uitest', 'uiInput', 'click', *find(label))
    time.sleep(0.75)


if __name__ == '__main__':
    if args.install:
        hap = ROOT / 'build/artifacts/x86_64/dzhz-x86_64-unsigned.hap'
        if 'successfully' not in hdc('install', '-r', hap):
            raise RuntimeError('Emulator installation failed')
    hdc('shell', 'aa', 'force-stop', BUNDLE)
    hdc('shell', 'aa', 'start', '-b', BUNDLE, '-a', 'EntryAbility')
    find('日程')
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
        click('日程')
        click('登录教务')
        find('login.xjtu.edu.cn', wait=35)
        snapshot('cas')
        click('取消')
        find('登录教务')
        print('PASS CAS navigation and cancellation')
    click('首页')
    find('常用功能')
    print('PASS return home')
