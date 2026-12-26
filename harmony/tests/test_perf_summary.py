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
