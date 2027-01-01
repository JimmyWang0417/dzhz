"""Validate the quota-denied synthetic scenario only. Not proof of timer delivery."""
import json
import re
import sys
from pathlib import Path

log = Path(sys.argv[1]).read_text()
assert "NOTICEPROBE finished" in log and "NOTICEPROBE error=" not in log
assert "NOTICEPROBE directTimer=1700002" in log
slot = 0x700001


def check(name, active, ids):
    rows = re.findall(r"NOTICEPROBE " + name + r" (\{.*?\}) active=(\d+) (.*?) timers=(.*?) receipts=(.*)", log)
    assert len(rows) == 1, name
    result, count, notes, timers, receipts = rows[0]
    report = json.loads(result)
    assert report["delivered"] == ids and not report["retry"], name
    assert int(count) == active and timers == "none", name
    assert set(json.loads(receipts)) == set(map(str, ids)), name
    return notes


for step in ["initial", "timer", "timerAgain", "switchClear", "endClear"]:
    check(step, 0, [])
for step in ["mixed", "mixedAgain", "immediate"]:
    assert "待办：测试a:截止 合成时间a" in check(step, 1, [slot])
check("dismissedReplay", 0, [slot])
assert "待办：测试b:截止 合成时间b" in check("sameNumberB", 1, [slot])
if "NOTICEPROBE publishId=" in log:
    assert log.count("NOTICEPROBE publishId=7340033") == 2
    assert log.count("NOTICEPROBE failedPublish=7340034 code=1700002") == 4
    assert "待办：测试b:截止 合成时间b" in check("parallelStatus", 1, [slot])
print("PASS immediate notifications and owner change. Future timers refused (1700002).")
