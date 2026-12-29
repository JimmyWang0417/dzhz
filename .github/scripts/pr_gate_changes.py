#!/usr/bin/env python3
"""PR Gate 改动路径分析器：决定 app / jvm / wasm 开关及 jvm job 的具体 Gradle 任务。

设计原则：
1. 只有叶子目录（app/、feature/<known>/、server/、desktop/、web/）的改动才会降级/收窄。
   feature 不是真叶子：`:core` 依赖全部 feature，`:data`、`:desktop`、`:server`、`:web` 又依赖 `:core`，
   所以改 feature 时连带跑 core、data 的 jvmTest、desktop、server 与 wasm；
   `:feature:termreport` 又依赖另外几个 feature（TERM_REPORT_DEPS），改它们时手账的测试也要跑；
   core/、shared/、data/、testkit/、plugin/、build-logic/、gradle/、根构建脚本、
   以及任何不认识的路径或不在 settings.gradle.kts 里的 feature 模块一律退回全量。
2. 仅文档、模板、.github/scripts/ 以及与 App 构建/测试无关的机器人 workflow 会被忽略。
3. 带 ci/full 标签或非 pull_request（dev 推送 / workflow_dispatch）强制全量。
"""

from __future__ import annotations

import argparse
import dataclasses
import os
import re
import subprocess
import sys
from pathlib import Path
from typing import Iterable, Sequence

FULL_JVM_TASKS = "jvmTest :server:test :desktop:test :testkit:test"

# 学期手账把这几个模块的数据放在一起算，和 feature/termreport/build.gradle.kts 里的依赖保持一致。
TERM_REPORT_DEPS = frozenset({"agent", "campus", "game", "home"})

# 文档、模板、脚本与非构建/测试类机器人 workflow：不触发代码门禁。
# 注意：pr-gate.yml、build.yml、desktop-*.yml 等影响构建或门禁的 workflow 不在此列，改动仍触发全量。
IGNORED_REGEX = re.compile(
    r"(^|/)[^/]*\.md$"
    r"|^docs/"
    r"|^crowdin\.yml$"
    r"|^\.github/(ISSUE_TEMPLATE|DISCUSSION_TEMPLATE|scripts)/"
    r"|^\.github/workflows/(announce|discussion-commands|vote-tally|beta-sync|main-guard|issue-lifecycle|codeql|pr-preview)\.yml$"
)

FEATURE_INCLUDE_REGEX = re.compile(r'include\(\s*":feature:([A-Za-z0-9_-]+)"\s*\)')


@dataclasses.dataclass(frozen=True)
class GatePlan:
    app: bool
    jvm: bool
    wasm: bool
    jvm_tasks: str
    reason: str
    effective_files: tuple[str, ...]
    fallback_files: tuple[str, ...] = ()


def is_ignored(path: str) -> bool:
    # 门禁路径分析器自身改动不可忽略，必须触发全量验证。
    if path == ".github/scripts/pr_gate_changes.py":
        return False
    # 随包带的文本（docs/bundled-content.md）也有 .md，它是内容不是文档。
    if "/src/commonMain/resources/" in path:
        return False
    return bool(IGNORED_REGEX.search(path))


def load_known_features(settings_file: Path) -> set[str]:
    """从 settings.gradle.kts 读取已注册的 :feature:<name> 模块名。"""
    if not settings_file.is_file():
        return set()
    text = settings_file.read_text(encoding="utf-8")
    return set(FEATURE_INCLUDE_REGEX.findall(text))


