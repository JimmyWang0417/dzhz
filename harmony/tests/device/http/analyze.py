"""Validate complete paired runs against the isolated fixture log."""
import argparse
import json
import math
import random
import statistics

MODES = ('fresh', 'reuse')
SIZES = (4096, 1048576)
ARMS = ('curl', 'network')
SOURCES = ('simulation', 'device')


def percentile(values, q):
    return sorted(values)[math.ceil(len(values) * q) - 1]


def schedule():
    order = [i % 2 for i in range(20)]
    seed = 518
    for i in range(19, 0, -1):
        seed = (seed * 1664525 + 1013904223) % 2**32
        j = seed % (i + 1)
        order[i], order[j] = order[j], order[i]
    for mode in MODES:
        for size in SIZES:
            for block, reverse in enumerate(order):
                for arm in ARMS[::-1] if reverse else ARMS:
                    for iteration in range(-10, 100):
                        yield mode, size, block, arm, iteration


def analyze(rows, log, *, source):
    if source not in SOURCES:
        raise ValueError("invalid sample source")
    server = {}
    for record in log:
        wire = record['connection'], record['request']
        if wire in server:
            raise ValueError("duplicate fixture record")
        server[wire] = record

    groups = {}
    used = set()
    for row, expected in zip(rows, schedule(), strict=True):
        key = tuple(row[field] for field in ('mode', 'size', 'block', 'arm', 'iteration'))
        if key != expected:
            raise ValueError("unexpected sample order or coordinates")
        if row['source'] != source:
            raise ValueError("mixed or mislabeled sample source")
        if not math.isfinite(row['ms']) or row['ms'] < 0:
            raise ValueError("invalid elapsed time")
        failure = row.get('failure')
        if type(row['valid']) is not bool or (
            row['valid'] and (failure is not None or row.get('status') != 200 or row.get('bytes') != row['size'])
        ) or (not row['valid'] and failure not in ('timeout', 'transport', 'status', 'body', 'wire')):
            raise ValueError("invalid outcome")
        wire = row.get('connection'), row.get('request')
        if all(type(value) is int and value > 0 for value in wire):
            record = server.get(wire)
            if (not record or wire in used or record['bytes'] != row['size']
                    or record['mode'] != row['mode'] or record['http'] != 'HTTP/1.1'
                    or record['accept'] != '*/*' or record['accept_encoding'] != 'identity'
                    or record['tls'] != 'TLSv1.3' or record['session_resumed'] is not False
                    or not record['cipher']):
                raise ValueError("wire evidence mismatch")
            used.add(wire)
        elif row['valid']:
            raise ValueError("successful sample lacks fixture identifiers")
        groups.setdefault(key[:4], []).append(row)

    unmatched = len(server) - len(used)
    cells = {}
    for mode in MODES:
        for size in SIZES:
            cell = cells[f'{mode}/{size}'] = {}
            match = True
            ciphers = set()
            for arm in ARMS:
                measured = []
                observed = matches = reused = 0
                for i in range(20):
                    block = groups[mode, size, i, arm]
                    warm = block[9]
                    match_count = wire_count = 0
                    for row in block[10:]:
                        measured.append(row)
                        wire = row.get('connection'), row.get('request')
                        if wire not in used:
                            continue
                        wire_count += 1
                        reused += wire[1] > 1
                        ciphers.add(server[wire]['cipher'])
                        matched = wire[1] == 1 if mode == 'fresh' else (
                            warm['valid'] and wire[0] == warm['connection'] and wire[1] > warm['request'])
                        match_count += matched
                    observed += wire_count
                    matches += match_count
                    match &= wire_count > 0 and wire_count == match_count
                successful = [row['ms'] for row in measured if row['valid']]
                errors = len(measured) - len(successful)
                failures = {}
                for row in measured:
                    if not row['valid']:
                        failure = row['failure']
                        failures[failure] = failures.get(failure, 0) + 1
                elapsed = sum(row['ms'] for row in measured)
                cell[arm] = dict(
                    success=len(successful), errors=errors, error_rate=errors / len(measured), failures=failures,
                    p50=percentile(successful, .5) if successful else None,
                    p95=percentile(successful, .95) if successful else None,
                    MiBps=size * len(successful) * 1000 / (elapsed * 1048576) if size == 1048576 and elapsed else None,
                    wire_observed=observed, connection_matches=matches,
                    reuse_rate=reused / observed if observed else None,
                )
            cell['connection_match'] = match
            cell['ciphers'] = sorted(ciphers)
            cell['comparable'] = match and len(ciphers) == 1 and unmatched == 0
            if mode != 'reuse' or size != 4096 or not cell['comparable']:
                continue
            ratios = []
            for i in range(20):
                pair = [[r['ms'] for r in groups[mode, size, i, a][10:] if r['valid']] for a in ARMS]
                if not all(pair) or not percentile(pair[0], .95):
                    break
                ratios.append(percentile(pair[1], .95) / percentile(pair[0], .95))
            if len(ratios) == 20:
                rng = random.Random(518)
                bootstrap = [statistics.median(rng.choices(ratios, k=20)) for _ in range(10000)]
                cell['median_block_p95_ratio'] = statistics.median(ratios)
                cell['interval'] = [percentile(bootstrap, q) for q in (.025, .975)]
                if source == 'device':
                    cell['review_only'] = (cell['interval'][1] < .9
                                           and cell['network']['errors'] <= cell['curl']['errors'])
    return dict(source=source, unmatched_fixture_requests=unmatched, cells=cells)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--source', required=True, choices=SOURCES)
    parser.add_argument('client')
    parser.add_argument('server')
    args = parser.parse_args()
    with open(args.client) as client, open(args.server) as server:
        print(json.dumps(analyze(map(json.loads, client), map(json.loads, server), source=args.source), indent=2))
