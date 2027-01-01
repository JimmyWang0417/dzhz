"""Sign only the official release App Pack. No credentials are needed by the build."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import ssl
import subprocess
import sys
import tempfile
import time

from app_pack import BUNDLE, inspect_app

APP_ID = "6917625604685586470"
# Taken from the verified 26.0.1.450 command line tools, never trust a JAR from an artifact.
SIGN_TOOL_SHA256 = "ba6db1f9b9a254391bc4dedeacbeb599a95475777e6bdd79d752f4d6f1bb0353"
CERT_SHA256 = "1e1d56fe29528c1520a7015af4997bd96a9a5b1bb277cfb219fd9b649e3ccf19"


def certificate_hashes(text):
    pems = re.findall(r"-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----", text, re.S)
    return {hashlib.sha256(ssl.PEM_cert_to_DER_cert(pem)).hexdigest() for pem in pems}


def verify_profile(result):
    info = result["content"]
    bundle = info["bundle-info"]
    validity = info["validity"]
    if (result["verifiedPassed"] is not True or info["type"] != "release"
            or info["app-distribution-type"] != "app_gallery"
            or bundle["bundle-name"] != BUNDLE or str(bundle["app-identifier"]) != APP_ID
            or not validity["not-before"] <= time.time() < validity["not-after"]
            or certificate_hashes(bundle["distribution-certificate"]) != {CERT_SHA256}):
        raise ValueError("Untrusted, expired or mismatched AppGallery Profile")


def run_java(stage, *args, password=None):
    # Do not pass any secrets or JVM option overrides to the child process.
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "SystemRoot", "TEMP", "TMP", "HOME")
           if k in os.environ}
    proc = subprocess.run(["java", *args], env=env, cwd=stage, timeout=180,
                          input=password, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    if proc.returncode:
        raise RuntimeError("Huawei signing step failed: " + (str(args[2]) if not password else "sign-app"))


def check_tool(tool):
    if hashlib.sha256(tool.read_bytes()).hexdigest() != SIGN_TOOL_SHA256:
        raise ValueError("Signing SDK checksum mismatch")


def sign(source, output, tool, version, code):
    source, tool = source.resolve(), tool.resolve()
    check_tool(tool)
    if source == output.resolve() or output.exists():
        raise ValueError("Use a fresh output file")
    inspect_app(source, version, code)
    with tempfile.TemporaryDirectory(prefix="gallery-") as directory:
        stage = Path(directory)
        p12, cert, profile = (stage / ("release." + ext) for ext in ("p12", "cer", "p7b"))
        for dest in (p12, cert, profile):
            name = "HARMONY_" + dest.suffix[1:].upper() + "_B64"
            dest.write_bytes(base64.b64decode(os.environ.pop(name), validate=True))
        password = os.environ.pop("HARMONY_KEY_PASSWORD")
        if not password or "\n" in password or "\r" in password:
            raise ValueError("Invalid keystore password")
        if CERT_SHA256 not in certificate_hashes(cert.read_text("ascii")):
            raise ValueError("Unexpected release certificate")
        check = stage / "profile.json"
        run_java(stage, "-jar", tool, "verify-profile", "-inFile", profile, "-outFile", check)
        verify_profile(json.loads(check.read_text("utf-8")))
        signed = stage / "signed.app"
        run_java(stage, "-cp", tool, Path(__file__).with_name("ReleaseSigner.java").resolve(),
                 p12, cert, profile, source, signed, password=(password + "\n").encode())
        extracted, chain = stage / "verified.p7b", stage / "verified.cer"
        run_java(stage, "-jar", tool, "verify-app", "-inFile", signed,
                 "-outProfile", extracted, "-outCertChain", chain)
        # The tool includes human-readable issuer/subject text between ASCII PEM blocks.
        if (profile.read_bytes() != extracted.read_bytes()
                or CERT_SHA256 not in certificate_hashes(chain.read_text("utf-8", errors="replace"))):
            raise ValueError("Signed APP contains different credentials")
        inspect_app(signed, version, code)
        shutil.copyfile(signed, output)
        print("Verified AppGallery signature", BUNDLE, version, code,
              hashlib.sha256(output.read_bytes()).hexdigest())


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--check-tool":
        check_tool(Path(sys.argv[2]))
        sys.exit(0)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("tool", type=Path)
    parser.add_argument("version")
    parser.add_argument("code")
    args = parser.parse_args()
    sign(args.source, args.output, args.tool, args.version, args.code)
