#!/usr/bin/env python3
"""Summarize a single process trace from perf-probe.patch. Never echo unrelated log data."""
import argparse
import bisect
import collections
import json
import math
import re
import sys

SAMPLE = re.compile(r"\bDZHZ_PERF (\d+) (\w+) (-?\d+)\b")
BYTES = ("camera_copy", "page_bytes", "agentPdf", "riveNumber")
MARKERS = ("controller", "preview", "term", "dashboard", "refresh")


def frame_summary(samples, starts):
    """Frame starts and probe timestamps must share the same monotonic origin."""
    if len(starts) < 2 or starts[0] < 0 or any(a >= b for a, b in zip(starts, starts[1:])):
        raise ValueError("Expected at least two strictly increasing nonnegative frame starts in microseconds")
    intervals = sorted(b - a for a, b in zip(starts, starts[1:]))
    result = {"complete_intervals": len(intervals),
              "interval_p95_us": intervals[math.ceil(.95 * len(intervals)) - 1]}
    for label in ("glass_record", "head_hidden", "grid_changed", "grid_same"):
        if label not in samples:
            continue
        # Use half-open intervals. The last sample has no known frame end.
        covered = [(bisect.bisect_right(starts, t) - 1, v) for t, v in samples[label]
                   if starts[0] <= t < starts[-1]]
        metric = {"outside": len(samples[label]) - len(covered)}
        if covered:
            metric["frames"] = len({frame for frame, _ in covered})
            metric["events"] = len(covered)
            if label == "glass_record":
                metric["extra_records_same_layer"] = len(covered) - len(set(covered))
        result[label] = metric
    return result


def summarize(lines, frame_starts=None):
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
    if frame_starts is not None:
        result["frames"] = frame_summary(samples, frame_starts)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--frame-starts-us", type=argparse.FileType("r"),
                        help="One observed frame start per line, in microseconds relative to the probe origin")
    args = parser.parse_args()
    try:
        starts = None
        if args.frame_starts_us:
            with args.frame_starts_us as stream:
                starts = [int(line) for line in stream if line.strip()]
        print(json.dumps(summarize(sys.stdin, starts), indent=2, sort_keys=True))
    except ValueError as error:
        sys.exit(str(error))
