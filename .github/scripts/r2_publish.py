#!/usr/bin/env python3
"""Publish stable / preview APKs and stable / preview / dev manifests to Cloudflare R2 (dl.dzhz.top)."""
import argparse
import datetime
import hashlib
import json
import os
import re
import sys
import time

DEFAULT_PUBLIC_BASE = "https://dl.dzhz.top"
DEFAULT_REPO = "xjtu-dzhz/dzhz"
CACHE_IMMUTABLE = "public, max-age=31536000, immutable"
CACHE_NO_CACHE = "no-cache"

PREVIEW_PREFIX = "apk/preview/"
VERSION_SHAPE = re.compile(r"^(\d+(?:\.\d+)*)-(beta|dev)\.(\d+)$")
SCHEME_ORDER = {"dev": 0, "beta": 1}


def require_r2_config():
    keys = ("R2_ACCOUNT_ID", "R2_ACCESS_KEY_ID", "R2_SECRET_ACCESS_KEY", "R2_BUCKET")
    vals = {k: os.environ.get(k, "").strip() for k in keys}
    if not all(vals.values()):
        return None
    vals["R2_PUBLIC_BASE"] = (os.environ.get("R2_PUBLIC_BASE", "").strip() or DEFAULT_PUBLIC_BASE).rstrip("/")
    return vals


def build_client(cfg):
    import boto3
    from botocore.config import Config

    return boto3.client(
        "s3",
        endpoint_url=f"https://{cfg['R2_ACCOUNT_ID']}.r2.cloudflarestorage.com",
        aws_access_key_id=cfg["R2_ACCESS_KEY_ID"],
        aws_secret_access_key=cfg["R2_SECRET_ACCESS_KEY"],
        region_name="auto",
        config=Config(connect_timeout=30, read_timeout=60, retries={"max_attempts": 3}),
    )


def upload_file(client, bucket: str, src: str, key: str, cache_control: str, content_type: str) -> None:
    for attempt in range(1, 4):
        try:
            client.upload_file(
                src,
                bucket,
                key,
                ExtraArgs={"CacheControl": cache_control, "ContentType": content_type},
            )
            print(f"uploaded {src} -> r2://{bucket}/{key}")
            return
        except Exception as e:  # noqa: BLE001
            if attempt == 3:
                raise
            print(f"upload {key} attempt {attempt} failed: {e}; retrying", file=sys.stderr)
            time.sleep(5 * attempt)


def upload_json(client, bucket: str, data: dict, key: str, cache_control: str) -> bytes:
    payload = json.dumps(data, ensure_ascii=False, indent=2).encode("utf-8")
    for attempt in range(1, 4):
        try:
            client.put_object(
                Bucket=bucket,
                Key=key,
                Body=payload,
                CacheControl=cache_control,
                ContentType="application/json; charset=utf-8",
            )
            print(f"uploaded manifest -> r2://{bucket}/{key}")
            return payload
        except Exception as e:  # noqa: BLE001
            if attempt == 3:
                raise
            print(f"upload {key} attempt {attempt} failed: {e}; retrying", file=sys.stderr)
            time.sleep(5 * attempt)
    raise AssertionError("unreachable")


def apk_digest_and_size(path: str) -> tuple[str, int]:
    h = hashlib.sha256()
    size = 0
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
            size += len(chunk)
    return h.hexdigest(), size


def now_utc_iso() -> str:
    return datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def verify_manifest(client, bucket: str, manifest_key: str, apk_key: str, version: str, sha256: str, size: int) -> None:
    remote = json.loads(client.get_object(Bucket=bucket, Key=manifest_key)["Body"].read())
    assert remote["versionName"] == version, remote
    assert remote["sha256"] == sha256, remote
    head = client.head_object(Bucket=bucket, Key=apk_key)
    assert head["ContentLength"] == size, (head["ContentLength"], size)
    print(f"R2 verified: {manifest_key} ({version}, {size} bytes)")


