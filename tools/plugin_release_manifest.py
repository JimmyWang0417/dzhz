#!/usr/bin/env python3
"""Generate dzhz.plugin-release.json (and optional SHA256SUMS) from signed plugin ZIPs."""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
import urllib.parse
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Sequence

SCHEMA = 1
MAX_VERSION_CODE = 2_147_483_647
SUPPORTED_RUNTIMES = {"dex", "js", "js-v1", "web", "web-ui", "declarative"}
SUPPORTED_CHANNELS = {"stable", "beta"}


class ManifestError(ValueError):
    """Raised when CLI inputs or plugin ZIP archives fail validation."""


@dataclass(frozen=True)
class ArtifactSpec:
    platform: str
    runtime: str
    path: Path


@dataclass(frozen=True)
class InspectedArtifact:
    spec: ArtifactSpec
    manifest: dict
    sha256: str
    size: int
    download: str


def normalize_runtime(raw: str) -> str:
    value = raw.strip().lower()
    if value == "js":
        return "js-v1"
    if value not in SUPPORTED_RUNTIMES:
        raise ManifestError(f"Unsupported runtime '{raw}'; expected one of {sorted(SUPPORTED_RUNTIMES)}")
    return value


def default_platform_for_runtime(runtime: str) -> str:
    return "android" if runtime == "dex" else "all"


def parse_artifact_spec(raw: str) -> ArtifactSpec:
    parts = raw.split("=", 2)
    if len(parts) == 2:
        runtime = normalize_runtime(parts[0])
        platform = default_platform_for_runtime(runtime)
        path_str = parts[1].strip()
    elif len(parts) == 3:
        platform = parts[0].strip().lower()
        if not platform:
            raise ManifestError(f"Empty platform in --artifact '{raw}'")
        runtime = normalize_runtime(parts[1])
        path_str = parts[2].strip()
    else:
        raise ManifestError(
            f"Invalid --artifact '{raw}'; expected '<runtime>=<path>' or '<platform>=<runtime>=<path>'"
        )
    if not path_str:
        raise ManifestError(f"Empty ZIP path in --artifact '{raw}'")
    return ArtifactSpec(platform=platform, runtime=runtime, path=Path(path_str))


