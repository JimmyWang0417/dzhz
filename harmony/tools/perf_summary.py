#!/usr/bin/env python3
"""Summarize a single process trace from perf-probe.patch. Never echo unrelated log data."""
import collections
import json
import math
import re
import sys

SAMPLE = re.compile(r"\bDZHZ_PERF (\d+) (\w+) (-?\d+)\b")
BYTES = ("camera_copy", "page_bytes", "agentPdf", "riveNumber")
MARKERS = ("controller", "preview", "term", "dashboard", "refresh")


def summarize(lines):
    samples = collections.defaultdict(list)
    for line in lines:
        match = SAMPLE.search(line)
        if match:
            stamp, label, value = match.groups()
            samples[label].append((int(stamp), int(value)))
    if not samples:
        raise ValueError("No DZHZ_PERF samples")
    if len(samples.get("controller", [])) > 1:
        raise ValueError("Separate controller launches before comparing timings")
    result = {"counts": {key: len(rows) for key, rows in samples.items()}}
    result["bytes"] = {key: sum(v for _, v in samples[key]) for key in BYTES if key in samples}
    if "controller" in samples:
        origin = samples["controller"][0][0]
        result["since_controller_us"] = {
            key: min(t for t, _ in samples[key]) - origin for key in MARKERS[1:] if key in samples
        }
    if "lock_us" in samples:
        waits = sorted(v for _, v in samples["lock_us"])
        result["render_lock_p95_us"] = waits[math.ceil(0.95 * len(waits)) - 1]
    if "glass_record" in samples:
        result["records_per_layer"] = dict(collections.Counter(v for _, v in samples["glass_record"]))
    return result


if __name__ == "__main__":
    try:
        print(json.dumps(summarize(sys.stdin), indent=2, sort_keys=True))
    except ValueError as error:
        sys.exit(str(error))
