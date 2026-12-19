"""Validate paired ARM64 samples against the fixture log. Reject incomplete runs."""
import json
import math
import random
import statistics
import sys


def percentile(values, q):
    return sorted(values)[math.ceil(len(values) * q) - 1]


def analyze(rows, log):
    server = {(r['connection'], r['request']): r for r in log}
    groups = {}
    used = set()
    for r in rows:
        key = r['mode'], r['size'], r['block'], r['arm']
        bucket = groups.setdefault(key, [])
        if len(bucket) >= 110 or r['iteration'] != len(bucket) - 10:
            raise ValueError("duplicate, missing or reordered sample")
        if not math.isfinite(r['ms']) or r['ms'] < 0:
            raise ValueError("invalid elapsed time")
        if r['valid']:
            wire = int(r['connection']), int(r['request'])
            record = server.get(wire)
            if not record or wire in used or record['bytes'] != r['size'] or record['http'] != 'HTTP/1.1' or (
                    record['tls'] != 'TLSv1.3' or record['session_resumed']):
                raise ValueError("wire evidence mismatch")
            used.add(wire)
        bucket.append(r)
    if len(groups) != 160 or any(len(bucket) != 110 for bucket in groups.values()):
        raise ValueError("incomplete paired run")
    result = {}
    for mode in ('reuse', 'fresh'):
        for size in (4096, 1048576):
            cell = result[f'{mode}/{size}'] = {}
            valid_connections = True
            for arm in ('curl', 'network'):
                ms = []
                for i in range(20):
                    block = groups[mode, size, i, arm]
                    warm = block[9]['connection']
                    for row in block[10:]:
                        if row['valid']:
                            ms.append(row['ms'])
                            valid_connections &= row['request'] == 1 if mode == 'fresh' else (
                                warm == row['connection'] and row['request'] > 1)
                cell[arm] = dict(success=len(ms), errors=2000-len(ms),
                                p50=percentile(ms, .5) if ms else None,
                                p95=percentile(ms, .95) if ms else None,
                                MiBps=size*len(ms)/sum(ms)*1000/1048576 if sum(ms) else None)
            cell['connection_match'] = valid_connections
            if mode != 'reuse' or size != 4096 or not valid_connections:
                continue
            ratios = []
            for i in range(20):
                pair = [[r['ms'] for r in groups[mode,size,i,a][10:] if r['valid']] for a in ('curl','network')]
                if not all(pair) or not percentile(pair[0], .95):
                    break
                ratios.append(percentile(pair[1], .95)/percentile(pair[0], .95))
            if len(ratios) == 20:
                rng = random.Random(518)
                samples = [statistics.median(rng.choices(ratios, k=20)) for _ in range(10000)]
                cell['interval'] = [percentile(samples, q) for q in (.025, .975)]
                cell['review_only'] = cell['interval'][1] < .9 and cell['network']['errors'] <= cell['curl']['errors']
    return result


if __name__ == '__main__':
    with open(sys.argv[1]) as client, open(sys.argv[2]) as server:
        print(json.dumps(analyze(map(json.loads, client), map(json.loads, server)), indent=2))
