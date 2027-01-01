#!/usr/bin/env python3
"""PR Gate 的改动分析：决定跑哪些 job，以及 jvm job 跑哪些 Gradle 任务。

一处改动影响它所在的模块、构建时直接读这个文件的模块，以及直接、间接依赖它们的所有模块。
模块、依赖和读了哪些文件都从 Gradle 构建脚本里取，这里不维护名单：新增模块、改依赖都不用动这个脚本。

- 对不上模块的路径（根构建脚本、build-logic、版本目录、组件库子模块、多数工作流等）按全量跑。
- 文档、模板、机器人工作流、iOS 工程和独立平台打包工作流不触发构建或 guard。
- harmony/ 由独立的 HarmonyOS Packaging 构建，仍参加全仓库 guard 检查。
- 其余改动都跑 guard：那里的检查扫的是整个仓库，与改了哪个模块无关。
- 推送 dev、手动触发或带 ci/full 标签时全量。
"""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
from collections.abc import Iterable, Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]

# 会打进安装包的文本也可能是 .md（docs/bundled-content.md），不算文档；改这个脚本自己要全量验证一遍。
ALWAYS_RELEVANT = re.compile(r"/src/commonMain/resources/|^\.github/scripts/pr_gate_changes\.py$")
IRRELEVANT = re.compile(
    r"(^|/)[^/]*\.md$"
    r"|^docs/"
    r"|^crowdin\.yml$"
    r"|^iosApp/"
    r"|^\.github/(ISSUE_TEMPLATE|DISCUSSION_TEMPLATE|scripts)/"
    r"|^\.github/workflows/(announce|discussion-commands|vote-tally|beta-sync|main-guard|issue-lifecycle|codeql|pr-preview|ios|harmonyos)\.yml$"
)

INCLUDE = re.compile(r"\binclude\(([^)]*)\)")
MODULE_NAME = re.compile(r'"(:[\w:-]+)"')
PROJECT_DEPENDENCY = re.compile(r'\bproject\(\s*(?:path\s*=\s*)?"(:[\w:-]+)"')
# 不经 project() 依赖、直接取别的模块的文件，如 :web 打包 :app 的小游戏脚本
FILE_REFERENCE = re.compile(r'\brootProject\.file\(\s*"([^"]+)"')
LINE_COMMENT = re.compile(r"(?<!:)//.*$", re.MULTILINE)

# 模块用什么插件，决定它的 JVM 测试任务叫什么；都对不上的（:ios、:plugin:api 等）没有 JVM 测试。
KMP_WITH_JVM = re.compile(r'"(toolbox\.kmp\.(library|mobile-jvm)|com\.android\.kotlin\.multiplatform\.library)"')
# 约定插件默认带 iOS 目标；:core、:ios 没用约定插件，自己声明
IOS_TARGET = re.compile(r'"toolbox\.kmp\.(library|mobile-jvm)"|\biosArm64\(')
KOTLIN_JVM = re.compile(r"\blibs\.plugins\.kotlin\.jvm\b")

# 这两个模块各占一个 job，不进 jvm 任务。
APP = ":app"
WEB = ":web"


@dataclass(frozen=True)
class Module:
    path: str
    dependencies: frozenset[str] = frozenset()
    jvm_test: str | None = None
    reads: frozenset[str] = frozenset()
    ios: bool = False


@dataclass(frozen=True)
class Plan:
    reason: str
    guard: bool = False
    app: bool = False
    wasm: bool = False
    ios: bool = False
    jvm_tasks: tuple[str, ...] = ()

    def outputs(self) -> dict[str, str]:
        flags = {"guard": self.guard, "app": self.app, "jvm": bool(self.jvm_tasks), "wasm": self.wasm, "ios": self.ios}
        return {name: str(value).lower() for name, value in flags.items()} | {"jvm_tasks": " ".join(self.jvm_tasks)}


def load_modules(root: Path) -> dict[str, Module]:
    """读出参与构建的模块。thirdparty 下的靠 Maven 坐标顶替引入，看不出谁依赖它，不列入，改动时按全量算。"""
    settings = LINE_COMMENT.sub("", (root / "settings.gradle.kts").read_text(encoding="utf-8"))
    modules = {}
    for name in included_modules(settings):
        path = name.strip(":").replace(":", "/")
        if not path.startswith("thirdparty/"):
            modules[name] = read_module(name, path, (root / path / "build.gradle.kts").read_text(encoding="utf-8"))
    return modules


def included_modules(settings: str) -> list[str]:
    return [name for arguments in INCLUDE.findall(settings) for name in MODULE_NAME.findall(arguments)]