def compute_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def inspect_zip(spec: ArtifactSpec, base_url: str) -> InspectedArtifact:
    path = spec.path
    if not path.is_file():
        raise ManifestError(f"Artifact ZIP not found: {path}")

    try:
        zf = zipfile.ZipFile(path, "r")
    except zipfile.BadZipFile as exc:
        raise ManifestError(f"Invalid ZIP archive: {path}") from exc

    with zf:
        names = set(zf.namelist())
        if "dzhz.plugin.json" not in names:
            raise ManifestError(f"{path}: missing root 'dzhz.plugin.json'")
        if "dzhz.plugin.sig" not in names:
            raise ManifestError(f"{path}: missing root 'dzhz.plugin.sig'")

        sig_bytes = zf.read("dzhz.plugin.sig")
        if not sig_bytes.strip():
            raise ManifestError(f"{path}: 'dzhz.plugin.sig' is empty")

        try:
            manifest = json.loads(zf.read("dzhz.plugin.json").decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise ManifestError(f"{path}: invalid JSON in 'dzhz.plugin.json'") from exc

    if not isinstance(manifest, dict):
        raise ManifestError(f"{path}: 'dzhz.plugin.json' must be a JSON object")

    for required_str in ("id", "name", "version", "pubkey"):
        value = manifest.get(required_str)
        if not isinstance(value, str) or not value.strip():
            raise ManifestError(f"{path}: missing or empty '{required_str}' in dzhz.plugin.json")

    version_code = manifest.get("versionCode")
    if (
        isinstance(version_code, bool)
        or not isinstance(version_code, int)
        or version_code <= 0
        or version_code > MAX_VERSION_CODE
    ):
        raise ManifestError(
            f"{path}: invalid 'versionCode' in dzhz.plugin.json (must be int in 1..{MAX_VERSION_CODE})"
        )

    sha256 = compute_sha256(path)
    size = path.stat().st_size
    download = f"{base_url.rstrip('/')}/{urllib.parse.quote(path.name, safe='')}"
    return InspectedArtifact(spec=spec, manifest=manifest, sha256=sha256, size=size, download=download)


def _extract_author(manifest: dict) -> tuple[str, str]:
    raw_author = manifest.get("author")
    author_name = ""
    author_url = ""
    if isinstance(raw_author, dict):
        author_name = str(raw_author.get("name", "")).strip()
        author_url = str(raw_author.get("url", "")).strip()
    elif isinstance(raw_author, str):
        author_name = raw_author.strip()
    if isinstance(manifest.get("authorUrl"), str) and manifest["authorUrl"].strip():
        author_url = manifest["authorUrl"].strip()
    return author_name, author_url


def _extract_string_list(manifest: dict, key: str) -> list[str]:
    raw = manifest.get(key)
    if not isinstance(raw, list):
        return []
    return [str(item).strip() for item in raw if isinstance(item, str) and item.strip()]


BLOCKED_HOST_SUFFIXES = (".localhost", ".local", ".internal", ".arpa")


def _is_hex_literal(label: str) -> bool:
    return (
        len(label) > 2
        and label.startswith("0x")
        and all(ch in "0123456789abcdef" for ch in label[2:])
    )


def _looks_numeric_host(labels: list[str]) -> bool:
    return labels[-1][0].isdigit() or all(
        label.isdigit() or _is_hex_literal(label) for label in labels
    )


def _parse_canonical_ipv4(labels: list[str]) -> tuple[int, int, int, int] | None:
    if len(labels) != 4:
        return None
    octets: list[int] = []
    for part in labels:
        if not part or not part.isascii() or not part.isdigit():
            return None
        if len(part) > 1 and part[0] == "0":
            return None
        val = int(part)
        if val < 0 or val > 255:
            return None
        octets.append(val)
    return (octets[0], octets[1], octets[2], octets[3])


def _is_blocked_ipv4(octets: tuple[int, int, int, int]) -> bool:
    a, b, c, _ = octets
    return (
        a == 0
        or a == 10
        or a == 127
        or a >= 224
        or (a == 100 and 64 <= b <= 127)
        or (a == 169 and b == 254)
        or (a == 172 and 16 <= b <= 31)
        or (a == 192 and b == 0 and c in (0, 2))
        or (a == 192 and b == 168)
        or (a == 198 and b in (18, 19))
        or (a == 198 and b == 51 and c == 100)
        or (a == 203 and b == 0 and c == 113)
    )


def _is_valid_dns_label(label: str) -> bool:
    return (
        bool(label)
        and not label.startswith("-")
        and not label.endswith("-")
        and all(ch.isascii() and (ch.islower() or ch.isdigit() or ch == "-") for ch in label)
    )


def _validate_public_https_url(raw_url: str, flag_name: str) -> str:
    if not raw_url or any(ord(ch) <= 32 or ord(ch) == 127 or ch == "\\" for ch in raw_url):
        raise ManifestError(f"{flag_name} must be a valid public https:// URL (got '{raw_url}')")
    scheme_sep = raw_url.find("://")
    if scheme_sep <= 0 or raw_url[:scheme_sep].lower() != "https":
        raise ManifestError(f"{flag_name} must start with https:// (got '{raw_url}')")
    rest = raw_url[scheme_sep + 3 :].split("#", 1)[0].split("?", 1)[0]
    authority = rest.split("/", 1)[0]
    if not authority or "@" in authority or "[" in authority or "]" in authority:
        raise ManifestError(f"{flag_name} has forbidden authority '{authority}'")
    if ":" in authority:
        host, port = authority.split(":", 1)
        if not host or port != "443":
            raise ManifestError(f"{flag_name} has unsupported port or host '{authority}'")
    else:
        host = authority
    host = host.lower()
    if (
        not host
        or "." not in host
        or host.startswith(".")
        or host.endswith(".")
        or host == "localhost"
        or any(host.endswith(suffix) for suffix in BLOCKED_HOST_SUFFIXES)
    ):
        raise ManifestError(f"{flag_name} has blocked host '{host}'")
    labels = host.split(".")
    if not all(_is_valid_dns_label(label) for label in labels):
        raise ManifestError(f"{flag_name} has invalid hostname '{host}'")
    if _looks_numeric_host(labels):
        ipv4 = _parse_canonical_ipv4(labels)
        if ipv4 is None or _is_blocked_ipv4(ipv4):
            raise ManifestError(f"{flag_name} has blocked IP host '{host}'")
    return raw_url


def _validate_manifest_inputs(
    specs: Sequence[ArtifactSpec],
    base_url: str,
    channel: str,
    notes_url: str,
) -> tuple[str, str, str]:
    if not specs:
        raise ManifestError("At least one --artifact must be provided")

    base_url = _validate_public_https_url(base_url.strip(), "--base-url")

    channel = channel.strip().lower()
    if channel not in SUPPORTED_CHANNELS:
        raise ManifestError(f"Unsupported --channel '{channel}'; expected 'stable' or 'beta'")

    notes_url = notes_url.strip()
    if notes_url:
        notes_url = _validate_public_https_url(notes_url, "--notes-url")

    return base_url, channel, notes_url


def _validate_unique_names(inspected: Sequence[InspectedArtifact]) -> None:
    seen_names: set[str] = set()
    for item in inspected:
        name = item.spec.path.name
        if name in seen_names:
            raise ManifestError(f"Duplicate artifact filename '{name}'; each artifact ZIP must have a unique filename")
        seen_names.add(name)


def _validate_identity_fields(inspected: Sequence[InspectedArtifact]) -> None:
    first = inspected[0]
    identity_fields = ("id", "version", "versionCode", "pubkey")
    for item in inspected[1:]:
        for field in identity_fields:
            if item.manifest[field] != first.manifest[field]:
                raise ManifestError(
                    f"Artifact metadata mismatch for '{field}': "
                    f"{first.spec.path.name} has {first.manifest[field]!r}, "
                    f"but {item.spec.path.name} has {item.manifest[field]!r}"
                )


def _normalize_min_host(manifest: dict, primary_key: str, fallback_key: str) -> int:
    value = manifest.get(primary_key, manifest.get(fallback_key, 0))
    if isinstance(value, bool) or not isinstance(value, int) or value < 0:
        return 0
    return value


def _build_artifacts(
    inspected: Sequence[InspectedArtifact],
) -> tuple[list[dict], list[tuple[str, str]], InspectedArtifact | None]:
    artifacts_json: list[dict] = []
    checksums: list[tuple[str, str]] = []
    dex_artifact: InspectedArtifact | None = None

    for item in inspected:
        artifacts_json.append(
            {
                "platform": item.spec.platform,
                "runtime": item.spec.runtime,
                "minHostVersionCode": _normalize_min_host(
                    item.manifest,
                    "minHostVersionCode",
                    "minAppVersionCode",
                ),
                "requiredCapabilities": _extract_string_list(item.manifest, "requiredCapabilities"),
                "optionalCapabilities": _extract_string_list(item.manifest, "optionalCapabilities"),
                "download": item.download,
                "mirrors": [],
                "sha256": item.sha256,
                "size": item.size,
            }
        )
        checksums.append((item.sha256, item.spec.path.name))
        if item.spec.runtime == "dex" and dex_artifact is None:
            dex_artifact = item

    return artifacts_json, checksums, dex_artifact


def build_release_manifest(
    specs: Sequence[ArtifactSpec],
    base_url: str,
    channel: str = "stable",
    notes: str = "",
    notes_url: str = "",
) -> tuple[dict, list[tuple[str, str]]]:
    base_url, channel, notes_url = _validate_manifest_inputs(specs, base_url, channel, notes_url)
    inspected = [inspect_zip(spec, base_url) for spec in specs]
    _validate_unique_names(inspected)
    _validate_identity_fields(inspected)

    artifacts_json, checksums, dex_artifact = _build_artifacts(inspected)
    first = inspected[0]
    primary = dex_artifact if dex_artifact is not None else first
    author_name, author_url = _extract_author(primary.manifest)
    base_min_host = _normalize_min_host(primary.manifest, "minAppVersionCode", "minHostVersionCode")

    release_doc: dict = {
        "schema": SCHEMA,
        "id": first.manifest["id"].strip(),
        "name": first.manifest["name"].strip(),
        "summary": str(primary.manifest.get("summary", "")).strip(),
        "version": first.manifest["version"].strip(),
        "versionCode": first.manifest["versionCode"],
        "channel": channel,
        "type": "dex" if dex_artifact is not None else first.spec.runtime,
        "author": author_name,
        "authorUrl": author_url,
        "projectUrl": str(primary.manifest.get("projectUrl", "")).strip(),
        "notes": notes,
        "notesUrl": notes_url,
        "minAppVersionCode": base_min_host,
        "requiredCapabilities": _extract_string_list(primary.manifest, "requiredCapabilities"),
        "optionalCapabilities": _extract_string_list(primary.manifest, "optionalCapabilities"),
        "tags": _extract_string_list(first.manifest, "tags"),
        "iconName": str(first.manifest.get("iconName", "")).strip(),
        "artifacts": artifacts_json,
    }

    # Populate legacy top-level download/sha256/size strictly from dex artifact
    # so older Android clients never attempt to install a non-DEX artifact as DEX.
    if dex_artifact is not None:
        release_doc["download"] = dex_artifact.download
        release_doc["mirrors"] = []
        release_doc["sha256"] = dex_artifact.sha256
        release_doc["size"] = dex_artifact.size

    return release_doc, checksums


def write_sha256sums(path: Path, checksums: Sequence[tuple[str, str]]) -> None:
    lines = [f"{digest}  {name}\n" for digest, name in checksums]
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("".join(lines), encoding="utf-8")


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Build dzhz.plugin-release.json from signed plugin ZIPs.")
    parser.add_argument(
        "--artifact",
        action="append",
        required=True,
        help="Repeatable: '<runtime>=<zip_path>' or '<platform>=<runtime>=<zip_path>'",
    )
    parser.add_argument("--base-url", required=True, help="HTTPS base URL where release assets are hosted")
    parser.add_argument("--channel", default="stable", choices=sorted(SUPPORTED_CHANNELS))
    parser.add_argument("--notes", default="", help="Release notes text")
    parser.add_argument("--notes-file", default="", help="Read release notes text from UTF-8 file")
    parser.add_argument("--notes-url", default="", help="Optional HTTPS link to release notes")
    parser.add_argument("--out", default="dzhz.plugin-release.json", help="Output manifest JSON path")
    parser.add_argument("--sha256sums", default="", help="Optional output path for SHA256SUMS")
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        notes = args.notes
        if args.notes_file:
            notes = Path(args.notes_file).read_text(encoding="utf-8")
        specs = [parse_artifact_spec(raw) for raw in args.artifact]
        doc, checksums = build_release_manifest(
            specs=specs,
            base_url=args.base_url,
            channel=args.channel,
            notes=notes,
            notes_url=args.notes_url,
        )
        out_path = Path(args.out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(doc, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        if args.sha256sums:
            write_sha256sums(Path(args.sha256sums), checksums)
        return 0
    except ManifestError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    except OSError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
