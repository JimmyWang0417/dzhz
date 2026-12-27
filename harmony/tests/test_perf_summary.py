import importlib.util
from pathlib import Path
import subprocess
import unittest

spec = importlib.util.spec_from_file_location("perf_summary", Path(__file__).parents[1] / "tools/perf_summary.py")
perf = importlib.util.module_from_spec(spec)
spec.loader.exec_module(perf)


class PerfSummaryTest(unittest.TestCase):
    def test_probe_still_applies_to_production_sources(self):
        root = Path(__file__).resolve().parents[2]
        # A device-test checkout may already have the complete patch applied.
        for flags in ([], ["--reverse"]):
            result = subprocess.run(
                ["git", "apply", "--check", *flags, "harmony/tools/perf-probe.patch"],
                cwd=root, capture_output=True, text=True,
            )
            if result.returncode == 0:
                return
            if not flags:
                forward_error = result.stderr
        self.fail(forward_error)

    def test_variable_refresh_boundaries_and_layer_identity(self):
        rows = ["DZHZ_PERF 99 glass_record 1", "DZHZ_PERF 100 glass_record 1",
                "DZHZ_PERF 110 glass_record 2", "DZHZ_PERF 111 glass_record 1",
                "DZHZ_PERF 120 glass_record 1", "DZHZ_PERF 128 head_hidden 1",
                "DZHZ_PERF 130 grid_changed 1", "DZHZ_PERF 130 glass_record 1"]
        self.assertNotIn("frames", perf.summarize(rows))
        frames = perf.summarize(rows, [100, 120, 130])["frames"]
        self.assertEqual(frames["interval_p95_us"], 20)
        self.assertEqual(frames["glass_record"], {
            "frames": 2, "events": 4, "extra_records_same_layer": 1, "outside": 2,
        })
        self.assertEqual(frames["head_hidden"]["frames"], 1)
        self.assertNotIn("frames", frames["grid_changed"])
        self.assertNotIn("grid_same", frames)
        for invalid in ([], [1], [-1, 0], [1, 1], [2, 1]):
            with self.assertRaises(ValueError):
                perf.summarize(rows, invalid)

    def test_nearest_rank_and_single_launch(self):
        rows = ["unrelated", "I DZHZ_PERF 10 controller 1", "I DZHZ_PERF 24 preview 1",
                "I DZHZ_PERF 25 page_bytes 15", "I DZHZ_PERF 26 page_bytes 3",
                "I DZHZ_PERF 27 glass_record -99", "I DZHZ_PERF 28 glass_record -99"]
        result = perf.summarize(rows + [f"DZHZ_PERF 30 lock_us {i}" for i in range(20, 0, -1)])
        self.assertEqual(result["render_lock_p95_us"], 19)
        self.assertEqual(result["since_controller_us"], {"preview": 14})
        self.assertEqual(result["bytes"], {"page_bytes": 18})
        self.assertEqual(result["records_per_layer"], {-99: 2})
        self.assertNotIn("head_hidden", result["counts"])
        with self.assertRaises(ValueError):
            perf.summarize(rows + rows)
        with self.assertRaises(ValueError):
            perf.summarize(["nothing useful"])
