"""Run the production lock primitive in separate Linux processes, without any app data."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


@unittest.skipUnless(shutil.which("cc"), "requires a C compiler")
class SnapshotLockTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.helper = self.root / "writer"
        binding = Path(__file__).resolve().parents[1] / "client/src/nativeInterop/cinterop/snapshotLock.def"
        code = binding.read_text().split("\n---\n", 1)[1] + r"""
#include <stdio.h>
int main(int argc, char **argv) {
    int fd = acquire_snapshot_lock("state.lock");
    if (fd < 0) return 7;
    puts("locked");
    fflush(stdout);
    if (argc > 1 && getchar() == EOF) return 8;
    int value = 0;
    FILE *input = fopen("state", "r");
    if (input) {
        if (fscanf(input, "%d", &value) != 1) return 9;
        fclose(input);
    }
    FILE *out = fopen("state.new", "w");
    if (!out || fprintf(out, "%d", value + 1) < 0 || fclose(out) || rename("state.new", "state")) return 10;
    close(fd);
    return 0;
}
"""
        subprocess.run(["cc", "-I", binding.parent, "-x", "c", "-", "-o", self.helper], input=code, text=True, check=True)

    def writer(self, *args):
        child = subprocess.Popen([self.helper, *args], cwd=self.root, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        def finish():
            if child.poll() is None:
                child.kill()
            child.communicate(timeout=5)
        self.addCleanup(finish)
        return child

    def test_concurrent_replacements(self):
        first = self.writer("hold")
        self.assertEqual(first.stdout.readline(), b"locked\n")
        rest = [self.writer() for _ in range(12)]
        with self.assertRaises(subprocess.TimeoutExpired):
            rest[0].wait(timeout=0.1)
        first.communicate(input=b"x", timeout=5)
        for child in [first, *rest]:
            self.assertEqual(child.wait(timeout=5), 0)
        self.assertEqual((self.root / "state").read_text(), "13")

    def test_owner_exit_releases_lock(self):
        first = self.writer("hold")
        self.assertEqual(first.stdout.readline(), b"locked\n")
        second = self.writer()
        first.kill()
        first.wait(timeout=5)
        self.assertEqual(second.wait(timeout=5), 0)
        self.assertEqual((self.root / "state").read_text(), "1")

    def test_failed_lock_never_updates_file(self):
        (self.root / "state").write_text("42")
        (self.root / "state.lock").symlink_to("state")
        self.assertEqual(self.writer().wait(timeout=5), 7)
        self.assertEqual((self.root / "state").read_text(), "42")
