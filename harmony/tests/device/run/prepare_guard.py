"""Prepare the offline ArkWeb test page in an isolated project's empty pages directory."""
import json
import sys
from pathlib import Path

folder = Path(__file__).resolve().parent
dest = Path(sys.argv[1])
if any(dest.iterdir()):
    raise SystemExit("Use an empty pages directory in the test project")
signals = folder.parents[3] / "shared/data/src/commonMain/kotlin/com/xjtu/toolbox/sports/RunSignals.kt"
script = signals.read_text().split('fun sportsRunBackConfirmationScript(): String = """', 1)[1]
script = script.split('"""', 1)[0].strip().replace("$" + "{'$'}", "$")
(dest / "LeaveGuard.ets").write_text("export const leaveGuard: string = " + json.dumps(script) + "\n")
(dest / "Index.ets").write_text((folder / "GuardProbe.ets").read_text())