def publish_stable(client, cfg, args) -> None:
    bucket = cfg["R2_BUCKET"]
    base = cfg["R2_PUBLIC_BASE"]
    repo = os.environ.get("GITHUB_REPO", DEFAULT_REPO).strip() or DEFAULT_REPO
    version = args.version
    sha256, size = apk_digest_and_size(args.apk)
    notes = open(args.notes_file, encoding="utf-8").read()

    apk_key = f"apk/{version}/app-release.apk"
    latest_key = "apk/latest/app-release.apk"
    apk_mime = "application/vnd.android.package-archive"
    upload_file(client, bucket, args.apk, apk_key, CACHE_IMMUTABLE, apk_mime)
    upload_file(client, bucket, args.apk, latest_key, CACHE_NO_CACHE, apk_mime)

    manifest = {
        "schema": 1,
        "channel": "stable",
        "versionName": version,
        "versionCode": args.version_code,
        "apkUrl": f"{base}/{apk_key}",
        "mirrors": [
            f"https://github.com/{repo}/releases/download/v{version}/app-release.apk",
        ],
        "sha256": sha256,
        "size": size,
        "notes": notes,
        "releaseUrl": f"https://github.com/{repo}/releases/tag/v{version}",
        "publishedAt": now_utc_iso(),
    }
    upload_json(client, bucket, manifest, f"history/stable-{version}.json", CACHE_IMMUTABLE)
    upload_json(client, bucket, manifest, "stable.json", CACHE_NO_CACHE)

    verify_manifest(client, bucket, "stable.json", apk_key, version, sha256, size)
    latest_head = client.head_object(Bucket=bucket, Key=latest_key)
    assert latest_head["ContentLength"] == size, (latest_head["ContentLength"], size)


def sort_key(version: str):
    match = VERSION_SHAPE.match(version)
    if not match:
        return None
    core, scheme, number = match.groups()
    return tuple(int(part) for part in core.split(".")), SCHEME_ORDER[scheme], int(number)


def prune_previews(client, bucket: str, keep: int) -> None:
    paginator = client.get_paginator("list_objects_v2")
    found: dict[str, tuple[tuple, list[str]]] = {}
    for page in paginator.paginate(Bucket=bucket, Prefix=PREVIEW_PREFIX):
        for obj in page.get("Contents", []):
            key = obj["Key"]
            version, sep, _ = key[len(PREVIEW_PREFIX):].partition("/")
            if not sep or not version:
                continue
            sk = sort_key(version)
            if sk is None:
                continue
            found.setdefault(version, (sk, []))[1].append(key)

    ordered = sorted(found, key=lambda v: found[v][0], reverse=True)
    stale = ordered[keep:]
    print(f"R2 preview versions: {len(found)}, keeping: {len(found) - len(stale)}, pruning: {len(stale)}")
    keys = [k for v in stale for k in found[v][1]]
    for start in range(0, len(keys), 1000):
        batch = [{"Key": k} for k in keys[start:start + 1000]]
        client.delete_objects(Bucket=bucket, Delete={"Objects": batch})


def publish_preview(client, cfg, args) -> None:
    bucket = cfg["R2_BUCKET"]
    base = cfg["R2_PUBLIC_BASE"]
    repo = os.environ.get("GITHUB_REPO", DEFAULT_REPO).strip() or DEFAULT_REPO
    version = args.version
    sha256, size = apk_digest_and_size(args.apk)

    apk_key = f"apk/preview/{version}/app-preview.apk"
    upload_file(client, bucket, args.apk, apk_key, CACHE_IMMUTABLE, "application/vnd.android.package-archive")

    manifest = {
        "schema": 1,
        "channel": "preview",
        "versionName": version,
        "versionCode": args.version_code,
        "apkUrl": f"{base}/{apk_key}",
        "mirrors": [
            f"https://github.com/{repo}/releases/download/{args.tag}/xjtu-toolbox-{version}.apk",
        ],
        "sha256": sha256,
        "size": size,
        "notes": f"预览版 {version}（提交 {args.commit}）\n\n这是尚在测试的版本，仅推送给在设置中开启「接收预览版更新」的用户。",
        "releaseUrl": f"https://github.com/{repo}/releases/tag/{args.tag}",
        "publishedAt": now_utc_iso(),
    }
    upload_json(client, bucket, manifest, "preview.json", CACHE_NO_CACHE)
    verify_manifest(client, bucket, "preview.json", apk_key, version, sha256, size)
    prune_previews(client, bucket, args.keep)


