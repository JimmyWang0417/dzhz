# 发版渠道与分发

版本号、分支与发布步骤以 [CONTRIBUTING.md](../CONTRIBUTING.md) 为准，本文只补充渠道、构建变体、止血与分发细节。

## 渠道

| 分支 | 构建 | 发布 |
|---|---|---|
| `main` | `release` 变体 | `vX.Y.Z` tag、GitHub Latest Release、`stable.json`，附桌面安装包 |
| `dev` | `preview` 变体 | `vX.Y.Z-beta.N` tag、GitHub Pre-release（`make_latest: false`）、`preview.json` |

`preview` 构建类型 `initWith(release)`：混淆、资源收缩与正式版同一套，能提前暴露只在 R8 后才出现的 keep / 序列化问题；非 debuggable；正式签名、同包名，可与正式版互相覆盖安装。堆栈是混淆过的，CI 按版本上传 `mapping.txt` 供 retrace。

`N` 由 CI 查 GitHub 上同核心版本已发布的预览 tag 取最大值加 1；`[skip preview]` 不占号，同一 run 重跑按提交 SHA 找回原号。

### 手动触发

在 Actions 运行 `Build & Release` 并选 `dev`：

- `publish_preview`：补发 `dev` 上累积的改动，不受 `[skip preview]` 影响。
- `release_preview`：改用 `release` 变体（命令与正式发布一致）构建预览版，用于正式版上线前连验几轮。也可在 head commit 写 `[release preview]` 触发。它仍是预览渠道：只写 `preview.json`、发 Pre-release，不动 `stable.json` 和 `latest` 别名。

### 推送范围

预览版只推给在「设置 → 更新」里开启「接收预览版更新」的用户，不做灰度分桶。`rollout` 字段固定为 `100`，仅为兼容旧客户端保留。

GitHub Pre-release 与 R2 上的预览 APK 都只保留最近 5 个：CI 按版本目录删除旧的。

## 止血

预览包出现严重问题时：

1. 首选立即合入修复，发布更高版本号的预览版；
2. 修复还没准备好时，先把有问题的 Pre-release 转为 draft 或删除，阻止未更新的用户继续拉取；
3. 不要靠改 Release 说明里的 `rollout` 止血，新客户端已不解析它。

## 分发

阿里云 OSS / ESA 已下线（`dzhz.zyxf.top` 不再可用），发版只传 Cloudflare R2 与 GitHub Release。

客户端更新渠道可选 `Cloudflare`（默认）、`GitHub`（Gitee、阿里云已下线，旧设置自动落到 Cloudflare）。`Cloudflare` 渠道读 R2 自定义域名 `https://dl.dzhz.top`（桶 `dzhz-releases`）。CI 通过 [`.github/scripts/r2_publish.py`](../.github/scripts/r2_publish.py) 写入：

| 对象键 | 用途 |
|---|---|
| `apk/<versionName>/app-release.apk` | 正式版按版本归档，`immutable` 长缓存，`stable.json` 的 `apkUrl` 指向这里 |
| `apk/latest/app-release.apk` | 正式版固定别名，每次发版覆盖，`Cache-Control: no-cache`；CI 核对它的大小与本次 APK 一致 |
| `stable.json`、`history/stable-<versionName>.json` | 更新清单（`no-cache`）与历史清单 |
| `apk/preview/<version>/app-preview.apk`、`preview.json` | 预览版，不写别名，只保留最近 5 个版本目录 |
| `project_story.json` | 学期手账「关于岱宗盒子」的线上数据，失败不影响发版 |

固定下载链接（官网、二维码等长期入口使用）：

```
https://dl.dzhz.top/apk/latest/app-release.apk
```

更新链路是：客户端读 `stable.json` / `preview.json`，按 `publishedAt` / `versionName` 比对版本，再从清单里的 `apkUrl` 下载。安装包按版本归档、内容不变，长缓存不会读到旧包；清单带 `no-cache`，版本号一变客户端立刻能看到。

R2 是默认渠道：正式版（`main`）或预览版的 R2 发布失败时，`build.yml` 最后的 `Fail if R2 publish failed` 会判红，提示重跑。凭据放在仓库 secrets：

| Secret | 用途 |
|---|---|
| `R2_ACCOUNT_ID` | Cloudflare Account ID |
| `R2_ACCESS_KEY_ID` / `R2_SECRET_ACCESS_KEY` | 仅授桶 `dzhz-releases` Object Read & Write 的 R2 API Token（S3 凭据） |
| `R2_BUCKET` | 桶名，当前为 `dzhz-releases` |
| `R2_PUBLIC_BASE` | 可选，自定义下载基址，默认 `https://dl.dzhz.top` |
