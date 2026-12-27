"""Huawei Connect API. Single app, production release, no retries of mutations."""
import argparse
import base64
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import time
from urllib.parse import urlencode, urlsplit

from sign_appgallery import APP_ID
from app_pack import inspect_app

HOST = "connect-api.cloud.huawei.com"
AUDIENCE = "https://oauth-login.cloud.huawei.com/oauth2/v3/token"


class PublishError(RuntimeError):
    pass


def token(credentials):
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import padding

    def encode(data):
        return base64.urlsafe_b64encode(data).rstrip(b"=")

    def segment(data):
        return encode(json.dumps(data, separators=(",", ":")).encode())

    key = serialization.load_pem_private_key(credentials["private_key"].encode(), password=None)
    now = int(time.time())
    header = segment({"kid": credentials["key_id"], "typ": "JWT", "alg": "PS256"})
    claims = segment({"aud": AUDIENCE, "iss": str(credentials["sub_account"]),
                      "iat": now, "exp": now + 3600})
    data = header + b"." + claims
    signature = key.sign(data, padding.PSS(mgf=padding.MGF1(hashes.SHA256()), salt_length=32),
                         hashes.SHA256())
    return (data + b"." + encode(signature)).decode("ascii")


def request(host, path, method, headers, body, operation):
    # http.client follows no redirects. Never log request URLs, headers, or server bodies.
    connection = http.client.HTTPSConnection(host, timeout=180)
    try:
        connection.request(method, path, body=body, headers=headers)
        response = connection.getresponse()
        if response.status != 200:
            raise PublishError(f"{operation}: HTTP {response.status}")
        return response.read()
    except (http.client.HTTPException, OSError, ValueError):
        raise PublishError(f"{operation}: connection failed, check Huawei before retrying") from None
    finally:
        connection.close()


class Gallery:
    def __init__(self, credentials):
        self.auth = "Bearer " + token(credentials)

    def api(self, operation, method="GET", body=None, **query):
        headers = {"Authorization": self.auth, "Content-Type": "application/json"}
        if operation == "v2/app-package-info":
            headers["appId"] = APP_ID
        else:
            query["appId"] = APP_ID
        payload = json.dumps(body).encode() if body is not None else None
        path = "/api/publish/" + operation + "?" + urlencode(query)
        result = json.loads(request(HOST, path, method, headers, payload, operation))
        code = str(result["ret"]["code"])
        if code != "0":
            safe_code = code if re.fullmatch(r"-?\d{1,12}", code) else "unknown"
            raise PublishError(f"{operation}: Huawei error {safe_code}")
        return result

    def info(self):
        return self.api("v3/app-info", lang="zh-CN", releaseType=1)

    def upload(self, file):
        data = file.read_bytes()
        digest = hashlib.sha256(data).hexdigest()
        url = self.api("v2/upload-url/for-obs", fileName=file.name,
                       contentLength=len(data), sha256=digest)["urlInfo"]
        obs = urlsplit(url["url"])
        headers = {key.lower(): value for key, value in url["headers"].items()}
        if (url["method"] != "PUT" or obs.scheme != "https" or obs.username or obs.password
                or obs.port not in (None, 443) or obs.fragment or not obs.hostname
                or headers["host"].lower() != obs.hostname
                or headers["x-amz-content-sha256"].lower() != digest
                or "transfer-encoding" in headers or "content-length" in headers):
            raise PublishError("Unexpected Huawei OBS upload parameters")
        # Only OBS headers returned by the authenticated URL service go to storage.
        path = obs.path + ("?" + obs.query if obs.query else "")
        request(obs.hostname, path, "PUT", headers, data, "OBS")
        package = self.api("v3/app-package-info", "PUT",
                           {"fileName": file.name, "objectId": url["objectId"]},
                           releaseType=1, releasePhase=0)
        if not package.get("packageId"):
            raise PublishError("Huawei did not return a package ID")
        return str(package["packageId"])

    def wait_for_package(self, package_id, version, code):
        # Huawei requires a minimum two-minute processing window before submission.
        time.sleep(120)
        for _ in range(24):
            states = self.api("v3/package/compile/status", pkgIds=package_id)["pkgStateList"]
            matches = [p for p in states if str(p["pkgId"]) == package_id]
            if len(matches) != 1 or matches[0]["successStatus"] not in (0, 1):
                raise PublishError("Huawei could not process this package")
            if matches[0]["successStatus"] == 0:
                break
            time.sleep(20)
        else:
            raise PublishError("Processing timed out, check the Huawei console")
        pkg = self.api("v2/app-package-info", packageId=package_id)["packageInfo"]
        if (str(pkg["packageId"]) != package_id or str(pkg["versionCode"]) != str(code)
                or pkg["versionName"] != version):
            raise PublishError("Processed package identity mismatch")

    def publish(self, file, version, code, notes):
        current = self.info()["appInfo"]
        if current.get("releaseState") not in (0, 7):
            raise PublishError("Check current release status before creating a submission")
        if int(current.get("onShelfVersionCode") or 0) >= int(code):
            raise PublishError("Version code must exceed the published version")
        if current.get("releaseState") == 7 and current.get("versionCode"):
            raise PublishError("A draft already has a package, review it in the Huawei console")
        package_id = self.upload(file)
        self.wait_for_package(package_id, version, code)
        latest = self.info()["appInfo"]
        if str(latest.get("versionCode")) != str(code) or latest.get("releaseState") != 7:
            raise PublishError("Huawei draft changed or is not ready")
        self.api("v3/app-language-info", "PUT", {"lang": "zh-CN", "newFeatures": notes},
                 releaseType=1, releasePhase=0)
        self.api("v3/app-submit", "POST", {"releaseType": 1, "releasePhase": 0})
        print("Submitted to Huawei for review", version, code)


