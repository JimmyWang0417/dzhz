"""Stage an isolated, unsigned RDB probe after running RdbDeviceTraceTest."""
import json
from pathlib import Path
import shutil
import sys
import subprocess

here = Path(__file__).resolve().parent
host = here.parents[2] / "host"
trace = here.parents[1] / "build/rdb-probe/Fixture.json"
if not trace.is_file():
    raise SystemExit("Run RdbDeviceTraceTest first")
root = Path(sys.argv[1])
abi = sys.argv[2] if len(sys.argv) == 3 else "arm64-v8a"
root.mkdir(parents=True, exist_ok=False)


def put(name, data):
    path = root / name
    path.parent.mkdir(parents=True, exist_ok=True)
    if isinstance(data, Path):
        shutil.copyfile(data, path)
    else:
        path.write_text(json.dumps(data), encoding="utf-8")


for filename in ("hvigorfile.ts", "entry/hvigorfile.ts", "hvigor/hvigor-config.json5", "oh-package.json5",
                 "entry/src/main/resources/base/profile/main_pages.json"):
    put(filename, host / filename)
profile = json.loads((host / "build-profile.json5").read_text())
profile["app"]["products"][0]["compatibleSdkVersion"] = "26.0.0"
put("build-profile.json5", profile)
put("entry/build-profile.json5", {
    "apiType": "stageMode", "targets": [{"name": "default"}],
    "buildOption": {"externalNativeOptions": {"path": "./src/main/cpp/CMakeLists.txt", "abiFilters": [abi]}}
})
put("entry/oh-package.json5", {"name": "entry", "version": "1.0.0", "dependencies": {"librdb_probe.so": "file:./src/main/cpp/types/librdb_probe"}})
put("AppScope/app.json5", {"app": {
    "bundleName": "org.dzhz.test.rdbprobe", "vendor": "dzhz-test", "versionCode": 1,
    "versionName": "1.0.0", "icon": "$media:icon", "label": "$string:app_name"
}})
put("AppScope/resources/base/element/string.json", {"string": [{"name": "app_name", "value": "RDB Probe"}]})
fixture = here.parent / "http/fixture"
put("AppScope/resources/base/media/icon.svg", fixture / "icon.svg")
put("entry/src/main/module.json5", {"module": {
    "name": "entry", "type": "entry", "mainElement": "EntryAbility", "deviceTypes": ["phone"],
    "deliveryWithInstall": True, "installationFree": False, "pages": "$profile:main_pages",
    "abilities": [{"name": "EntryAbility", "srcEntry": "./ets/entryability/EntryAbility.ets",
                   "exported": True, "icon": "$media:icon", "label": "$string:app_name",
                   "startWindowIcon": "$media:icon", "startWindowBackground": "$color:window_background",
                   "skills": [{"entities": ["entity.system.home"], "actions": ["ohos.want.action.home"]}]}]
}})
put("entry/src/main/resources/base/element/color.json", {"color": [{"name": "window_background", "value": "#FFFFFF"}]})
put("entry/src/main/ets/entryability/EntryAbility.ets", fixture / "EntryAbility.ets")
put("entry/src/main/ets/pages/Index.ets", here / "Index.ets")
cpp = "entry/src/main/cpp"
put(f"{cpp}/snapshot_lock.h", host.parent / "client/src/nativeInterop/cinterop/snapshot_lock.h")
for name in ("CMakeLists.txt", "init.c", "types/librdb_probe/Index.d.ts"):
    put(f"{cpp}/{name}", here / Path(name).name)
put(f"{cpp}/types/librdb_probe/oh-package.json5", {
    "name": "librdb_probe.so", "version": "1.0.0", "types": "./Index.d.ts"
})
for name, options in (("native", []), ("legacy", ["--legacy"])):
    with (root / cpp / f"{name}.c").open("w") as output:
        subprocess.run([sys.executable, here / "native_trace.py", *options], stdout=output, check=True)
