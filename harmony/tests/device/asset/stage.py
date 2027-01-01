"""python3 stage.py <staged rdb fixture> <new empty project path>, then ohpm install --all and assembleHap.

On the selected blank guest, install the HAP once and run these shell commands.
Wait for ASSETPROBE PASS after each start and verify the PIDs differ.
aa start -a EntryAbility -b org.dzhz.test.assetprobe --ps phase write
aa force-stop org.dzhz.test.assetprobe
aa start -a EntryAbility -b org.dzhz.test.assetprobe --ps phase verify
"""
import json
import shutil
import sys
from pathlib import Path

here = Path(__file__).resolve().parent
src, dst = map(Path, sys.argv[1:])
app = json.loads((src / "AppScope/app.json5").read_text())
module = json.loads((src / "entry/src/main/module.json5").read_text())["module"]
if app["app"]["bundleName"] != "org.dzhz.test.rdbprobe" or module.get("requestPermissions"):
    raise SystemExit("Expected the permission-free RDB fixture")
dst.mkdir(parents=True, exist_ok=False)
for path in ("hvigor", "AppScope", "entry/src/main/resources"):
    shutil.copytree(src / path, dst / path)
for path in ("build-profile.json5", "hvigorfile.ts", "oh-package.json5", "entry/build-profile.json5",
             "entry/hvigorfile.ts", "entry/src/main/module.json5"):
    shutil.copyfile(src / path, dst / path)
app["app"]["bundleName"] = "org.dzhz.test.assetprobe"
(dst / "AppScope/app.json5").write_text(json.dumps(app))
(dst / "AppScope/resources/base/element/string.json").write_text(
    json.dumps({"string": [{"name": "app_name", "value": "Asset Probe"}]}))
pages = dst / "entry/src/main/ets/pages"
pages.mkdir(parents=True)
ability = pages.parent / "entryability"
ability.mkdir()
shutil.copyfile(here / "EntryAbility.ets", ability / "EntryAbility.ets")
shutil.copyfile(here / "Index.ets", pages / "Index.ets")
cpp = dst / "entry/src/main/cpp"
types = cpp / "types/libasset_probe"
types.mkdir(parents=True)
for path in ("CMakeLists.txt", "probe.c"):
    shutil.copyfile(here / path, cpp / path)
(types / "Index.d.ts").write_text("export const test: (write: boolean) => string\n")
(types / "oh-package.json5").write_text(json.dumps(
    {"name": "libasset_probe.so", "version": "1.0.0", "types": "./Index.d.ts"}))
(dst / "entry/oh-package.json5").write_text(json.dumps(
    {"name": "entry", "version": "1.0.0", "dependencies": {"libasset_probe.so": "file:./src/main/cpp/types/libasset_probe"}}))
