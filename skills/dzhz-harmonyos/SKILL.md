---
name: dzhz-harmonyos
description: 在 JimmyWang0417/dzhz 的 feat/harmonyos 分支同步上游 dev、适配鸿蒙、排查 ARM64 构建与 HAP 体积问题，或跟进鸿蒙 CI 时使用。
---

# 岱宗盒子鸿蒙适配

先看[迁移进度](../../harmony/MIGRATION_STATUS.md)和[原生依赖](../../harmony/DEPENDENCIES.md)。核对工作区、fork 和上游提交。用户要求同步时，将 `xjtu-dzhz/dzhz` 的 `dev` 合入 `feat/harmonyos`，保留分支已有适配。只推送到用户指定的 fork 分支，不开 PR。

## 先查现有实现

- 页面和业务逻辑复用 `feature/`、`core/` 和 `shared/`，Ktor 移动端装配在 `data/src/ktorMain/`。鸿蒙壳负责系统能力、生命周期和通用桥接，`HarmonyMobilePlatform.kt` 保持零 `@Composable`。
- 先查上游、CPF 社区适配和 Gradle 依赖树。已有可用的 OHOS KLIB 就直接复用。比如 Material 3 已引入 `graphics-shapes`，再编译一份源码会在原生链接时报重复定义。
- 对照合并前的分支检查以下锁定范围，保持内容不变。
  - `harmony/client/src/ohosMain/kotlin/` 下的 `VideoPlayer.ohos.kt`、`PluginHost.ohos.kt`（`supportedApi = 0`）
  - `harmony/host/entry/src/main/ets/pages/` 下的 `Calendar.ets`、`OfflineOcr.ets`
  - `app/src/main/assets/games/merge/` 和 [3 条薄壳例外](../../harmony/tests/policy/shell-exceptions.txt)
- 第三方声明沿用[现有口径](../../harmony/NOTICE/README.txt)，不附 `MulanPSL-2.0.txt`，不展开 `@ohos/rive` 内部 C++ 依赖。

## 验证和交付

从仓库根目录运行。同步前用 `BASE=$(git rev-parse HEAD)` 记录分支起点。按[构建说明](../../harmony/README.md)准备 SDK 和依赖，[check.sh](scripts/check.sh) 对照起点检查锁定文件和薄壳。

```sh
skills/dzhz-harmonyos/scripts/check.sh local "$BASE"
harmony/tools/build.sh test
harmony/tools/gradle.sh :client:compileKotlinOhosArm64
```

推送后按 HEAD 查询 [fork 工作流](../../.github/workflows/harmonyos.yml)。手工用 `gh run list` 或 `gh run view` 时带 `-R JimmyWang0417/dzhz`。用输出链接末尾的编号设置 `RUN_ID`，再[下载](../../harmony/tools/download.sh)和[检查产物](scripts/inspect_hap.py)（需 GNU binutils）。

```sh
skills/dzhz-harmonyos/scripts/check.sh ci --wait
harmony/tools/download.sh "$RUN_ID" JimmyWang0417/dzhz
python3 -B skills/dzhz-harmonyos/scripts/inspect_hap.py \
  "harmony/build/actions/$RUN_ID/arm64-v8a/dzhz-arm64-v8a-unsigned.hap"
```

- 只跑鸿蒙构建和独立回归，避开 `:app`、`:desktop`、`:ios`、`:web` 和已知失败的上游 JVM 任务。不要为 `:core:compileKotlinJvm` 改动 `MobileHomeAccountStats.kt` 或 `LmsHomeSummary.kt`。
- 跟到 `test` 和 `hap` 成功、`publish-hapstore` 跳过。失败时查日志、修复并复验。保持 ArkGuard 关闭、`publish_hapstore=false`、`hapstore_dry_run=true`。
- 体积实验以 Release-Lite 和 libdeflate 12 为基线。Full LTO 放到 CI，避免在 8 GiB Swap 的本机链接。按同一提交比较 HAP、库压缩前后大小、ELF 段、耗时和内存。默认启用前确认稳定、耗时可接受、验包和导出通过、收益至少 1 MB，保留 `DZHZ_FULL_LTO=false` 回退。
- 验包脚本复用 [verify.py](../../harmony/tools/verify.py)，核对猫和鲸两份 `.riv`、全部 `@CName` 入口与 `_konan_function_` 零残留。持有同次链接的头文件时加 `--header 路径/libkn_api.h`，否则只报告二进制导出。
- 每阶段用简洁中文汇报结果。交付时附提交和 CI 链接，说明未验证的真机或真实服务场景，重要变化同步到迁移进度。
