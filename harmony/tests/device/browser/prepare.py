"""Stage the offline browser fixture in an empty test project, without network permissions."""
import json
from pathlib import Path
import sys

fixture = Path(__file__).resolve().parent
root = fixture.parents[3]
pages = Path(sys.argv[1]) / 'entry/src/main/ets/pages'
if pages.resolve() == (root / 'harmony/host/entry/src/main/ets/pages').resolve():
    raise SystemExit("Refusing to modify the production host")
if pages.exists() and any(pages.iterdir()):
    raise SystemExit("Use an empty pages directory in an isolated test project")
pages.mkdir(parents=True, exist_ok=True)
for name in ['WebDownloads.ets', 'WebHistory.ets']:
    with (pages / name).open('xb') as out:
        out.write((root / 'harmony/host/entry/src/main/ets/pages' / name).read_bytes())
source = (root / 'feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserBack.kt').read_text()
hook = source.split('const val BROWSER_BACK_HOOK = """')[1].split('"""')[0]
page = (fixture / 'Index.ets').read_text()
with (pages / 'Index.ets').open('x') as out:
    out.write(page.replace("'__BACK_HOOK__'", json.dumps(hook if '--hook' in sys.argv else '')))
