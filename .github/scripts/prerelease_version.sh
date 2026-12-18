#!/usr/bin/env bash
# 预发布版本号：校验 dev 上的 versionName，再算出这次 beta / dev 的序号。
#
# 用法：prerelease_version.sh <beta|dev>
# 环境：BASE（dev 上的 versionName）、GH_TOKEN、GITHUB_REPOSITORY、GITHUB_SHA、GITHUB_OUTPUT
# 输出（写进 $GITHUB_OUTPUT）：num=N、version=BASE-KIND.N、tag=vBASE-KIND.N
set -euo pipefail

KIND="${1:?用法：prerelease_version.sh <beta|dev>}"
case "$KIND" in beta) LABEL="预览包" ;; dev) LABEL="开发包" ;; *) echo "::error::未知的预发布类型: $KIND"; exit 1 ;; esac

# dev 上的 versionName 不能已带后缀
case "$BASE" in *-*) echo "::error::dev 的 versionName 不应带后缀: $BASE"; exit 1 ;; esac

# 防呆：dev 的核心版本号必须严格大于最新正式 tag。正式版发布后忘记在 dev 上升号时，
# 下一次预发布构建会在这里失败，避免发出号码不大于正式版的包。
# 按创建时间取最新正式 tag，不能按版本号排序：仓库里有 v4.71 这类旧写法（=4.7.1），
# sort -V 会把它排在 4.9.x 前面；同时排除 dev/beta/alpha/rc 等预发布 tag。
LATEST=$(git tag -l 'v*' --sort=-creatordate | { grep -vE -- '-(dev|beta|alpha|rc)\.' || true; } | head -1 | sed 's/^v//')
if [ -n "$LATEST" ] && [ "$(printf '%s\n%s\n' "$LATEST" "$BASE" | sort -V | tail -1)" = "$LATEST" ]; then
  echo "::error::dev 的 versionName ($BASE) 必须大于最新正式版 ($LATEST)，请在 dev 上升版本号"
  exit 1
fi

# 防呆：AppChangelog 启动时 require 当前版本（预发布版按 X.Y.Z 匹配）有条目，
# 缺了的话构建照样成功，但每个装上的人一打开就崩。
if ! grep -qE "\"${BASE//./\\.}\"[[:space:]]*to[[:space:]]*VersionChangelog" feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/update/AppChangelog.kt; then
  echo "::error::AppChangelog.kt 缺少 \"$BASE\" 条目，${LABEL}会启动即崩。升版本号时请同时在 ENTRIES 顶部加一个条目（可先占位）"
  exit 1
fi

# ── 序号 N：同一核心版本内从 1 开始递增 ──
# 以 GitHub 上已发布的 pre-release 为准（tag 形如 vX.Y.Z-KIND.N）：取最大 N + 1。
# 用「已发布的号」而不是 CI 计数器，跳过发布的推送没有 release 也就不占号；
# 同一个 run 重跑时按提交 SHA 找回上次已发布的号 —— 重跑是重发同一个包，
# 不该凭空多占一个序号（发布步骤会更新同名 tag 的 pre-release）。
RELEASES=$(mktemp)
gh api "repos/${GITHUB_REPOSITORY}/releases?per_page=100" \
  --jq '.[] | select(.prerelease) | {tag: .tag_name, body: (.body // "")}' > "$RELEASES"
read -r NUM MODE < <(KIND="$KIND" RELEASES="$RELEASES" python3 - <<'PY'
import json, os, re
base = re.escape(os.environ["BASE"])
sha = os.environ.get("GITHUB_SHA", "")
pattern = re.compile(r"^v" + base + r"-" + re.escape(os.environ["KIND"]) + r"\.(\d+)$")
best = 0
reuse = 0
for line in open(os.environ["RELEASES"], encoding="utf-8"):
    line = line.strip()
    if not line:
        continue
    release = json.loads(line)
    match = pattern.match(release["tag"])
    if not match:
        continue
    number = int(match.group(1))
    best = max(best, number)
    if sha and sha in release["body"]:
        reuse = max(reuse, number)
print(reuse if reuse else best + 1, "reuse" if reuse else "new")
PY
)
case "$NUM" in ''|*[!0-9]*) echo "::error::算不出 ${KIND} 序号: $NUM"; exit 1 ;; esac

VER="${BASE}-${KIND}.${NUM}"
{
  echo "num=$NUM"
  echo "version=$VER"
  echo "tag=v${VER}"
} >> "$GITHUB_OUTPUT"
if [ "$MODE" = "reuse" ]; then
  echo "::notice::同一提交重跑，沿用已发布的 $VER"
else
  echo "::notice::本次${LABEL}版本 $VER"
fi
