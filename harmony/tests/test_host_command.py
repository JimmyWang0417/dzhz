"""Exercise the production host queue reader without an ArkTS runtime or a device."""

from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


@unittest.skipUnless(shutil.which("c++"), "requires a C++17 compiler")
class HostCommandTest(unittest.TestCase):
    def test_queue_head_changes_between_probe_and_copy(self):
        include = Path(__file__).resolve().parents[1] / "host/entry/src/main/cpp"
        source = r"""
#include "host_command.h"
#include <cassert>
#include <cstring>

int main() {
    std::string result;
    auto replaceHead = [&](int32_t probe, const std::string& replacement) {
        int copied = 0;
        assert(dzhz::readCommand([&](void* out, int32_t capacity) -> int32_t {
            if (!out) return probe;
            if (replacement.size() <= static_cast<size_t>(capacity) && !replacement.empty()) {
                std::memcpy(out, replacement.data(), replacement.size());
                ++copied;
            }
            return static_cast<int32_t>(replacement.size());
        }, result));
        assert(result == replacement);
        assert(copied == (replacement.empty() ? 0 : 1));
    };
    replaceHead(512, R"({"id":0,"op":"reset","value":""})");
    replaceHead(2, R"({"id":23,"op":"save","value":"longer"})");
    replaceHead(8, "");
    replaceHead(0, "");

    int attempts = 0;
    assert(!dzhz::readCommand([&](void*, int32_t capacity) {
        assert(++attempts < 10);
        return capacity + 1;
    }, result));
    assert(result.empty());
    assert(!dzhz::readCommand([](void*, int32_t) { return -1; }, result));
    assert(!dzhz::readCommand([](void* out, int32_t) { return out ? -1 : 8; }, result));
    assert(result.empty());
    replaceHead(2, "{}");

    assert(!dzhz::fitsBuffer(-1, 32));
    assert(dzhz::fitsBuffer(0, 0));
    assert(dzhz::fitsBuffer(32, 32));
    assert(!dzhz::fitsBuffer(33, 32));
}
"""
        with tempfile.TemporaryDirectory() as tmp:
            binary = Path(tmp) / "host_command"
            subprocess.run(
                ["c++", "-std=c++17", "-I", include, "-x", "c++", "-", "-o", binary],
                input=source, text=True, check=True, timeout=60,
            )
            subprocess.run([binary], check=True, timeout=5)
