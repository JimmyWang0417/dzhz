import io
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'tools'))
from verify import (
    CONTENT_ASSETS,
    RIVE_RAW_ASSETS,
    RIVE_STILL_ASSETS,
    TERMREPORT_ASSETS,
    verify_artwork,
    verify_bundled_assets,
    verify_math_fonts,
    verify_phone_libraries,
    verify_shortcuts,
)


class PhonePackageTest(unittest.TestCase):
    def test_shortcuts_require_compiled_labels_and_individual_icons(self):
        with tempfile.TemporaryDirectory() as stage:
            base = Path(stage)
            (base / "profile").mkdir()
            (base / "media").mkdir()
            profile = "profile/shortcuts_config.json"
            rows = []
            for route in ("schedule", "agent"):
                rows.append({"shortcutId": "route-" + route, "label": "$string:shortcut_" + route,
                             "icon": "$media:shortcut_" + route})
                (base / f"media/shortcut_{route}.svg").write_bytes(route.encode())
            (base / profile).write_text(json.dumps({"shortcuts": rows}))
            for change in ({}, {"label": "小岱"}, {"label": "$string:0"}, {"icon": "$media:1"},
                           {"icon": "$media:4"}, {"shortcutId": "route-schedule"}):
                with self.subTest(change=change), zipfile.ZipFile(io.BytesIO(), "w") as hap:
                    compiled = [dict(row, label=f"$string:{i+2}", icon=f"$media:{i+4}")
                                for i, row in enumerate(rows)]
                    compiled[1].update(change)
                    hap.writestr("resources/base/" + profile, json.dumps({"shortcuts": compiled}))
                    for file in (base / "media").iterdir():
                        hap.writestr("resources/base/media/" + file.name, file.read_bytes())
                    if change:
                        with self.assertRaisesRegex(ValueError, "shortcut"):
                            verify_shortcuts(hap, base, 1)
                    else:
                        verify_shortcuts(hap, base, 1)

    def check_package(self, extra=None, devices=('phone',)):
        header = b'\x7fELF\x02\x01' + bytes(12) + b'\xb7\x00'
        with zipfile.ZipFile(io.BytesIO(), 'w') as hap:
            for name in ('libentry', 'libkn', 'libskikobridge', 'libc++_shared', 'libohos_rive'):
                hap.writestr(f'libs/arm64-v8a/{name}.so', header)
            if extra:
                hap.writestr(*extra)
            verify_phone_libraries(hap, {'deviceTypes': list(devices)}, 'arm64-v8a')

    def test_report_icon_follows_launcher_and_old_downloads_still_verify(self):
        info = {"app": {"icon": "$media:icon", "iconId": 1},
                "module": {"abilities": [{"name": "EntryAbility", "iconId": 1, "startWindowIconId": 1}]}}
        drawable = "resources/rawfile/composeResources/xjtutoolbox.shared.designsystem.generated.resources/drawable/"
        for fmt in ("svg", "png"):
            for logo in (None, b"stale", b"x" * 120):
                with zipfile.ZipFile(io.BytesIO(), "w") as hap:
                    hap.writestr("resources/base/media/icon." + fmt, b"x" * 120)
                    if fmt == "png":
                        hap.writestr(drawable + "daizong_avatar.webp", b"w" * 120)
                    if logo is not None:
                        hap.writestr(drawable + "app_icon", logo)
                    if logo != b"stale":
                        verify_artwork(hap, info, False)
                    if logo is None or logo == b"stale":
                        with self.assertRaisesRegex(ValueError, "report icon"):
                            verify_artwork(hap, info, True)

    def test_full_lto_heap_is_scoped_to_arm64_release_link(self):
        bash = shutil.which('bash')
        if bash is None:
            self.skipTest('bash is not available in this environment')
        # Stop at the link invocation without launching Gradle or touching real artifacts.
        with tempfile.TemporaryDirectory() as stage:
            tools = Path(stage) / 'tools'
            tools.mkdir()
            script = shutil.copy(Path(__file__).resolve().parents[1] / 'tools/package.sh', tools)
            gradle = tools / 'gradle.sh'
            gradle.write_text(
                '#!/bin/bash\n'
                'printf "%s\\n" "$@"\n'
                'if [[ "$*" == *:client:link* ]]; then exit 42; fi\n'
            )
            gradle.chmod(0o755)
            for abi, build, lto, enabled in [
                ('arm64-v8a', 'release', 'true', True),
                ('arm64-v8a', 'release', None, False),
                ('arm64-v8a', 'release', 'false', False),
                ('arm64-v8a', 'debug', 'true', False),
                ('x86_64', 'release', 'true', False),
            ]:
                with self.subTest(abi=abi, build=build, lto=lto):
                    env = dict(os.environ, CI='true', DZHZ_SIMULATOR_PACKAGE='true', DZHZ_BUILD_TYPE=build)
                    env.pop('DZHZ_FULL_LTO', None)
                    if lto is not None:
                        env['DZHZ_FULL_LTO'] = lto
                    run = subprocess.run([bash, script, abi], env=env, capture_output=True, text=True)
                    self.assertEqual(run.returncode, 42, run.stderr)
                    args = run.stdout.splitlines()
                    flags = [arg for arg in args if arg.startswith('-Pkotlin.native.jvmArgs=')]
                    self.assertEqual(len(flags), int(enabled))
                    if enabled:
                        self.assertIn('-Xmx12g', flags[0])
                        self.assertEqual(args[-2:], [flags[0], ':client:linkReleaseSharedOhosArm64'])

    def test_phone(self):
        self.check_package()

    def test_reject_additional_device(self):
        with self.assertRaisesRegex(ValueError, 'phone-only'):
            self.check_package(devices=('phone', 'tablet'))

    def test_reject_foreign_library_directory(self):
        with self.assertRaisesRegex(ValueError, 'ABI path'):
            self.check_package(('libs/other/libextra.so', b''))

    def test_reject_mislabeled_extra_library(self):
        with self.assertRaisesRegex(ValueError, 'wrong ELF'):
            self.check_package(('libs/arm64-v8a/libextra.so', b'\x7fELF\x02\x01' + bytes(14)))

    def test_incomplete_math_fonts_fail_validation(self):
        with zipfile.ZipFile(io.BytesIO(), 'w') as hap:
            with self.assertRaisesRegex(ValueError, 'missing or duplicate'):
                verify_math_fonts(hap)

    def test_wrong_math_font_bytes_fail_even_with_twenty_fonts(self):
        with zipfile.ZipFile(io.BytesIO(), 'w') as hap:
            for i in range(20):
                hap.writestr(f'resources/rawfile/composeResources/com.hrm.latex.fonts.katex.resources/font/{i}.ttf', b'bad')
            with self.assertRaisesRegex(ValueError, 'fonts differ'):
                verify_math_fonts(hap)

    def test_bundled_rive_assets_include_sleepy(self):
        self.assertIn('pidai_sleepy.riv', RIVE_RAW_ASSETS)
        self.assertIn('pidai_sleepy.webp', RIVE_STILL_ASSETS)
        repo = Path(__file__).resolve().parents[2]
        groups = [
            ('content', CONTENT_ASSETS, repo / 'shared/model/src/commonMain/resources/content'),
            ('termreport', TERMREPORT_ASSETS, repo / 'feature/termreport/src/commonMain/resources/termreport'),
            ('rive', RIVE_RAW_ASSETS, repo / 'feature/agent-rive/res/raw'),
            ('rive', RIVE_STILL_ASSETS, repo / 'feature/agent-rive/res/drawable-nodpi'),
        ]
        entries = {}
        for folder, files, source_dir in groups:
            for filename in files:
                entries[f'resources/rawfile/{folder}/{filename}'] = (source_dir / filename).read_bytes()
        with zipfile.ZipFile(io.BytesIO(), 'w') as hap:
            for name, data in entries.items():
                hap.writestr(name, data)
            verify_bundled_assets(hap, check_source=True)
        for missing in ('resources/rawfile/rive/pidai_sleepy.riv', 'resources/rawfile/rive/pidai_sleepy.webp'):
            with self.subTest(missing=missing):
                with zipfile.ZipFile(io.BytesIO(), 'w') as hap:
                    for name, data in entries.items():
                        if name != missing:
                            hap.writestr(name, data)
                    with self.assertRaisesRegex(ValueError, f'missing bundled asset {missing}'):
                        verify_bundled_assets(hap, check_source=False)
