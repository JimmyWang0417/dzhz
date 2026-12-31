"""Run with python3 .github/scripts/test_verify_apk_signature.py."""
import os
import shutil
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("verify_apk_signature.sh")
BASH = shutil.which("bash") or "bash"

OFFICIAL_SHA256 = "ff178f0a0bb0b129950ebf21743fe7990297200422d2d1753ca3f8b39f532a8d"
OFFICIAL_SHA1 = "0289178a2ad4ee7be8d18d85c08dac6982ba5505"
OTHER_SHA256 = "1111111111111111111111111111111111111111111111111111111111111111"
OTHER_SHA1 = "2222222222222222222222222222222222222222"

V3_REAL_OUTPUT = (
    "V3.0 Signer: certificate DN: CN=XJTUApp, OU=Dev, O=Personal, L=Xian, ST=Shaanxi, C=CN\n"
    f"V3.0 Signer: certificate SHA-256 digest: {OFFICIAL_SHA256}\n"
    f"V3.0 Signer: certificate SHA-1 digest: {OFFICIAL_SHA1}\n"
    "V3.0 Signer: certificate MD5 digest: 21fd172b70298e2624e03c964306fcc1\n"
)

SIGNER1_UPPER_OUTPUT = (
    "Signer #1 certificate DN: CN=XJTUApp, OU=Dev, O=Personal, L=Xian, ST=Shaanxi, C=CN\n"
    f"Signer #1 certificate SHA-256 digest: {OFFICIAL_SHA256.upper()}\n"
    f"Signer #1 certificate SHA-1 digest: {OFFICIAL_SHA1.upper()}\n"
    "Signer #1 certificate MD5 digest: 21FD172B70298E2624E03C964306FCC1\n"
)


def write_mock_apksigner(path: Path, stdout: str = "", stderr: str = "", exit_code: int = 0) -> Path:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        f"#!{sys.executable}\n"
        "import sys\n"
        "assert sys.argv[1:3] == ['verify', '--print-certs'], f'unexpected args: {sys.argv[1:]}'\n"
        f"sys.stdout.write({stdout!r})\n"
        f"sys.stderr.write({stderr!r})\n"
        f"raise SystemExit({exit_code})\n",
        encoding="utf-8",
    )
    path.chmod(path.stat().st_mode | stat.S_IXUSR)
    return path


