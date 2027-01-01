"""Generated counters only. Never treat these as device observations."""
import unittest
from analyze import analyze, schedule


def fixtures():
    samples, log = [], []
    connection = 0
    for mode, size, block, arm, iteration in schedule():
        if iteration == -10 or mode == 'fresh':
            connection += 1
        wire = dict(connection=connection, request=1 if mode == 'fresh' else iteration + 11)
        samples.append(dict(source='simulation', mode=mode, size=size, block=block, arm=arm,
                            iteration=iteration, valid=True, ms=10, status=200, bytes=size, **wire))
        log.append(dict(http='HTTP/1.1', tls='TLSv1.3', session_resumed=False, bytes=size, mode=mode,
                        accept='*/*', accept_encoding='identity', cipher='TEST_CIPHER', **wire))
    return samples, log


class EvidenceTest(unittest.TestCase):
    def test_equal_samples_are_not_a_gain(self):
        samples, log = fixtures()
        report = analyze(samples, log, source='simulation')
        self.assertEqual(report['source'], 'simulation')
        result = report['cells']['reuse/4096']
        self.assertEqual(result['interval'], [1.0, 1.0])
        self.assertEqual(result['network']['reuse_rate'], 1)
        self.assertNotIn('review_only', result)

    def test_missing_and_mismatched_evidence(self):
        samples, log = fixtures()
        for subset in (samples[:-1], samples + [samples[0]], [samples[1], samples[0], *samples[2:]]):
            with self.assertRaises(ValueError):
                analyze(subset, log, source='simulation')
        with self.assertRaisesRegex(ValueError, 'duplicate fixture'):
            analyze(samples, log + [log[0]], source='simulation')
        log[9]['session_resumed'] = True
        with self.assertRaisesRegex(ValueError, 'wire evidence'):
            analyze(samples, log, source='simulation')

    def test_source_must_match(self):
        samples, log = fixtures()
        with self.assertRaisesRegex(ValueError, 'source'):
            analyze(samples, log, source='device')

    def test_failures_and_default_connection_behavior_are_reported(self):
        samples, log = fixtures()
        index = next(i for i, row in enumerate(samples)
                     if row['mode'] == 'reuse' and row['size'] == 4096 and row['iteration'] == 0)
        row = samples[index]
        row.update(valid=False, failure='body', bytes=0, connection=90000, request=1)
        log[index].update(connection=90000, request=1)
        result = analyze(samples, log, source='simulation')['cells']['reuse/4096']
        self.assertEqual(result[row['arm']]['failures'], {'body': 1})
        self.assertEqual(result[row['arm']]['error_rate'], 1 / 2000)
        self.assertFalse(result['connection_match'])
        self.assertNotIn('interval', result)

    def test_unmatched_server_request_blocks_inference(self):
        samples, log = fixtures()
        log.append(dict(log[0], connection=90000))
        report = analyze(samples, log, source='simulation')
        self.assertEqual(report['unmatched_fixture_requests'], 1)
        self.assertFalse(report['cells']['reuse/4096']['comparable'])
