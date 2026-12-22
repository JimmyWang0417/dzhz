"""Check device-only adapters without changing the application's module or permissions."""
import json
import os
from pathlib import Path
import subprocess
import tempfile

base = Path(__file__).resolve().parent
tools = Path(os.environ.get('HARMONY_TOOLS', Path.home()/'.local/share/harmony-dev/command-line-tools'))
api = tools/'sdk/default/openharmony/ets'
config = dict(compilerOptions=dict(strict=True, noEmit=True, skipLibCheck=True, target='ES2022',
              module='ESNext', moduleResolution='node',
              paths={'@kit.*':[str(api/'kits/@kit.*')], '@ohos.*':[str(api/'api/@ohos.*')]}),
              files=[str(api / 'build-tools/ets-loader/declarations/global.d.ts'), *[str(f) for f in sorted(base.rglob('*.ts'))]])
with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp)/'tsconfig.json'
    path.write_text(json.dumps(config))
    subprocess.run(['node', tools/'ohpm/node_modules/typescript/bin/tsc', '-p', path], check=True)
