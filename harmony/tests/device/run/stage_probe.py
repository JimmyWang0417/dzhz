"""Stage a minimal local-only ArkWeb and background-location probe."""
import json
from pathlib import Path
import shutil
import sys

HERE = Path(__file__).resolve().parent
HOST = HERE.parents[2] / "host"
DEST = Path(sys.argv[1])
if DEST.exists():
    raise SystemExit("Destination must be new")


def write(relative, value):
    path = DEST / relative
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")


def copy(source, relative):
    path = DEST / relative
    path.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, path)


for name in ("hvigorfile.ts", "entry/hvigorfile.ts", "hvigor/hvigor-config.json5", "oh-package.json5"):
    copy(HOST / name, name)

write("build-profile.json5", {
    "app": {"products": [{"name": "default", "compatibleSdkVersion": "26.0.0", "runtimeOS": "HarmonyOS"}],
            "buildModeSet": [{"name": "debug"}]},
    "modules": [{"name": "entry", "srcPath": "./entry",
                 "targets": [{"name": "default", "applyToProducts": ["default"]}]}],
})
write("entry/build-profile.json5", {"apiType": "stageMode", "targets": [{"name": "default"}]})
write("oh-package.json5", {"modelVersion": "6.0.0", "dependencies": {}})
write("entry/oh-package.json5", {"name": "entry", "version": "1.0.0", "dependencies": {}})
write("AppScope/app.json5", {"app": {
    "bundleName": "org.dzhz.test.runlocation", "vendor": "dzhz-test", "versionCode": 1,
    "versionName": "1.0.0", "icon": "$media:icon", "label": "$string:app_name",
}})
write("AppScope/resources/base/element/string.json", {
    "string": [
        {"name": "app_name", "value": "乐跑定位隔离探针"},
        {"name": "onsite_location", "value": "仅用于本地模拟器定位生命周期验证"},
    ],
})
write("AppScope/resources/base/element/color.json", {
    "color": [{"name": "window_background", "value": "#F4F6F9"}],
})
copy(HOST / "AppScope/resources/base/media/icon.svg", "AppScope/resources/base/media/icon.svg")
write("entry/src/main/resources/base/profile/main_pages.json", {"src": ["pages/Index"]})
write("entry/src/main/module.json5", {"module": {
    "name": "entry", "type": "entry", "mainElement": "EntryAbility", "deviceTypes": ["phone"],
    "deliveryWithInstall": True, "installationFree": False, "pages": "$profile:main_pages",
    "requestPermissions": [
        {"name": "ohos.permission.APPROXIMATELY_LOCATION", "reason": "$string:onsite_location",
         "usedScene": {"abilities": ["EntryAbility"], "when": "inuse"}},
        {"name": "ohos.permission.LOCATION", "reason": "$string:onsite_location",
         "usedScene": {"abilities": ["EntryAbility"], "when": "inuse"}},
        {"name": "ohos.permission.KEEP_BACKGROUND_RUNNING"},
    ],
    "abilities": [{"name": "EntryAbility", "srcEntry": "./ets/entryability/EntryAbility.ets",
                   "exported": True, "icon": "$media:icon", "label": "$string:app_name",
                   "startWindowIcon": "$media:icon", "startWindowBackground": "$color:window_background",
                   "backgroundModes": ["location"],
                   "skills": [{"entities": ["entity.system.home"], "actions": ["ohos.want.action.home"]}]}],
}})

copy(HERE / "ProbeAbility.ets",
     "entry/src/main/ets/entryability/EntryAbility.ets")
copy(HERE / "LocationProbe.ets", "entry/src/main/ets/pages/Index.ets")
copy(HOST / "entry/src/main/ets/pages/WebLocationLease.ets",
     "entry/src/main/ets/pages/WebLocationLease.ets")
