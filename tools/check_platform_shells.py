#!/usr/bin/env python3
"""Ratcheting guard against UI/Compose growth in platform shell source sets.

Counts `.kt` files, lines, and `@Composable` occurrences across platform shells
and exits non-zero if any shell's `@Composable` count exceeds its baseline ceiling.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

# Ratcheting ceilings: each platform shell may only shrink or stay flat.
# Run with --update to lower ceilings after moving UI into shared :feature:* modules.
BASELINE: dict[str, int] = {
    "app/src/main/java": 242,
    "desktop/src/main": 58,
    "web/src/wasmJsMain": 53,
    "ios/src/iosMain": 126,
    "harmony/client/src/ohosMain": 5,
    "data/src/commonMain": 25,
    "data/src/ktorMain": 123,
}

TARGETS: tuple[str, ...] = tuple(BASELINE.keys())
# Match annotations in Kotlin source, skipping comments and literal text.
KOTLIN_TOKEN = re.compile(
    r'//[^\n]*|/\*.*?\*/|""".*?"""|"(?:\\.|[^"\\])*"|'
    r"'(?:\\.|[^'\\])'|(?P<annotation>@(?:androidx\.compose\.runtime\.)?Composable\b)",
    re.DOTALL,
)
# These source sets arrive in later PRs of the HarmonyOS stack.
OPTIONAL_SHELLS = {"data/src/ktorMain", "harmony/client/src/ohosMain"}


def repo_root() -> Path:
    return Path(__file__).resolve().parent.parent


def count_shell(root: Path, rel_path: str) -> dict[str, int]:
    target = root / rel_path
    if not target.is_dir():
        return {"files": 0, "lines": 0, "composables": 0}
    files = 0
    lines = 0
    composables = 0
    for kt in sorted(target.rglob("*.kt")):
        if not kt.is_file():
            continue
        files += 1
        text = kt.read_text(encoding="utf-8", errors="replace")
        lines += len(text.splitlines())
        composables += sum(token.lastgroup == "annotation" for token in KOTLIN_TOKEN.finditer(text))
    return {"files": files, "lines": lines, "composables": composables}


def load_baseline(baseline_path: Path | None) -> dict[str, int]:
    if baseline_path is None:
        return dict(BASELINE)
    data = json.loads(baseline_path.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise ValueError(f"Expected JSON object in {baseline_path}")
    return {k: int(data.get(k, 0)) for k in TARGETS}


def update_script_baseline(script_path: Path, ceilings: dict[str, int]) -> None:
    text = script_path.read_text(encoding="utf-8")
    formatted_items = "\n".join(
        f'    "{shell}": {ceilings[shell]},' for shell in TARGETS
    )
    new_block = f"BASELINE: dict[str, int] = {{\n{formatted_items}\n}}"
    updated, n = re.subn(
        r"BASELINE: dict\[str, int\] = \{.*?\}",
        new_block,
        text,
        count=1,
        flags=re.DOTALL,
    )
    if n != 1:
        raise RuntimeError("Failed to locate BASELINE block for --update")
    script_path.write_text(updated, encoding="utf-8", newline="\n")


def format_table(
    counts: dict[str, dict[str, int]],
    ceilings: dict[str, int],
) -> str:
    rows = []
    for shell in TARGETS:
        stats = counts[shell]
        ceiling = ceilings.get(shell, 0)
        delta = stats["composables"] - ceiling
        if not stats["files"]:
            status = "absent" if shell in OPTIONAL_SHELLS else "MISSING"
        elif delta > 0:
            status = f"FAIL (+{delta})"
        elif delta < 0:
            status = f"OK ({delta})"
        else:
            status = "OK"
        rows.append(
            (
                shell,
                str(stats["files"]),
                str(stats["lines"]),
                str(stats["composables"]),
                str(ceiling),
                status,
            )
        )

    headers = ("Shell", "Files", "Lines", "@Composable", "Ceiling", "Status")
    widths = [
        max(len(headers[i]), *(len(r[i]) for r in rows)) for i in range(len(headers))
    ]
    align_right = {1, 2, 3, 4}

    def fmt_row(cols: tuple[str, ...]) -> str:
        parts = []
        for i, val in enumerate(cols):
            parts.append(val.rjust(widths[i]) if i in align_right else val.ljust(widths[i]))
        return "| " + " | ".join(parts) + " |"

    sep = "| " + " | ".join(
        ("-" * (w - 1) + ":") if i in align_right else ("-" * w)
        for i, w in enumerate(widths)
    ) + " |"

    return "\n".join([fmt_row(headers), sep, *(fmt_row(r) for r in rows)])


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--baseline",
        type=Path,
        default=None,
        help="Optional external JSON file mapping shell path -> max @Composable count",
    )
    parser.add_argument(
        "--update",
        action="store_true",
        help="Rewrite baseline ceilings with the current @Composable counts",
    )
    parser.add_argument(
        "--json",
        action="store_true",
        help="Print counts as JSON instead of a table",
    )
    args = parser.parse_args()

    root = repo_root()
    counts = {shell: count_shell(root, shell) for shell in TARGETS}

    ceilings = load_baseline(args.baseline)
    missing = [shell for shell in TARGETS if not counts[shell]["files"] and shell not in OPTIONAL_SHELLS]
    if missing:
        print("Missing platform source set(s): " + ", ".join(missing), file=sys.stderr)
        return 1
    if args.update:
        # Do not raise a ceiling or freeze a temporarily absent platform at zero.
        for shell in TARGETS:
            if counts[shell]["files"]:
                ceilings[shell] = min(ceilings[shell], counts[shell]["composables"])
        if any(counts[s]["composables"] > ceilings[s] for s in TARGETS):
            print("Refusing to raise platform ceilings", file=sys.stderr)
            return 1
        if args.baseline is not None:
            args.baseline.write_text(
                json.dumps(ceilings, indent=2) + "\n", encoding="utf-8", newline="\n"
            )
        else:
            update_script_baseline(Path(__file__).resolve(), ceilings)

    if args.json:
        print(json.dumps({"counts": counts, "ceilings": ceilings}, indent=2))
    else:
        print(format_table(counts, ceilings))

    exceeded = [
        shell
        for shell in TARGETS
        if counts[shell]["composables"] > ceilings.get(shell, 0)
    ]
    if exceeded:
        print(
            "\nERROR: @Composable ceiling exceeded in: " + ", ".join(exceeded),
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
