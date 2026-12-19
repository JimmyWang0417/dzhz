"""Generated counters only. Never treat these as device observations."""
import unittest
from analyze import analyze


def fixtures():
    samples, log = [], []
    connection = 0
    for mode in ('fresh', 'reuse'):
        for size in (4096, 1048576):
            for block in range(20):
                for arm in ('curl', 'network'):
                    connection += 1
                    for i in range(110):
                        if mode == 'fresh':
                            connection += 1
                        wire = dict(connection=connection, request=1 if mode == 'fresh' else i+1)
                        samples.append(dict(mode=mode, size=size, block=block, arm=arm, iteration=i-10,
                                            valid=True, ms=10, **wire))
                        log.append(dict(http='HTTP/1.1', tls='TLSv1.3', session_resumed=False, bytes=size, **wire))
    return samples, log


class EvidenceTest(unittest.TestCase):
    def test_equal_samples_are_not_a_gain(self):
        samples, log = fixtures()
        result = analyze(samples, log)['reuse/4096']
        self.assertEqual(result['interval'], [1.0, 1.0])
        self.assertFalse(result['review_only'])

    def test_missing_and_mismatched_evidence(self):
        samples, log = fixtures()
        for subset in (samples[:-1], samples + [samples[0]]):
            with self.assertRaises(ValueError):
                analyze(subset, log)
        log[9]['session_resumed'] = True
        with self.assertRaises(ValueError):
            analyze(samples, log)
