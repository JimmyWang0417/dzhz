"""Stage only the original game files and verify the packaged bytes against the checkout."""
from pathlib import Path
import shutil
import sys

REPO = Path(__file__).resolve().parents[2]
MERGE = 'games/merge/'
DRAWABLE = 'composeResources/xjtutoolbox.shared.designsystem.generated.resources/drawable/'


def assets():
    original = REPO / 'app/src/main'
    merge = original / 'assets' / MERGE
    landmarks = sorted((original / 'res/drawable-nodpi').glob('hop_landmark_*.webp'))
    badges = sorted((merge / 'img').glob('game_c9_*.webp'))
    if len(landmarks) != 9 or len(badges) != 9:
        raise ValueError('unexpected game artwork inventory')
    for src in landmarks:
        yield DRAWABLE + src.name, src
    for name in ('index.html', 'index.js', 'matter.min.js'):
        yield MERGE + name, merge / name
    for src in badges:
        yield MERGE + 'img/' + src.name, src


def verify_assets(hap, compare):
    expected = {'resources/rawfile/' + name: src for name, src in assets()}
    actual = {name for name in hap.namelist() if name.startswith('resources/rawfile/' + MERGE)
              and not name.endswith('/')}
    if actual != {name for name in expected if name.startswith('resources/rawfile/' + MERGE)}:
        raise ValueError('unexpected or missing local game asset')
    for name, src in expected.items():
        if hap.getinfo(name).file_size <= 0 or (compare and hap.read(name) != src.read_bytes()):
            raise ValueError('empty or modified game asset ' + name)


if __name__ == '__main__':
    for name, src in assets():
        target = Path(sys.argv[1]) / name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, target)
