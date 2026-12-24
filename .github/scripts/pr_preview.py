#!/usr/bin/env python3
"""PR Gate 跑完后，在 PR 正文末尾维护一个指向最新测试包的徽标（#1128）。

安装包就是 PR Gate 传到 Actions 的产物，这里只改正文，不下载、不另存。
由 pr-preview.yml 在默认分支的代码上运行；事件里的内容只当数据，PR 和产物都回头向 GitHub API 核对。
"""
from __future__ import annotations

import json
import os
import re
import sys
import urllib.parse
import urllib.request

START = "<!-- dzhz-pr-build:start -->"
END = "<!-- dzhz-pr-build:end -->"
SHA = re.compile(r"[0-9a-f]{40}")


def artifact_name(number: int) -> str:
    """与 pr-gate.yml 上传的文件名、App 里 GithubPrSource.artifactName 一致。"""
    return f"dzhz-pr-{number}.apk"


def upsert_section(body: str, content: str) -> str:
    """只换自己的区段，作者写的内容原样保留。区段残缺时不猜，补在末尾。"""
    section = f"{START}\n{content}\n{END}"
    end = body.find(END)
    start = body.rfind(START, 0, end) if end >= 0 else -1
    if start >= 0 and end >= 0:
        return body[:start] + section + body[end + len(END):]
    return f"{body.rstrip()}\n\n{section}\n" if body.strip() else f"{section}\n"


def badge(repo: str, run_id: int, artifact_id: int, sha: str) -> str:
    url = f"https://github.com/{repo}/actions/runs/{run_id}/artifacts/{artifact_id}"
    image = f"https://img.shields.io/badge/PR_%E6%B5%8B%E8%AF%95%E5%8C%85-{sha[:7]}-1D4ED8?logo=android&logoColor=white"
    return (
        f"[![PR 测试包 {sha[:7]}]({image})]({url})\n\n"
        "下载要登录 GitHub；也可以在「岱宗盒子 Dev」的 设置 → 开发者选项 → PR 与 CI 里直接装。"
    )


def pick_pull(pulls: list[dict], head_repo: str) -> dict | None:
    """同名分支可能来自不同的 fork，来源仓库要对得上。"""
    return next((p for p in pulls if (p["head"].get("repo") or {}).get("full_name") == head_repo), None)


def api(path: str, payload: dict | None = None):
    request = urllib.request.Request(
        "https://api.github.com" + path,
        data=json.dumps(payload).encode() if payload is not None else None,
        method="PATCH" if payload is not None else "GET",
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {os.environ['GH_TOKEN']}",
            "X-GitHub-Api-Version": "2022-11-28",
        },
    )
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def main() -> int:
    repo = os.environ["GITHUB_REPOSITORY"]
    with open(os.environ["GITHUB_EVENT_PATH"], encoding="utf-8") as f:
        run = json.load(f)["workflow_run"]
    head_repo = (run.get("head_repository") or {}).get("full_name") or ""
    owner = head_repo.split("/")[0]
    if not owner or not SHA.fullmatch(run["head_sha"]):
        print("来源仓库已删除，跳过")
        return 0
    query = urllib.parse.urlencode({"state": "open", "head": f"{owner}:{run['head_branch']}"})
    pull = pick_pull(api(f"/repos/{repo}/pulls?{query}"), head_repo)
    if pull is None:
        print("没有对应的开着的 PR，跳过")
        return 0
    number = pull["number"]
    if pull["head"]["sha"] != run["head_sha"]:
        print(f"PR #{number} 已有更新的提交，跳过")
        return 0
    artifacts = api(f"/repos/{repo}/actions/runs/{run['id']}/artifacts?name={artifact_name(number)}")["artifacts"]
    if not artifacts:
        print(f"PR #{number} 这次没有出包（草稿，或只改了不进包的文件），跳过")
        return 0
    # 临改前再读一次正文，尽量不盖掉作者刚保存的内容
    body = api(f"/repos/{repo}/pulls/{number}").get("body") or ""
    updated = upsert_section(body, badge(repo, run["id"], artifacts[0]["id"], run["head_sha"]))
    if updated != body:
        api(f"/repos/{repo}/pulls/{number}", {"body": updated})
    print(f"PR #{number} 的徽标指向 {run['head_sha'][:7]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
