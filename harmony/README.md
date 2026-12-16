# 岱宗盒子 · HarmonyOS 手机端

页面由共享 Kotlin / Compose Multiplatform 代码渲染。ArkTS Stage 宿主加载 Kotlin/Native 动态库，提供 ArkWeb、网络、文件、日历和窗口能力。客户端直接访问学校及公开数据源，运行时无需电脑、Android 容器或自建服务。具体功能、网页入口和未验证项见[功能矩阵](FEATURES.md)。

## 从 GitHub Actions 取包

仓库的 **Actions → HarmonyOS → Run workflow** 默认只为指定分支构建 ARM64 手机 HAP。手动勾选“额外构建 x86_64 模拟器包”才会同时生成模拟器包。GitHub 托管的 Ubuntu runner 从对应提交检出源码，自行获取并校验 DevEco 命令行工具、CPF 和 MIUIX，不依赖开发机。打开成功的运行记录，下载名称含 `arm64-v8a` 的 unsigned artifact。解压后的 `source.txt` 记录源提交、运行链接、尝试次数、架构和签名状态。下载有效期为 14 天。

也可在仓库根目录使用已登录的 GitHub CLI、Python 3、Bash 和 GNU coreutils，替换下例中的运行编号与仓库名。无需安装鸿蒙 SDK。脚本对照 Actions 返回的提交、运行编号以及包内原生库标识，检查所选架构的 SHA-256，验证成功后写入 `harmony/build/actions/<运行编号>/`。

```bash
gh workflow run harmonyos.yml --ref main --repo JimmyWang0417/dzhz
# 构建成功后，使用运行链接末尾的数字
harmony/tools/download.sh <运行编号> JimmyWang0417/dzhz
```

下载脚本默认只取手机包。若手动构建时勾选了模拟器选项（CLI 加 `-f include_emulator=true`），可在仓库名后加 `x86_64` 只取模拟器包，或加 `all` 一次取齐两个包。每次下载会校验所选的全部产物，并拒绝覆盖已存在的运行目录。

这些产物用于开发测试。上架需要单独准备 Release App Pack、发布签名和 AppGallery Connect 配置，当前工作流不会读取这些凭据或提交上架。

## 图标与授权

桌面和启动窗口共用项目的 [512 像素图标](../web/src/wasmJsMain/resources/icons/icon-512.png)。首页折叠顶栏与致谢页复用共享设计系统的头像组件。使用“交小西”须遵守[素材声明](../THIRD_PARTY_NOTICES.md)。上游仓库自动启用。另获授权的 fork 可以将 Actions 仓库变量 `DZHZ_ARTWORK_AUTHORIZED` 设为 `true`，本地构建可设置同名环境变量。其余构建使用山形图标和印章。构建会核对 HAP 内的图标、头像和入口资源引用，`source.txt` 的 `project_artwork` 记录实际选项。

## 在 Linux x86_64 构建

在仓库根目录执行，使用 JDK 21、Node.js 24、Bash、Git、curl、Python 3、tar、unzip、GNU coreutils 和 GNU sed。构建工具需要能访问 Maven Central、CPF Maven、GitHub 及 OHPM。首次下载会占用数 GB。鸿蒙工程独立于 Android Gradle 工程，构建 HAP 不需要 Android SDK。

```bash
git clone --branch feat/harmonyos https://github.com/JimmyWang0417/dzhz.git
cd dzhz
harmony/tools/build.sh test
harmony/tools/build.sh --skip-tests arm64-v8a
```

直接运行 `harmony/tools/build.sh` 会执行测试并只构建手机包。显式指定 `x86_64` 构建模拟器包，或用 `all` 顺序构建两个目标。Manjaro 本机已有独立环境时，在仓库根目录使用 `harmony run harmony/tools/build.sh`。请在构建完成后再修改输入文件。

