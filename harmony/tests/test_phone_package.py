import io
from pathlib import Path
import sys
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'tools'))
from verify import verify_math_fonts, verify_phone_libraries


class PhonePackageTest(unittest.TestCase):
    def check_package(self, extra=None, devices=('phone',)):
        header = b'\x7fELF\x02\x01' + bytes(12) + b'\xb7\x00'
        with zipfile.ZipFile(io.BytesIO(), 'w') as hap:
            for name in ('libentry', 'libkn', 'libskikobridge', 'libc++_shared'):
                hap.writestr(f'libs/arm64-v8a/{name}.so', header)
            if extra:
                hap.writestr(*extra)
            verify_phone_libraries(hap, {'deviceTypes': list(devices)})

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