def release_notes(changelog, version):
    entries = json.loads(changelog.read_text(encoding="utf-8-sig"))
    entry = next((item for item in entries if item["version"] == version), None)
    if not entry:
        raise PublishError("Missing release notes")
    lines = []
    for _, text in entry["items"]:
        if re.search(r"安卓|Android|iOS|桌面端|Windows|macOS|Linux|PR 测试包|APK", text, re.I):
            continue
        if len("\n".join(lines + [text])) <= 1000:
            lines.append(text)
    if not lines:
        raise PublishError("No applicable release notes")
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="GET only, no upload or submission")
    parser.add_argument("--signed", type=Path)
    parser.add_argument("--version")
    parser.add_argument("--code")
    args = parser.parse_args()
    secret = os.environ.pop("HUAWEI_SERVICE_B64", "")
    if not secret:
        raise PublishError("Missing HUAWEI_SERVICE_B64 in harmony-appgallery. No upload attempted.")
    creds = json.loads(base64.b64decode(secret, validate=True))
    client = Gallery(creds)
    if args.check:
        data = client.info()
        print("Huawei read-only check succeeded. State:", data["appInfo"].get("releaseState"))
        return
    if (not (args.signed and args.version and args.code)
            or os.environ.get("GITHUB_REPOSITORY") != "xjtu-dzhz/dzhz"
            or os.environ.get("GITHUB_REF") != "refs/heads/main"
            or os.environ.get("GITHUB_EVENT_NAME") not in ("push", "workflow_dispatch")
            or not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", args.version)
            or os.environ.get("RELEASE_TAG") != "v" + args.version):
        raise PublishError("Only an upstream main release may submit")
    inspect_app(args.signed, args.version, args.code)
    changelog = Path("shared/model/src/commonMain/resources/content/changelog.json")
    client.publish(args.signed, args.version, args.code, release_notes(changelog, args.version))


if __name__ == "__main__":
    try:
        main()
    except PublishError as error:
        raise SystemExit(str(error)) from None
    except Exception as error:
        raise SystemExit("AppGallery operation failed: " + type(error).__name__) from None
