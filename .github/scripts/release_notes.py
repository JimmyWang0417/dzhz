#!/usr/bin/env python3
"""Render GitHub Release / update manifest markdown notes from changelog.json."""

import argparse
import json
import sys

DEFAULT_CHANGELOG = "shared/model/src/commonMain/resources/content/changelog.json"


def render_release_notes(ver: str, changelog_path: str = DEFAULT_CHANGELOG) -> str:
    with open(changelog_path, encoding="utf-8") as f:
        entries = json.load(f)
    if not isinstance(entries, list):
        raise TypeError(f"{changelog_path}: root element must be a JSON array")

    entry = next(
        (e for e in entries if isinstance(e, dict) and e.get("version") == ver),
        None,
    )
    if entry is None:
        return f"## 岱宗盒子 v{ver}\n\n本次更新见应用内「设置 → 关于 → 更新日志」。"

    items = entry.get("items") or []
    issues = entry.get("issues") or []

    out = [f"## 岱宗盒子 v{ver}", ""]
    if items:
        out.append("### 更新内容")
        out.append("")
        for emoji, text in items:
            out.append(f"- {emoji} {text}")
        out.append("")
    if issues:
        out.append("### 已知问题")
        out.append("")
        for issue in issues:
            out.append(f"- {issue}")
        out.append("")
    out.append("---")
    out.append("APK 已附在本 Release，可直接下载安装。")
    return "\n".join(out)


def self_test(changelog_path: str) -> None:
    with_issues = render_release_notes("6.6.6", changelog_path)
    assert with_issues.startswith("## 岱宗盒子 v6.6.6\n\n### 更新内容\n\n- "), with_issues
    assert "\n### 已知问题\n\n- " in with_issues, with_issues
    assert with_issues.endswith("\n---\nAPK 已附在本 Release，可直接下载安装。"), with_issues

    without_issues = render_release_notes("6.7.0", changelog_path)
    assert without_issues.startswith("## 岱宗盒子 v6.7.0\n\n### 更新内容\n\n- "), without_issues
    assert "### 已知问题" not in without_issues, without_issues
    assert without_issues.endswith("\n---\nAPK 已附在本 Release，可直接下载安装。"), without_issues

    missing = render_release_notes("99.99.99", changelog_path)
    assert missing == "## 岱宗盒子 v99.99.99\n\n本次更新见应用内「设置 → 关于 → 更新日志」。", missing

    print("release_notes.py self-test ok (6.6.6, 6.7.0, 99.99.99)")


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate release notes Markdown from changelog.json")
    parser.add_argument("--version", help="Version name to render (e.g. 6.7.0)")
    parser.add_argument("--changelog", default=DEFAULT_CHANGELOG, help="Path to changelog.json")
    parser.add_argument("--self-test", action="store_true", help="Run built-in sanity checks against changelog.json")
    args = parser.parse_args()

    if args.self_test:
        self_test(args.changelog)
        return 0
    if not args.version:
        parser.error("--version is required unless --self-test is specified")
    print(render_release_notes(args.version, args.changelog))
    return 0


if __name__ == "__main__":
    sys.exit(main())
