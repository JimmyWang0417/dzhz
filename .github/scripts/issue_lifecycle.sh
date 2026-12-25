#!/usr/bin/env bash
# PR 与关联 issue 的状态联动脚本，由 .github/workflows/issue-lifecycle.yml 调用。
#
# 环境：GH_TOKEN、PR、TITLE、ACTION、MERGED、BASE、REPO、GH_REPO
set -euo pipefail

# 关联的 issue：closingIssuesReferences 按正文关键字算（与合并提交信息无关），正则兜底。
# 跨仓引用（Fixes other/repo#N）按 nameWithOwner 过滤，防止编号串到本仓库同名 issue 上
linked=$(gh api graphql -f owner="${REPO%%/*}" -f name="${REPO#*/}" -F pr="$PR" -f query='
  query($owner:String! $name:String! $pr:Int!){
    repository(owner:$owner name:$name){
      pullRequest(number:$pr){
        closingIssuesReferences(first:20){ nodes{ number state repository{ nameWithOwner } } }
      }
    }
  }' --jq '.data.repository.pullRequest.closingIssuesReferences.nodes[]
           | select(.repository.nameWithOwner == "'"$REPO"'")
           | "\(.number) \(.state)"' || true)
body=$(gh pr view "$PR" --json body --jq .body || true)
extra=$(printf '%s' "$body" \
  | grep -oiE '(close[sd]?|fix(e[sd]?)?|resolv(e[sd]?|es))[: \t,，；]*#[0-9]+' \
  | grep -oE '[0-9]+' | sort -un || true)

issues=$( { [ -n "$linked" ] && printf '%s\n' "$linked" | awk '{print $1}'; printf '%s\n' "$extra"; } | sort -un | grep -v '^$' || true )
if [ -z "$issues" ]; then
  echo "PR 正文没有 Closes/Fixes/Resolves 关联任何 issue，跳过"
  exit 0
fi

# 目标状态：合并 → 关闭+Completed；开/重开 → In Review；被拒 → 回退 In Progress
if [ "$ACTION" = "closed" ]; then
  if [ "$MERGED" = "true" ]; then TARGET=completed; else TARGET=revert; fi
else
  TARGET=review
fi
echo "事件=$ACTION merged=$MERGED → $TARGET；关联 issue：$(echo "$issues" | tr '\n' ' ')"

# 单个 issue 的写入失败只记日志继续，不中断其余 issue（不用 set -e 放大故障）
while IFS= read -r n; do
  state=$(gh issue view "$n" --json state --jq .state 2>/dev/null || echo MISSING)
  if [ "$state" != "OPEN" ]; then
    echo "#$n 已是 $state，跳过"
    continue
  fi
  # 清掉所有 State:*，再挂目标标签。标签名带空格（🔍 State:In Review），必须逐行读。
  # 任一删除失败就跳过这个 issue：不然旧状态标签还挂着，新状态又叠上去，两个 State 并存
  failed=0
  while IFS= read -r l; do
    [ -n "$l" ] || continue
    if ! gh issue edit "$n" --remove-label "$l" >/dev/null; then
      echo "#$n 移除标签「$l」失败，跳过该 issue"
      failed=1
    fi
  done < <(gh issue view "$n" --json labels --jq '.labels[].name' | grep 'State:' || true)
  if [ "$failed" = 1 ]; then continue; fi
  case "$TARGET" in
    completed)
      # 先挂 Completed 再关闭：挂标签失败时留在 OPEN，下个事件还能补齐；
      # 关了却没标签的话，这个脚本对已关闭 issue 直接跳过，永远补不回来
      if gh issue edit "$n" --add-label "✅ State:Completed" >/dev/null; then
        gh issue close "$n" --comment "已在 PR #$PR「$TITLE」修复并合入 $BASE。" \
          || echo "#$n 关闭失败（标签已挂好），继续"
      else
        echo "#$n 挂 Completed 标签失败，保持 OPEN，继续"
        continue
      fi
      ;;
    review)
      gh issue edit "$n" --add-label "🔍 State:In Review" >/dev/null \
        || echo "#$n 挂 In Review 标签失败，继续"
      ;;
    revert)
      gh issue edit "$n" --add-label "🔧 State:In Progress" >/dev/null \
        || echo "#$n 回退 In Progress 标签失败，继续"
      ;;
  esac
  echo "#$n → $TARGET"
done <<< "$issues"