class VerifyApkSignatureTests(unittest.TestCase):
    def run_verify(self, apk_path: Path | None, *, env_overrides: dict[str, str | None] | None = None):
        env = os.environ.copy()
        env.pop("APKSIGNER", None)
        env.pop("ANDROID_HOME", None)
        if env_overrides:
            for key, value in env_overrides.items():
                if value is None:
                    env.pop(key, None)
                else:
                    env[key] = value
        cmd = [BASH, str(SCRIPT)]
        if apk_path is not None:
            cmd.append(str(apk_path))
        return subprocess.run(cmd, env=env, capture_output=True, text=True)

    def test_valid_signer_formats_pass(self):
        cases = (
            ("v3_real_format", V3_REAL_OUTPUT),
            ("signer1_uppercase_hex", SIGNER1_UPPER_OUTPUT),
        )
        for name, output in cases:
            with self.subTest(name=name), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                apk = root / "app-release.apk"
                apk.write_bytes(b"PK\x03\x04dummy-apk")
                mock = write_mock_apksigner(root / "apksigner", stdout=output)

                res = self.run_verify(apk, env_overrides={"APKSIGNER": str(mock)})
                self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)
                self.assertIn(OFFICIAL_SHA256, (res.stdout + res.stderr).lower())

    def test_rejects_invalid_signatures_and_rogue_signers(self):
        rogue_multi = (
            V3_REAL_OUTPUT
            + "Signer #2 certificate DN: CN=Rogue\n"
            + f"Signer #2 certificate SHA-256 digest: {OTHER_SHA256}\n"
            + f"Signer #2 certificate SHA-1 digest: {OTHER_SHA1}\n"
        )
        duplicate_sha256_rogue_sha1 = (
            V3_REAL_OUTPUT
            + f"Signer #2 certificate SHA-1 digest: {OTHER_SHA1}\n"
        )
        cases = (
            ("wrong_sha256", V3_REAL_OUTPUT.replace(OFFICIAL_SHA256, OTHER_SHA256), "", 0),
            ("wrong_sha1_matching_sha256", V3_REAL_OUTPUT.replace(OFFICIAL_SHA1, OTHER_SHA1), "", 0),
            ("multiple_signers_with_rogue", rogue_multi, "", 0),
            ("extra_sha1_line", duplicate_sha256_rogue_sha1, "", 0),
            ("missing_sha1_digest", "\n".join(V3_REAL_OUTPUT.splitlines()[:2]) + "\n", "", 0),
            ("apksigner_nonzero_exit", "", "DOES NOT VERIFY: No signature found\n", 1),
        )
        for name, stdout, stderr, code in cases:
            with self.subTest(name=name), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                apk = root / "app-release.apk"
                apk.write_bytes(b"PK\x03\x04dummy-apk")
                mock = write_mock_apksigner(root / "apksigner", stdout=stdout, stderr=stderr, exit_code=code)

                res = self.run_verify(apk, env_overrides={"APKSIGNER": str(mock)})
                self.assertNotEqual(res.returncode, 0, msg=f"{name} unexpectedly succeeded:\n{res.stdout}\n{res.stderr}")

    def test_rejects_missing_or_empty_apk_and_missing_arg(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            mock = write_mock_apksigner(root / "apksigner", stdout=V3_REAL_OUTPUT)
            env = {"APKSIGNER": str(mock)}

            empty_apk = root / "empty.apk"
            empty_apk.write_bytes(b"")
            missing_apk = root / "does-not-exist.apk"

            for name, target in (("missing_arg", None), ("missing_apk", missing_apk), ("empty_apk", empty_apk)):
                with self.subTest(name=name):
                    res = self.run_verify(target, env_overrides=env)
                    self.assertNotEqual(res.returncode, 0, msg=res.stdout + res.stderr)

    def test_apksigner_resolution_and_missing_binary(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            apk = root / "app.apk"
            apk.write_bytes(b"PK\x03\x04dummy-apk")

            # Fallback via ANDROID_HOME/build-tools/37.0.0/apksigner
            sdk = root / "sdk"
            write_mock_apksigner(sdk / "build-tools/37.0.0/apksigner", stdout=V3_REAL_OUTPUT)
            res_sdk = self.run_verify(apk, env_overrides={"ANDROID_HOME": str(sdk)})
            self.assertEqual(res_sdk.returncode, 0, msg=res_sdk.stdout + res_sdk.stderr)

            # Fallback via PATH
            bin_dir = root / "path_bin"
            write_mock_apksigner(bin_dir / "apksigner", stdout=V3_REAL_OUTPUT)
            res_path = self.run_verify(apk, env_overrides={"PATH": f"{bin_dir}:{os.environ.get('PATH', '')}"})
            self.assertEqual(res_path.returncode, 0, msg=res_path.stdout + res_path.stderr)

            # Explicit APKSIGNER missing
            res_bad_env = self.run_verify(apk, env_overrides={"APKSIGNER": str(root / "no-such-apksigner")})
            self.assertNotEqual(res_bad_env.returncode, 0)

            # Absent from APKSIGNER, ANDROID_HOME, and PATH
            shadow_bin = root / "shadow_bin"
            shadow_bin.mkdir()
            for directory in os.environ.get("PATH", "").split(os.pathsep):
                if not directory or not Path(directory).is_dir():
                    continue
                for entry in Path(directory).iterdir():
                    if entry.name == "apksigner" or (shadow_bin / entry.name).exists():
                        continue
                    try:
                        (shadow_bin / entry.name).symlink_to(entry)
                    except OSError:
                        pass
            res_no_bin = self.run_verify(apk, env_overrides={"PATH": str(shadow_bin)})
            self.assertNotEqual(res_no_bin.returncode, 0)


if __name__ == "__main__":
    unittest.main()