首次构建优先使用[华为官方下载](https://developer.huawei.com/consumer/cn/download/)的 `commandline-tools-linux-x64-26.0.1.450.zip`。可将 ZIP 放在 `~/Downloads` 或设置 `HARMONY_TOOLS_ZIP`。找不到本地安装包时，[sdk.sh](tools/sdk.sh) 下载固定版本的社区镜像，验证分卷哈希，再核对从官方 ZIP 计算的目录、文件、链接和可执行位摘要。请遵守工具及镜像的许可。已配置 DevEco 命令行环境时可以直接使用它。安装位置、依赖版本、许可证和校验信息见[依赖清单](DEPENDENCIES.md)。

| 内容 | 路径 |
| --- | --- |
| 手机用 ARM64 调试包 | `harmony/build/artifacts/arm64-v8a/dzhz-arm64-v8a-unsigned.hap` |
| 模拟器调试包 | `harmony/build/artifacts/x86_64/dzhz-x86_64-unsigned.hap` |
| 包校验 | 每个架构目录中的 `SHA256SUMS.sha256` 和 `verified.txt` |
| JVM 用例与日历用例 | `harmony/tests/build/test-results/` |
| JVM HTML 报告 | `harmony/tests/build/reports/tests/jvmTest/index.html` |
| 构建摘要 | `harmony/build/logs/` |

构建产物为 **unsigned debug**。ARM64 包还需要与 `com.xjtu.toolbox.harmony` 和设备匹配的合法签名，未签名包不能作为正式版直接分发。签名材料不进入仓库、普通 PR 和工作流。

```bash
abi=arm64-v8a
(cd "harmony/build/artifacts/$abi" && sha256sum -c SHA256SUMS.sha256)
python3 harmony/tools/verify.py "harmony/build/artifacts/$abi/dzhz-$abi-unsigned.hap" "$abi"
```

[打包脚本](tools/package.sh)每次调用 Gradle 的链接任务，清空对应架构的旧输出，创建干净的 Hvigor 工程，复制 Compose 资源和许可证。通过 [HAP 校验](tools/verify.py) 后再发布到产物目录。校验包括入口、Ark 字节码、资源、四个 ELF 库的架构，以及包内 `libkn.so` 和当次链接文件的代码段、常量段与构建标记。Hvigor 会剥离调试信息，因此不能只比整个动态库的哈希。

## 模拟器验收

需要能使用 KVM 的 Linux x86_64 机器以及带 Emulator 的完整华为命令行工具。CI 的精简 SDK 只用于编译。首次用官方命令行查看许可和镜像列表，按实际可用版本创建独立的手机实例。本次测试使用 Mate 70 Pro 配置、API 26 和 7.0.0.130 镜像。

```bash
Emulator -license
Emulator -imageList -deviceType phone
Emulator -install -deviceType phone -osVersion 'HarmonyOS 7.0.0(26.0.1)'
Emulator -create HarmonyPhone -deviceType phone -osVersion 'HarmonyOS 7.0.0(26.0.1)' -screenProfile 'Mate 70 Pro' -memory 4 -storage 8
Emulator -start HarmonyPhone -bootMode coldboot -hdcPort 15555 -noWindow
```

已有实例无需重复创建。下方 `--install` 使用 `harmony/tools/build.sh x86_64` 的本地产物。若已通过 hdc 安装云端模拟器包，运行脚本时去掉 `--install`，保留已安装的版本。等系统启动，在另一个终端连接调试端口。只在无个人数据和校园会话的专用模拟器运行下列测试。它会覆盖安装、终止进程、切换页面、在本地保存截图，指定 `--login-page` 时还会打开并取消学校认证。

```bash
hdc tconn 127.0.0.1:15555
hdc list targets -v
# 仅新装时检查协议页。由测试者自行阅读决定是否同意，脚本不代为确认。
python3 harmony/tools/smoke.py --install --first-launch
# 完成首启后运行。请使用无账号的专用模拟器，并保持默认设置。
python3 harmony/tools/smoke.py --install --login-page --extended
```

本机隔离环境用 `harmony doctor`、`harmony devices` 查看状态。尚未启动时运行 `harmony start -noWindow`。测试使用 `python3 harmony/tools/smoke.py --hdc 'harmony hdc' --install --login-page --extended`。扩展检查覆盖首页双向滚动与玻璃底栏、小岱独立按钮、前后台恢复、热启动草稿、各服务登录入口、冷启动空教室、通知与未登录日程。它不提交草稿或账号信息。截图在 `harmony/build/smoke/`，不上传 Actions。真实账号验收需本人在校方页面完成认证和二次验证，登录后再核对课表、考试、成绩以及会话过期和退出。不要将 Cookie、网页转储或账号截图附到日志里。

## 维护与持续集成

- [PhoneApp.kt](client/src/ohosMain/kotlin/PhoneApp.kt) 将导航、数据源和平台能力传给共享 `AppShell`、`HomeScreen`、`ScheduleScreen` 等页面。[MorePages.kt](client/src/ohosMain/kotlin/MorePages.kt) 连接校园服务。新增通用页面应先进入 `feature` 或 `shared`，再接入两端的 Host。
- [导航项](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/NavigationItems.kt)在 Android 与鸿蒙共用选中动画、拖动和无障碍语义。小岱通过共享壳的附件槽位加载 [BloubBotIcon](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/BloubBotIcon.kt)，点击进入对话页，暂不支持按住说话。Android 使用 COUI 材质，鸿蒙通过 Skiko 和仓库中的 Backdrop 采样、模糊和折射。顶部玻璃、阴影、字体与系统手势仍有平台差异。
- [独立 Gradle 工程](client/build.gradle.kts)从仓库中编译共享源码，保持根工程的 Kotlin、Compose、Ktor、AGP 版本不变。部分仍在 Android 或 JVM 模块内的可移植代码由 Sync 任务引入，包括 `BottomTab.kt` 和思源解析器。上游重构这些文件时需要复核提取规则。升级 CPF 前应先验证两种 ABI 和系统返回。
- [HarmonyOS 工作流](../.github/workflows/harmonyos.yml)接收开发分支推送、面向 dev 的相关 PR 和手动触发，[统一构建](../.github/workflows/build.yml)通过 `workflow_call` 调用。版本名、版本号从 Android 应用配置读取。推送、PR 和统一构建只打 ARM64 手机包。测试通过后按所选架构链接、打包、校验，上传带架构和提交号的产物、报告和摘要，保留 14 天。打开对应 run 的 Artifacts 下载并解压，再执行 `sha256sum -c SHA256SUMS.sha256`。普通 runner 不进行签名、校园登录或模拟器操作。
- [测试工程](tests/build.gradle.kts)直接编译生产解析代码，日历测试运行实际 ArkTS 逻辑并替换系统接口。模拟测试不能代替真机授权、同步、撤权和多账号验证。主工程回归另由 [PR Gate](../.github/workflows/pr-gate.yml) 负责。