def dev_manifest(releases: list, tag: str) -> dict:
    """从已发布的 Dev 资产生成清单。重跑旧构建时仍按客户端的顺序选最新版本。"""
    candidates = {}
    base = f"https://github.com/{DEFAULT_REPO}/releases"
    for release in releases:
        if release["draft"] or not release["prerelease"]:
            continue
        match = re.fullmatch(r"Dev-(\d+\.\d+\.\d+-dev\.\d+)", release.get("name") or "")
        if not match:
            continue
        version = match[1]
        expected_tag = f"v{version}"
        if release["tag_name"] != expected_tag:
            continue
        filename = f"xjtu-toolbox-dev-{version}.apk"
        url = f"{base}/download/{expected_tag}/{filename}"
        asset = next((a for a in release["assets"] if a["state"] == "uploaded"
                      and a["browser_download_url"] == url), None)
        body = release.get("body") or ""
        code = re.search(r"<!--\s*versionCode\s*:\s*(\d+)\s*-->", body, re.I)
        if not asset or not code or not int(code[1]):
            continue
        digest = re.fullmatch(r"sha256:([0-9a-f]{64})", asset.get("digest") or "")
        if not digest:
            continue
        candidates[expected_tag] = {
            "schema": 1, "channel": "dev", "versionName": version, "versionCode": int(code[1]),
            "apkUrl": url, "sha256": digest[1], "size": asset["size"], "notes": body,
            "releaseUrl": f"{base}/tag/{expected_tag}", "publishedAt": release["published_at"],
        }
    if tag not in candidates:
        raise ValueError(f"GitHub 上缺少本次发布的 Dev 包、版本码或摘要：{tag}")
    return max(candidates.values(), key=lambda m: (m["versionCode"], sort_key(m["versionName"])))


def old_dev_tags(releases: list, selected: str) -> list[str]:
    """保留 dev.json 指向的包和其余最新两版，避免残缺的新 Release 挤掉可安装的包。"""
    others = [
        r for r in releases
        if r["prerelease"] and not r["draft"] and r["tag_name"] != selected
        and re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+-dev\.[0-9]+", r["tag_name"])
    ]
    others.sort(key=lambda r: r["created_at"], reverse=True)
    return [r["tag_name"] for r in others[2:]]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_stable = sub.add_parser("stable")
    p_stable.add_argument("--apk", required=True)
    p_stable.add_argument("--version", required=True)
    p_stable.add_argument("--version-code", type=int, required=True)
    p_stable.add_argument("--notes-file", required=True)

    p_prev = sub.add_parser("preview")
    p_prev.add_argument("--apk", required=True)
    p_prev.add_argument("--version", required=True)
    p_prev.add_argument("--version-code", type=int, required=True)
    p_prev.add_argument("--tag", required=True)
    p_prev.add_argument("--commit", required=True)
    p_prev.add_argument("--keep", type=int, default=5)

    p_dev = sub.add_parser("dev", help="从标准输入读取 GitHub releases，仅上传 dev.json")
    p_dev.add_argument("--tag", required=True)

    # 其它不带版本的 JSON（如学期手账的 project_story.json）：原样传到桶根目录，不缓存
    p_json = sub.add_parser("json")
    p_json.add_argument("--src", required=True)
    p_json.add_argument("--key", required=True)

    args = parser.parse_args()
    cfg = require_r2_config()
    if cfg is None:
        print("::notice::没配 R2_ACCOUNT_ID / R2_ACCESS_KEY_ID / R2_SECRET_ACCESS_KEY / R2_BUCKET，跳过 R2 发布")
        return 0

    client = build_client(cfg)
    if args.cmd == "stable":
        publish_stable(client, cfg, args)
    elif args.cmd == "dev":
        releases = json.load(sys.stdin)
        manifest = dev_manifest(releases, args.tag)
        bucket = cfg["R2_BUCKET"]
        payload = upload_json(client, bucket, manifest, "dev.json", CACHE_NO_CACHE)
        if client.get_object(Bucket=bucket, Key="dev.json")["Body"].read() != payload:
            raise RuntimeError("R2 dev.json 回读校验失败")
        if output := os.environ.get("GITHUB_OUTPUT"):
            tags = old_dev_tags(releases, "v" + manifest["versionName"])
            with open(output, "a", encoding="utf-8") as stream:
                print("prune_tags=" + " ".join(tags), file=stream)
    elif args.cmd == "json":
        json.load(open(args.src, encoding="utf-8"))  # 传坏的 JSON 上去 App 会解析失败，先在这里拦
        upload_file(client, cfg["R2_BUCKET"], args.src, args.key, CACHE_NO_CACHE, "application/json; charset=utf-8")
    else:
        publish_preview(client, cfg, args)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