def plan_jobs(
    changed_files: Iterable[str],
    known_features: set[str],
    *,
    event_name: str = "pull_request",
    force_full: bool = False,
) -> GatePlan:
    normalized = tuple(p.strip().replace("\\", "/") for p in changed_files if p.strip())

    if event_name != "pull_request":
        return GatePlan(
            app=True,
            jvm=True,
            wasm=True,
            jvm_tasks=FULL_JVM_TASKS,
            reason=f"非 PR 事件（{event_name}）：全量",
            effective_files=normalized,
        )

    if force_full:
        return GatePlan(
            app=True,
            jvm=True,
            wasm=True,
            jvm_tasks=FULL_JVM_TASKS,
            reason="带 ci/full 标签：全量",
            effective_files=normalized,
        )

    effective = tuple(p for p in normalized if not is_ignored(p))
    if not effective:
        return GatePlan(
            app=False,
            jvm=False,
            wasm=False,
            jvm_tasks="",
            reason="仅包含文档或非构建类配置改动：全部按需跳过",
            effective_files=(),
        )

    if not known_features:
        return GatePlan(
            app=True,
            jvm=True,
            wasm=True,
            jvm_tasks=FULL_JVM_TASKS,
            reason="自检失败：未能从 settings.gradle.kts 解析出任何 feature 模块，退回全量",
            effective_files=effective,
        )

    app = False
    wasm = False
    feature_modules: set[str] = set()
    need_server = False
    need_desktop = False
    fallback_files: list[str] = []

    for path in effective:
        if path.startswith("app/"):
            app = True
        elif path.startswith("web/"):
            wasm = True
        elif path.startswith("server/"):
            need_server = True
        elif path.startswith("desktop/"):
            need_desktop = True
        elif path.startswith("feature/"):
            parts = path.split("/")
            # 必须是 feature/<known_module>/<...>；直接改 feature/ 下文件或未知子模块一律退回全量
            if len(parts) >= 3 and parts[1] in known_features:
                feature_modules.add(parts[1])
                # :core 依赖全部 feature，desktop / server / web 经 :core 也依赖它们
                app = True
                wasm = True
                need_server = True
                need_desktop = True
            else:
                fallback_files.append(path)
        else:
            fallback_files.append(path)

    if fallback_files:
        return GatePlan(
            app=True,
            jvm=True,
            wasm=True,
            jvm_tasks=FULL_JVM_TASKS,
            reason="改动落在公共层或未识别路径，退回全量",
            effective_files=effective,
            fallback_files=tuple(fallback_files),
        )

    if feature_modules & TERM_REPORT_DEPS and "termreport" in known_features:
        feature_modules.add("termreport")

    tasks: list[str] = [f":feature:{mod}:jvmTest" for mod in sorted(feature_modules)]
    if feature_modules:
        tasks += [":core:jvmTest", ":data:jvmTest"]
    if need_server:
        tasks.append(":server:test")
    if need_desktop:
        tasks.append(":desktop:test")

    jvm = bool(tasks)
    jvm_tasks = " ".join(tasks)

    return GatePlan(
        app=app,
        jvm=jvm,
        wasm=wasm,
        jvm_tasks=jvm_tasks,
        reason="按叶子模块收窄",
        effective_files=effective,
    )


def parse_git_diff_z(raw: str) -> list[str]:
    """解析 `git diff --name-only --no-renames -z` 的 NUL 分隔输出。"""
    return [entry for entry in raw.split("\0") if entry]


def git_changed_files(base_ref: str) -> list[str]:
    subprocess.run(
        ["git", "fetch", "--no-tags", "--quiet", "origin", f"+refs/heads/{base_ref}:refs/remotes/origin/{base_ref}"],
        check=True,
    )
    proc = subprocess.run(
        ["git", "diff", "--name-only", "--no-renames", "-z", f"origin/{base_ref}...HEAD"],
        check=True,
        capture_output=True,
        text=True,
        encoding="utf-8",
    )
    return parse_git_diff_z(proc.stdout)


def bool_str(v: bool) -> str:
    return "true" if v else "false"


def write_github_output(output_path: str, plan: GatePlan) -> None:
    with open(output_path, "a", encoding="utf-8") as fh:
        fh.write(f"app={bool_str(plan.app)}\n")
        fh.write(f"jvm={bool_str(plan.jvm)}\n")
        fh.write(f"wasm={bool_str(plan.wasm)}\n")
        fh.write(f"jvm_tasks={plan.jvm_tasks}\n")


