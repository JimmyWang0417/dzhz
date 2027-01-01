"""Compile referenced AndroidX Material icons from pinned JetBrains common sources on OHOS."""
from pathlib import Path
import re
import zipfile
import shutil

deps = Path('.deps')
out = deps / 'icons'
shutil.rmtree(out, ignore_errors=True)
ui_root = Path('../thirdparty/compose-dzhz-ui') if Path('../thirdparty/compose-dzhz-ui/ui/src/commonMain').is_dir() else deps / 'dzhz-ui'
roots = [
    Path('../data/src/commonMain/kotlin/com/xjtu/toolbox/zyxf'),
    Path('../data/src/ktorMain'),
    Path('../data/src/reportMain'),
    Path('../core/src/commonMain'),
    Path('client/src'),
    ui_root / 'ui/src/commonMain',
    ui_root / 'markdown/src/commonMain',
    Path('../shared/designsystem/src'),
    Path('../shared/navigation/src'),
]
roots.extend(Path('../feature').glob('*/src/commonMain'))
used = {'Icons.kt'}
for root in roots:
    for f in root.rglob('*.kt'):
        src = f.read_text()
        for icon in re.findall(r'import androidx.compose.material.icons\.([\w.]+)', src):
            if not icon.endswith('.'):
                used.add(icon.replace('.', '/') + '.kt')
        for auto, style, icon in re.findall(r'Icons\.(AutoMirrored\.)?(Default|Filled|Outlined|Rounded|Sharp|TwoTone)\.(\w+)', src):
            group = 'filled' if style == 'Default' else style.lower()
            used.add(('automirrored/' if auto else '') + group + '/' + icon + '.kt')
prefix = 'commonMain/androidx/compose/material/icons/'
for jar in deps.glob('material-icons-*-1.7.3-sources.jar'):
    with zipfile.ZipFile(jar) as z:
        for file in z.namelist():
            name = file.removeprefix(prefix)
            if file.startswith(prefix) and name in used:
                dest = out / name
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_bytes(z.read(file))
print(f'{sum(1 for _ in out.rglob("*.kt"))} AndroidX icons and support files')