def read_module(name: str, path: str, build_script: str) -> Module:
    script = LINE_COMMENT.sub("", build_script)
    jvm_test = None
    if name not in (APP, WEB):
        if KMP_WITH_JVM.search(script):
            jvm_test = f"{name}:jvmTest"
        elif KOTLIN_JVM.search(script):
            jvm_test = f"{name}:test"
    return Module(
        path,
        dependencies=frozenset(PROJECT_DEPENDENCY.findall(script)),
        jvm_test=jvm_test,
        reads=frozenset(FILE_REFERENCE.findall(script)),
        ios=bool(IOS_TARGET.search(script)),
    )


def with_dependents(changed: Iterable[str], modules: Mapping[str, Module]) -> set[str]:
    """[changed] 连同直接、间接依赖它们的模块。"""
    affected: set[str] = set()
    pending = set(changed)
    while pending:
        affected |= pending
        pending = {name for name, module in modules.items() if module.dependencies & pending} - affected
    return affected


def contains(directory: str, path: str) -> bool:
    return path == directory or path.startswith(directory + "/")


def owner_of(path: str, modules: Mapping[str, Module]) -> str | None:
    return next((name for name, module in modules.items() if contains(module.path, path)), None)


def readers_of(path: str, modules: Mapping[str, Module]) -> set[str]:
    return {name for name, module in modules.items() if any(contains(read, path) for read in module.reads)}


def is_relevant(path: str) -> bool:
    return bool(ALWAYS_RELEVANT.search(path)) or not IRRELEVANT.search(path)


def plan_for(affected: Iterable[str], modules: Mapping[str, Module], reason: str) -> Plan:
    affected = set(affected)
    return Plan(
        reason=reason,
        guard=True,
        app=APP in affected,
        wasm=WEB in affected,
        ios=any(modules[name].ios for name in affected),
        jvm_tasks=tuple(sorted(modules[name].jvm_test for name in affected if modules[name].jvm_test)),
    )


def make_plan(changed_files: Iterable[str], modules: Mapping[str, Module], *, full: bool = False) -> Plan:
    if full:
        return plan_for(modules, modules, "推送、手动触发或带 ci/full 标签，全量")

    relevant = [path for path in changed_files if is_relevant(path)]
    if not relevant:
        return Plan("只改了文档或与构建无关的配置，全部跳过")

    # 这两个独立构建不在根工程内。它们的代码仍需跑 guard，且不能漏掉直接读取这些文件的模块。
    owners = {path: owner_of(path, modules) for path in relevant if not path.startswith(("guard/", "harmony/"))}
    unowned = [path for path, owner in owners.items() if owner is None]
    if unowned:
        return plan_for(modules, modules, f"{unowned[0]} 等 {len(unowned)} 个文件不属于单个模块，全量")

    changed = set(owners.values()).union(*(readers_of(path, modules) for path in relevant))
    affected = with_dependents(changed, modules)
    return plan_for(affected, modules, f"改动涉及 {' '.join(sorted(changed)) or 'guard'}，受影响的模块共 {len(affected)} 个")


def changed_files_since(base_ref: str) -> list[str]:
    remote = f"refs/remotes/origin/{base_ref}"
    subprocess.run(["git", "fetch", "--no-tags", "--quiet", "origin", f"+refs/heads/{base_ref}:{remote}"], check=True)
    # -z：文件名里的中文不转义
    diff = subprocess.run(
        ["git", "diff", "--name-only", "--no-renames", "-z", f"{remote}...HEAD"],
        check=True, capture_output=True, text=True, encoding="utf-8",
    )
    return [path for path in diff.stdout.split("\0") if path]


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="分析改动，输出 PR Gate 各 job 的开关和 jvm 任务")
    parser.add_argument("--files", nargs="*", help="手动给出改动的文件，调试用")
    args = parser.parse_args(argv)

    full = os.environ.get("EVENT", "pull_request") != "pull_request" or os.environ.get("FORCE_FULL") == "true"
    if args.files is not None:
        files = args.files
    else:
        files = [] if full else changed_files_since(os.environ["BASE_REF"])

    plan = make_plan(files, load_modules(REPO_ROOT), full=full)
    outputs = [f"{name}={value}" for name, value in plan.outputs().items()]
    print(plan.reason, *outputs, sep="\n")
    if output_file := os.environ.get("GITHUB_OUTPUT"):
        with open(output_file, "a", encoding="utf-8") as output:
            output.write("\n".join(outputs) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