def self_test() -> None:
    repo_root = Path(__file__).resolve().parents[2]
    known = load_known_features(repo_root / "settings.gradle.kts")
    assert "game" in known and "settings" in known and "schedule" in known, f"解析 feature 失败: {known}"

    # 1. 文档、脚本、非构建类机器人 workflow 全部跳过
    p = plan_jobs(
        [
            "README.md",
            "docs/release.md",
            "crowdin.yml",
            ".github/ISSUE_TEMPLATE/bug.yml",
            ".github/DISCUSSION_TEMPLATE/feedback.yml",
            ".github/scripts/discussion_commands.py",
            ".github/workflows/discussion-commands.yml",
            ".github/workflows/codeql.yml",
            ".github/workflows/vote-tally.yml",
            ".github/workflows/pr-preview.yml",
        ],
        known,
    )
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (False, False, False, ""), p

    # 2. 构建/门禁类 workflow 及门禁分析脚本自身改动仍触发全量
    for wf in (
        ".github/workflows/pr-gate.yml",
        ".github/workflows/build.yml",
        ".github/workflows/desktop-windows.yml",
        ".github/workflows/desktop-linux.yml",
        ".github/workflows/desktop-macos.yml",
        ".github/scripts/pr_gate_changes.py",
    ):
        p = plan_jobs([wf], known)
        assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (True, True, True, FULL_JVM_TASKS), (wf, p)

    # 3. 单个 feature/* 改动：该模块 + 依赖它的 core、data、server、desktop，以及 app 与 wasm
    p = plan_jobs(["feature/game/src/commonMain/kotlin/Foo.kt"], known)
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (
        True,
        True,
        True,
        ":feature:game:jvmTest :feature:termreport:jvmTest :core:jvmTest :data:jvmTest :server:test :desktop:test",
    ), p

    # 4. 多个 feature/*：任务列表去重排序
    p = plan_jobs(
        [
            "feature/settings/src/commonMain/kotlin/A.kt",
            "feature/game/src/commonMain/kotlin/B.kt",
            "feature/game/src/commonTest/kotlin/BTest.kt",
        ],
        known,
    )
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (
        True,
        True,
        True,
        ":feature:game:jvmTest :feature:settings:jvmTest :feature:termreport:jvmTest "
        ":core:jvmTest :data:jvmTest :server:test :desktop:test",
    ), p

    # 手账依赖的模块和 build.gradle.kts 对得上，免得那边加了依赖这里漏跑
    gradle = (repo_root / "feature/termreport/build.gradle.kts").read_text(encoding="utf-8")
    assert set(re.findall(r'project\(":feature:([A-Za-z0-9_-]+)"\)', gradle)) == TERM_REPORT_DEPS, "TERM_REPORT_DEPS 过期"

    # 5. 仅 server / 仅 desktop / 组合
    p = plan_jobs(["server/src/main/kotlin/Routes.kt"], known)
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (False, True, False, ":server:test"), p

    p = plan_jobs(["desktop/src/main/kotlin/Main.kt"], known)
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (False, True, False, ":desktop:test"), p

    p = plan_jobs(["feature/schedule/src/commonMain/kotlin/S.kt", "server/src/main/kotlin/R.kt"], known)
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (
        True,
        True,
        True,
        ":feature:schedule:jvmTest :core:jvmTest :data:jvmTest :server:test :desktop:test",
    ), p

    # 6. 仅 app / 仅 web
    p = plan_jobs(["app/src/main/java/MainActivity.kt"], known)
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (True, False, False, ""), p

    p = plan_jobs(["web/src/wasmJsMain/kotlin/App.kt"], known)
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (False, False, True, ""), p

    # 7. 公共层改动一律全量
    for pub in (
        "core/src/commonMain/kotlin/Core.kt",
        "shared/data/src/commonMain/kotlin/Repo.kt",
        "data/src/commonMain/kotlin/Data.kt",
        "shared/model/src/commonMain/resources/content/campus-guide.md",
        "gradle/libs.versions.toml",
        "build.gradle.kts",
        "settings.gradle.kts",
    ):
        p = plan_jobs([pub], known)
        assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (True, True, True, FULL_JVM_TASKS), (pub, p)

    # 8. 自检兜底：未知 feature 模块、feature 根目录非 md 文件、未知顶层目录、空 known_features
    for unknown in (
        "feature/nonexistent/src/Foo.kt",
        "feature/build.gradle.kts",
        "unknown_top/file.kt",
    ):
        p = plan_jobs([unknown], known)
        assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (True, True, True, FULL_JVM_TASKS), (unknown, p)
        assert unknown in p.fallback_files, p

    p = plan_jobs(["feature/game/src/Foo.kt"], set())
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (True, True, True, FULL_JVM_TASKS), p

    # 9. ci/full 标签与非 PR 事件强制全量
    p = plan_jobs(["feature/game/src/Foo.kt"], known, force_full=True)
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (True, True, True, FULL_JVM_TASKS), p

    p = plan_jobs(["README.md"], known, event_name="push")
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (True, True, True, FULL_JVM_TASKS), p

    p = plan_jobs([], known, event_name="workflow_dispatch")
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (True, True, True, FULL_JVM_TASKS), p

    # 10. NUL 分隔与中文路径解析
    parsed = parse_git_diff_z("feature/game/src/commonTest/kotlin/游戏测试.kt\0feature/schedule/src/Foo.kt\0")
    assert parsed == [
        "feature/game/src/commonTest/kotlin/游戏测试.kt",
        "feature/schedule/src/Foo.kt",
    ], parsed
    p = plan_jobs(parsed, known)
    assert (p.app, p.jvm, p.wasm, p.jvm_tasks) == (
        True,
        True,
        True,
        ":feature:game:jvmTest :feature:schedule:jvmTest :feature:termreport:jvmTest "
        ":core:jvmTest :data:jvmTest :server:test :desktop:test",
    ), p

    print(f"pr_gate_changes self-test ok ({len(known)} features)")


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="分析 PR Gate 改动并输出各 job 开关与 jvm_tasks")
    parser.add_argument("--self-test", action="store_true", help="运行内置单元测试")
    parser.add_argument("--settings", default="settings.gradle.kts", help="settings.gradle.kts 路径")
    parser.add_argument("--files", nargs="*", help="手动传入改动文件列表（调试用）")
    args = parser.parse_args(argv)

    if args.self_test:
        self_test()
        return 0

    event = os.environ.get("EVENT", "pull_request")
    base_ref = os.environ.get("BASE_REF", "")
    force_full = os.environ.get("FORCE_FULL", "false").lower() == "true"

    if args.files is not None:
        changed = list(args.files)
    elif event == "pull_request":
        if not base_ref:
            print("::error::缺少 BASE_REF 环境变量", file=sys.stderr)
            return 1
        changed = git_changed_files(base_ref)
    else:
        changed = []

    known_features = load_known_features(Path(args.settings))
    plan = plan_jobs(changed, known_features, event_name=event, force_full=force_full)

    print(f"原因：{plan.reason}")
    if plan.fallback_files:
        print("触发全量的公共层/未识别文件：")
        for f in plan.fallback_files[:40]:
            print(f"  {f}")
    print("有效改动文件：")
    if plan.effective_files:
        for f in plan.effective_files[:40]:
            print(f"  {f}")
    else:
        print("  （无）")
    print(
        f"结论：app={bool_str(plan.app)} jvm={bool_str(plan.jvm)} "
        f"wasm={bool_str(plan.wasm)} jvm_tasks={plan.jvm_tasks or '（无）'}"
    )

    gh_output = os.environ.get("GITHUB_OUTPUT")
    if gh_output:
        write_github_output(gh_output, plan)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
