import io
import sys
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'tools'))
import game_assets


class GameAssetsTest(unittest.TestCase):
    def setUp(self):
        self.files = {'resources/rawfile/' + name: path.read_bytes() for name, path in game_assets.assets()}

    def verify(self):
        with zipfile.ZipFile(io.BytesIO(), 'w') as hap:
            for path, data in self.files.items():
                hap.writestr(path, data)
            game_assets.verify_assets(hap, True)

    def test_originals(self):
        self.assertEqual(21, len(self.files))
        self.verify()

    def test_missing_script(self):
        del self.files['resources/rawfile/games/merge/matter.min.js']
        with self.assertRaises(ValueError):
            self.verify()

    def test_altered_script(self):
        self.files['resources/rawfile/games/merge/index.js'] += b' '
        with self.assertRaises(ValueError):
            self.verify()

    def test_unexpected_asset(self):
        self.files['resources/rawfile/games/merge/other.html'] = b'unexpected'
        with self.assertRaises(ValueError):
            self.verify()
