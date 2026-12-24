#!/usr/bin/env bash
# 校验 app/build.gradle.kts 的 versionCode：不低于已发同 versionName tag、大于上一正式版、
# 且不低于同核心版本的预览版（正式发布前必须拿到 preview.json）。
#
# 环境：VERSION、VERSION_CODE、R2_PUBLIC_BASE（可选）、GITHUB_REF（可选）
set -euo pipefail
case "${VERSION_CODE:-}" in
  ''|*[!0-9]*) echo "::error::versionCode 解析失败: '${VERSION_CODE:-}'"; exit 1 ;;
esac
# 上一个正式版：按创建时间取最新非预发布 tag（与 dev 的核心版本校验同一套口径）
STABLE_TAG=$(git tag -l 'v*' --sort=-creatordate | { grep -vE -- '-(dev|beta|alpha|rc)\.' || true; } | head -1)
STABLE_NAME=""
STABLE_CODE=0
if [ -n "$STABLE_TAG" ]; then
  STABLE_NAME="${STABLE_TAG#v}"
  STABLE_CODE=$(git show "${STABLE_TAG}:app/build.gradle.kts" | grep -m1 "versionCode" | sed -E "s/.*=[[:space:]]*([0-9]+).*/\1/")
  case "${STABLE_CODE:-}" in
    ''|*[!0-9]*) echo "::error::读不出 $STABLE_TAG 的 versionCode"; exit 1 ;;
  esac
fi
PREVIEW_NAME=""
PREVIEW_CODE=0
PREVIEW_LABEL="未校验"
PREVIEW_OK=0
# preview.json 是对外公开的：先走 secrets 里的公网直链，取不到再退到客户端用的同一个域名。
# 都失败时把 curl 原文打出来，别让它静默。
rm -f /tmp/preview.json /tmp/curl_err.txt
for url in "${R2_PUBLIC_BASE:+${R2_PUBLIC_BASE%/}/preview.json}" \
           "https://dl.dzhz.top/preview.json"; do
  [ -n "$url" ] || continue
  if curl -fsSL --max-time 20 --retry 2 -o /tmp/preview.json "$url" 2>/tmp/curl_err.txt; then
    echo "preview 清单来自 $url"
    VALUES=$(python3 -c 'import json; m = json.load(open("/tmp/preview.json", encoding="utf-8")); print(str(m.get("versionName") or "-"), int(m.get("versionCode") or 0))' 2>/tmp/curl_err.txt || true)
    if [ -n "$VALUES" ]; then
      read -r PREVIEW_NAME PREVIEW_CODE <<<"$VALUES"
      case "${PREVIEW_CODE:-}" in
        ''|*[!0-9]*) echo "::error::preview.json 里的 versionCode 不合法"; exit 1 ;;
      esac
      PREVIEW_LABEL="$PREVIEW_CODE"
      PREVIEW_OK=1
      break
    fi
    echo "::warning::$url 不是合法的预览清单：$(tr '\n' ' ' < /tmp/curl_err.txt)"
  else
    echo "::warning::取不到 $url：$(tr '\n' ' ' < /tmp/curl_err.txt)"
  fi
done
if [ "$PREVIEW_OK" != "1" ]; then
  # dev 推送不因 CDN 抖动红掉；正式发布则必须能校验「不低于同核心版本的 beta」
  if [ "${GITHUB_REF:-}" = "refs/heads/main" ]; then
    echo "::error::正式发布前读不到 preview.json，无法校验同核心版本 beta 的 versionCode；稍后重跑一次"
    exit 1
  fi
  echo "::warning::没有可用的 preview.json，本次跳过「不低于最近预览版」的比对"
fi
CORE_CURRENT="${VERSION%%-*}"
CORE_PREVIEW="${PREVIEW_NAME%%-*}"
echo "current=$VERSION ($VERSION_CODE) | stable=$STABLE_NAME ($STABLE_CODE) | preview=$PREVIEW_NAME ($PREVIEW_LABEL)"
if git rev-parse -q --verify "refs/tags/v${VERSION}" >/dev/null; then
  # 重发同一个 versionName（main 重跑）：不低于当初发布的号即可
  REPUBLISH_CODE=$(git show "v${VERSION}:app/build.gradle.kts" | grep -m1 "versionCode" | sed -E "s/.*=[[:space:]]*([0-9]+).*/\1/")
  case "${REPUBLISH_CODE:-}" in
    ''|*[!0-9]*) echo "::error::读不出 v${VERSION} 的 versionCode"; exit 1 ;;
  esac
  echo "重发 $VERSION：该 tag 当初的 versionCode=$REPUBLISH_CODE"
  if [ "$VERSION_CODE" -lt "$REPUBLISH_CODE" ]; then
    echo "::error::重发 $VERSION 的 versionCode $VERSION_CODE 低于已发布的 $REPUBLISH_CODE，用户不会收到这个包"
    exit 1
  fi
elif [ "$VERSION_CODE" -le "$STABLE_CODE" ]; then
  # 新版本（正式发布或 dev 预览）要严格越过上一个正式版
  echo "::error::versionCode $VERSION_CODE 必须大于上一个正式版 $STABLE_NAME 的 $STABLE_CODE；请在 app/build.gradle.kts 递增 versionCode"
  exit 1
fi
# 同核心版本的 beta：正式版可以与它同号，但不能更低
if [ -n "$PREVIEW_NAME" ] && [ "$CORE_PREVIEW" = "$CORE_CURRENT" ] && [ "$VERSION_CODE" -lt "$PREVIEW_CODE" ]; then
  echo "::error::versionCode $VERSION_CODE 低于同核心版本已发布的预览版 $PREVIEW_NAME 的 $PREVIEW_CODE，预览用户装不上这次正式版；请递增 versionCode"
  exit 1
fi
echo "versionCode ok"
