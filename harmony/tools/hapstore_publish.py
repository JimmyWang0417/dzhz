#!/usr/bin/env python3
"""Offline-first CI dry-run and publish orchestrator for HAP Store."""

from __future__ import annotations

import argparse
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import sys

_TOOLS_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_DIR)

import hapstore_cli


API_KEY_PATTERN = re.compile(r"hso_[0-9a-f]{64}")
APP_ID_PATTERN = re.compile(r"[1-9][0-9]*")
CATEGORY_PATTERN = re.compile(r"[a-zA-Z0-9_-]+")
CHECKSUM_LINE_PATTERN = re.compile(r"([0-9a-fA-F]{64})\s+\*?(.+)")
TRUNCATION_NOTICE = "\n\n……（完整更新日志请见应用内「设置 → 关于 → 更新日志」）"
SUBMISSION_STATUS_LABELS = {0: "待审核", 1: "已上架"}
OTHER_PLATFORMS = re.compile(r"安卓|Android|iOS|桌面端|Windows|macOS|Linux|PR 测试包|APK", re.I)
EDIT_URL = re.compile(rf"https://{re.escape(hapstore_cli.HOST)}/[A-Za-z0-9_./-]+(?:\?[A-Za-z0-9_.=&-]+)?")


def parse_key_value_file(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    for raw_line in path.read_text(encoding="utf-8-sig").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        key = key.strip()
        if key:
            if key in values:
                raise ValueError("安装包来源记录中包含重复字段")
            values[key] = value.strip()
    return values


def render_harmony_notes(
    version: str,
    changelog_path: Path,
    version_code: str | None = None,
    commit: str | None = None,
    max_chars: int = 10000,
) -> str:
    entries = json.loads(changelog_path.read_text(encoding="utf-8-sig"))
    if not isinstance(entries, list):
        raise TypeError(f"{changelog_path}: root element must be a JSON array")

    entry = next(
        (item for item in entries if isinstance(item, dict) and item.get("version") == version),
        None,
    )

    body_lines = [f"## 岱宗盒子鸿蒙版 v{version}", ""]
    if entry is None:
        body_lines.append("本次更新见应用内「设置 → 关于 → 更新日志」。")
    else:
        items = [item for item in entry.get("items") or [] if not OTHER_PLATFORMS.search(item[1])]
        issues = [issue for issue in entry.get("issues") or [] if not OTHER_PLATFORMS.search(issue)]
        if items:
            body_lines.append("### 更新内容")
            body_lines.append("")
            for item in items:
                emoji, text = item
                body_lines.append(f"- {emoji} {text}")
            body_lines.append("")
        if issues:
            body_lines.append("### 已知问题")
            body_lines.append("")
            for issue in issues:
                body_lines.append(f"- {issue}")
            body_lines.append("")
        if not items and not issues:
            body_lines.append("本次更新见应用内「设置 → 关于 → 更新日志」。")

    body = "\n".join(body_lines).rstrip()

    meta_parts: list[str] = []
    if version_code and str(version_code).strip():
        meta_parts.append(f"versionCode: {str(version_code).strip()}")
    if commit and str(commit).strip():
        meta_parts.append(f"commit: {str(commit).strip()[:8]}")

    if meta_parts:
        footer = f"---\n鸿蒙 ARM64 未签名安装包（{'，'.join(meta_parts)}）。"
    else:
        footer = "---\n鸿蒙 ARM64 未签名安装包。"

    full_notes = f"{body}\n\n{footer}"
    if len(full_notes) <= max_chars:
        return full_notes

    footer_suffix = f"\n\n{footer}"
    body_budget = max_chars - len(TRUNCATION_NOTICE) - len(footer_suffix)
    if body_budget <= 0:
        return TRUNCATION_NOTICE.strip()[:max_chars]

    sliced = body[:body_budget]
    last_newline = sliced.rfind("\n")
    if last_newline > 0:
        sliced = sliced[:last_newline]
    truncated = f"{sliced.rstrip()}{TRUNCATION_NOTICE}{footer_suffix}"
    if len(truncated) > max_chars:
        overflow = len(truncated) - max_chars
        sliced = sliced[: max(0, len(sliced) - overflow)]
        truncated = f"{sliced.rstrip()}{TRUNCATION_NOTICE}{footer_suffix}"
    return truncated


def compute_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while True:
            chunk = stream.read(hapstore_cli.CHUNK_SIZE)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest().lower()


def verify_sha256_manifest(package_path: Path, checksums_path: Path) -> str:
    if not checksums_path.is_file():
        raise ValueError(f"未找到校验清单文件：{checksums_path}")
    matched_digests: set[str] = set()
    for raw_line in checksums_path.read_text(encoding="utf-8-sig").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        match = CHECKSUM_LINE_PATTERN.fullmatch(line)
        if not match:
            continue
        expected_hex, raw_name = match.groups()
        if Path(raw_name.strip()).name == package_path.name:
            matched_digests.add(expected_hex.lower())
    if not matched_digests:
        raise ValueError(f"校验清单 {checksums_path.name} 中未找到安装包 {package_path.name} 的记录。")
    if len(matched_digests) > 1:
        raise ValueError(f"校验清单 {checksums_path.name} 中存在多条冲突的 {package_path.name} 摘要。")
    expected = next(iter(matched_digests))
    actual = compute_sha256(package_path)
    if actual != expected:
        raise ValueError(
            f"安装包 SHA-256 校验失败：期望 {expected}，实际 {actual}。"
        )
    return actual


def verify_marker(verified_marker_path: Path) -> None:
    if not verified_marker_path.is_file():
        raise ValueError(f"未找到包校验标记文件：{verified_marker_path}")
    text = verified_marker_path.read_text(encoding="utf-8-sig")
    if "HAP validation passed" not in text:
        raise ValueError(f"包校验标记文件 {verified_marker_path.name} 未包含通过标记。")


def validate_api_key_format(key: str) -> bool:
    return bool(API_KEY_PATTERN.fullmatch(key))


def parse_positive_app_id(raw: str) -> int:
    text = raw.strip()
    if not APP_ID_PATTERN.fullmatch(text):
        raise ValueError(
            "HAPSTORE_APP_ID 必须是正整数（取自「个人中心 → 我的投稿」编辑地址中的数字 ID）。"
        )
    return int(text)


def format_step_summary(report: dict) -> str:
    size_bytes = int(report.get("package_size_bytes") or 0)
    size_mib = size_bytes / (1024 * 1024)
    version = report.get("version") or "unknown"
    version_code = report.get("version_code")
    version_label = f"{version} ({version_code})" if version_code else str(version)
    missing = report.get("missing_for_live_publish") or []
    lines = [
        f"### HAP Store {report.get('mode')} ({report.get('operation')})",
        "",
        f"- **安装包**: `{report.get('package')}` ({size_bytes:,} B / {size_mib:.2f} MiB)",
        f"- **SHA-256**: `{report.get('package_sha256')}`",
        f"- **版本**: `{version_label}`",
        f"- **校验清单 / 标记**: checksum={report.get('checksum_verified')} · marker={report.get('verified_marker_checked')}",
        f"- **更新说明长度**: {report.get('notes_length')} 字符",
        f"- **网络请求**: {'已发送' if report.get('network_called') else '未发送（仅离线校验）'}",
        f"- **真实发布就绪**: {'是' if report.get('ready_for_live_publish') else '否'}",
    ]
    if missing:
        lines.append(f"- **待配置项**: {', '.join(f'`{item}`' for item in missing)}")
    if report.get("login_status") == "success":
        lines.append(f"- **密钥登录校验**: `{report['login_status']}`")
    response = report.get("response")
    if isinstance(response, dict):
        if APP_ID_PATTERN.fullmatch(str(response.get("id"))):
            lines.append(f"- **投稿 ID**: `{response['id']}`")
        edit_url = response.get("edit_url") or response.get("url")
        if isinstance(edit_url, str) and EDIT_URL.fullmatch(edit_url):
            lines.append(f"- **编辑地址**: {edit_url}")
        status_val = response.get("submission_status")
        if type(status_val) is int:
            status_label = SUBMISSION_STATUS_LABELS.get(status_val, str(status_val))
            lines.append(f"- **审核状态**: {status_label} (`{status_val}`)")
    return "\n".join(lines)


def _redact(text: str, secret: str) -> str:
    if secret:
        return text.replace(secret, "[REDACTED]")
    return text


def run_publish(
    *,
    mode: str,
    operation: str,
    package: Path,
    checksums: Path | None = None,
    verified_marker: Path | None = None,
    version: str | None = None,
    version_code: str | None = None,
    version_properties: Path | None = None,
    changelog: Path | None = None,
    notes_file: Path | None = None,
    app_id: str | None = None,
    name: str | None = None,
    description_file: Path | None = None,
    categories: list[str] | None = None,
    developer: str | None = None,
    repo_url: str | None = None,
    commit: str | None = None,
    expected_repository: str | None = None,
    api_key: str | None = None,
    notes_out: Path | None = None,
    report_out: Path | None = None,
    summary_out: Path | None = None,
) -> dict:
    if mode not in {"dry-run", "publish"}:
        raise ValueError(f"不支持的运行模式：{mode}")
    if operation not in {"update", "submit"}:
        raise ValueError(f"不支持的操作类型：{operation}")

    extension = package.suffix.lower()
    if extension not in {".hap", ".app", ".hsp"} or not package.is_file():
        raise ValueError("请选择本机的 .hap、.app 或 .hsp 安装包。")
    package_size_bytes = package.stat().st_size
    if not 0 < package_size_bytes <= hapstore_cli.MAX_FILE_SIZE:
        raise ValueError("安装包大小超出 2 GiB，或文件为空。")

    checksum_verified = False
    if checksums is not None:
        package_sha256 = verify_sha256_manifest(package, checksums)
        checksum_verified = True
    else:
        package_sha256 = compute_sha256(package)

    verified_marker_checked = False
    if verified_marker is not None:
        verify_marker(verified_marker)
        verified_marker_checked = True

    resolved_version = (version or "").strip() or None
    resolved_version_code = (version_code or "").strip() or None
    if expected_repository is not None and version_properties is None:
        raise ValueError("缺少安装包来源记录")
    if version_properties is not None:
        props = parse_key_value_file(version_properties)
        if expected_repository is not None and (
            not re.fullmatch(r"[0-9a-f]{40}", commit or "")
            or props.get("source") != f"{expected_repository}@{commit}"
            or props.get("abi") != "arm64-v8a"
            or props.get("signing") != "unsigned"
            or not re.fullmatch(r"[a-zA-Z0-9_.-]+", props.get("versionName", ""))
            or not APP_ID_PATTERN.fullmatch(props.get("versionCode", ""))
            or (resolved_version and resolved_version != props["versionName"])
            or (resolved_version_code and resolved_version_code != props["versionCode"])
        ):
            raise ValueError("安装包来源、架构、签名状态或版本与当前构建不符")
        if not resolved_version:
            resolved_version = props.get("versionName") or None
        if not resolved_version_code:
            resolved_version_code = props.get("versionCode") or None

    if notes_file is not None:
        notes = hapstore_cli.read_markdown(notes_file)
    elif resolved_version and changelog is not None:
        notes = render_harmony_notes(
            resolved_version,
            changelog,
            version_code=resolved_version_code,
            commit=commit,
        )
    else:
        notes = None

    if notes is not None and len(notes) > 10000:
        raise ValueError("更新说明超过 10000 字。")

    if notes_out is not None and notes is not None:
        notes_out.parent.mkdir(parents=True, exist_ok=True)
        notes_out.write_text(notes, encoding="utf-8")

    missing_for_live_publish: list[str] = []
    parsed_app_id: int | None = None
    app_id_configured = False
    description_text: str | None = None
    cleaned_categories: list[str] = []

    if operation == "update":
        raw_app_id = (app_id or "").strip()
        if raw_app_id:
            parsed_app_id = parse_positive_app_id(raw_app_id)
            app_id_configured = True
        elif mode == "publish":
            raise ValueError(
                "缺少 HAPSTORE_APP_ID，请在 GitHub Repository Variables 配置本人投稿 ID。"
            )
        else:
            missing_for_live_publish.append("HAPSTORE_APP_ID")
    else:
        if not (name or "").strip():
            raise ValueError("新投稿必须提供非空的 --name。")
        if description_file is None or not description_file.is_file():
            raise ValueError("新投稿必须提供有效的 --description-file。")
        description_text = hapstore_cli.read_markdown(description_file)
        cleaned_categories = [c.strip() for c in (categories or []) if c and c.strip()]
        if not cleaned_categories:
            raise ValueError("新投稿必须至少提供一个 --category。")
        for category in cleaned_categories:
            if not CATEGORY_PATTERN.fullmatch(category):
                raise ValueError(f"无效的设备分类代码：{category}")

    raw_key = (api_key or "").strip()
    api_key_configured = bool(raw_key)
    api_key_format_valid = validate_api_key_format(raw_key) if api_key_configured else False
    if api_key_configured and not api_key_format_valid:
        raise ValueError(
            f"HAPSTORE_API_KEY 格式无效，请使用 {hapstore_cli.KEY_PAGE} 生成的开放 API 密钥。"
        )
    if not api_key_configured:
        if mode == "publish":
            raise ValueError(
                f"缺少 HAPSTORE_API_KEY，请在 GitHub 的 harmony-hapstore 环境中配置来自 {hapstore_cli.KEY_PAGE} 的开放 API 密钥。"
            )
        missing_for_live_publish.append("HAPSTORE_API_KEY")

    report: dict = {
        "mode": mode,
        "operation": operation,
        "endpoint": f"https://{hapstore_cli.HOST}{hapstore_cli.ENDPOINT}",
        "package": package.name,
        "package_size_bytes": package_size_bytes,
        "package_sha256": package_sha256,
        "checksum_verified": checksum_verified,
        "verified_marker_checked": verified_marker_checked,
        "version": resolved_version,
        "version_code": resolved_version_code,
        "notes_length": len(notes) if notes is not None else 0,
        "app_id": parsed_app_id,
        "app_id_configured": app_id_configured,
        "api_key_configured": api_key_configured,
        "api_key_format_valid": api_key_format_valid,
        "missing_for_live_publish": missing_for_live_publish,
        "ready_for_live_publish": not missing_for_live_publish,
        "network_called": False,
    }

    if mode == "publish":
        login_result = hapstore_cli.request(raw_key)
        fields: dict = {"update_notes": notes}
        if operation == "update":
            fields["id"] = parsed_app_id
        else:
            fields.update(
                name=(name or "").strip(),
                description=description_text,
                categories=",".join(cleaned_categories),
                developer=developer,
                repo_url=repo_url,
            )
        upload_result = hapstore_cli.request(raw_key, operation, package, fields)
        report["network_called"] = True
        report["login_status"] = login_result.get("status")
        report["response"] = upload_result

    if report_out is not None:
        report_out.parent.mkdir(parents=True, exist_ok=True)
        report_out.write_text(
            json.dumps(report, indent=2, ensure_ascii=False) + "\n",
            encoding="utf-8",
        )
    if summary_out is not None:
        summary_out.parent.mkdir(parents=True, exist_ok=True)
        with summary_out.open("a", encoding="utf-8") as stream:
            stream.write(format_step_summary(report) + "\n")

    return report


def argument_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Validate HarmonyOS HAP artifacts offline and optionally publish via HAP Store CLI."
    )
    parser.add_argument("--mode", choices=("dry-run", "publish"), default="dry-run")
    parser.add_argument("--operation", choices=("update", "submit"), default="update")
    parser.add_argument("--package", type=Path, required=True)
    parser.add_argument("--checksums", type=Path)
    parser.add_argument("--verified-marker", type=Path)
    parser.add_argument("--version")
    parser.add_argument("--version-code")
    parser.add_argument("--version-properties", type=Path)
    parser.add_argument("--changelog", type=Path)
    parser.add_argument("--notes-file", type=Path)
    parser.add_argument("--app-id", default=os.environ.get("HAPSTORE_APP_ID", ""))
    parser.add_argument("--name")
    parser.add_argument("--description-file", type=Path)
    parser.add_argument("--category", action="append")
    parser.add_argument("--developer")
    parser.add_argument("--repo-url")
    parser.add_argument("--commit")
    parser.add_argument("--expected-repository", help="Require a matching CI source.txt and full --commit.")
    parser.add_argument("--notes-out", type=Path)
    parser.add_argument("--report-out", type=Path)
    parser.add_argument("--summary-out", type=Path)
    return parser


def main(argv: list[str] | None = None) -> int:
    args = argument_parser().parse_args(argv)
    api_key = os.environ.get("HAPSTORE_API_KEY", "")
    try:
        report = run_publish(
            mode=args.mode,
            operation=args.operation,
            package=args.package,
            checksums=args.checksums,
            verified_marker=args.verified_marker,
            version=args.version,
            version_code=args.version_code,
            version_properties=args.version_properties,
            changelog=args.changelog,
            notes_file=args.notes_file,
            app_id=args.app_id,
            name=args.name,
            description_file=args.description_file,
            categories=args.category,
            developer=args.developer,
            repo_url=args.repo_url,
            commit=args.commit,
            expected_repository=args.expected_repository,
            api_key=api_key,
            notes_out=args.notes_out,
            report_out=args.report_out,
            summary_out=args.summary_out,
        )
        print(json.dumps(report, ensure_ascii=False))
        return 0
    except (ValueError, OSError, TypeError, json.JSONDecodeError, http.client.HTTPException, EOFError) as error:
        message = _redact(str(error), api_key.strip())
        print(f"操作失败：{message}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        return 130


if __name__ == "__main__":
    sys.exit(main())
