# 岱宗盒子 · HarmonyOS 手机端

鸿蒙手机端直接编译 Android 使用的 Kotlin / Compose Multiplatform 页面源码。ArkTS Stage 宿主加载 Kotlin/Native 动态库，提供 ArkWeb、系统安全存储、文件、日历和窗口能力。客户端直接访问学校及公开数据源，运行时无需电脑、Android 容器或自建服务。

**[查看迁移记录与阶段路由清单](MIGRATION_STATUS.md)** · [功能矩阵](FEATURES.md) · [插件兼容性](PLUGIN_COMPATIBILITY.md)

[共享页面注册表](../data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobilePages.kt)登记了 57 个页面入口，`Plugin` 与 `PluginTools` 两项仅显示不支持提示。主页与付款码浮层由[移动端外壳](../data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobileShell.kt)单独处理。部分页面仍由鸿蒙单独装配，功能和设备验收尚未完成。

## 从 GitHub Actions 取包

仓库的 **Actions → HarmonyOS Packaging → Run workflow** 构建 ARM64 手机 HAP，并将校验后的 HAP 封装为未签名的 AppGallery App Pack。GitHub 托管的 Ubuntu runner 从对应提交检出源码，自行获取并校验 DevEco 命令行工具、CPF 和 MIUIX，不依赖开发机。打开成功的运行记录，下载名称含 `arm64-v8a` 的 unsigned artifact。解压后的 `source.txt` 记录源提交、运行链接、尝试次数、架构和签名状态。下载有效期为 14 天。

也可在仓库根目录使用已登录的 GitHub CLI、Python 3、Bash、GNU coreutils 和 cmp，替换下例中的运行编号与仓库名。无需安装鸿蒙 SDK。脚本对照 Actions 返回的提交、运行编号以及包内原生库标识，检查所选架构的 SHA-256，验证成功后写入 `harmony/build/actions/<运行编号>/`。

```bash
gh workflow run harmonyos.yml --ref feat/harmonyos --repo JimmyWang0417/dzhz
# 构建成功后，将 RUN_ID 设为运行链接末尾的数字
harmony/tools/download.sh "$RUN_ID" JimmyWang0417/dzhz
```

下载脚本只取 ARM64 手机包。每次下载会校验所选的全部产物，并拒绝覆盖已存在的运行目录。

普通 PR 和默认手动构建提供未签名包。主仓 `main` 的[统一发版流程](../.github/workflows/build.yml)另设 `harmony-appgallery` 环境，满足发布条件后签名并向华为提交审核。HAP Store 发布单独控制，默认关闭。

## 图标与授权

获授权构建的桌面和启动窗口共用项目的 [512 像素图标](../web/src/wasmJsMain/resources/icons/icon-512.png)。首页折叠顶栏与致谢页复用共享设计系统的头像组件。使用“交小西”须遵守[素材声明](../THIRD_PARTY_NOTICES.md)。上游仓库自动启用。另获授权的 fork 可以将 Actions 仓库变量 `DZHZ_ARTWORK_AUTHORIZED` 设为 `true`，本地构建可设置同名环境变量。其余构建使用山形图标，缺少授权头像时与上游 Android 共用圆底兜底。构建会核对 HAP 内的图标、头像和入口资源引用，`source.txt` 的 `project_artwork` 记录实际选项。

## 在 Linux x86_64 构建

在仓库根目录执行，使用 JDK 21、Node.js 24、Bash、Git、curl、Python 3、tar、unzip、GNU coreutils 和 GNU sed。构建工具需要能访问 Maven Central、CPF Maven、GitHub 及 OHPM。首次下载会占用数 GB。鸿蒙工程独立于 Android Gradle 工程，构建 HAP 不需要 Android SDK。

```bash
git clone --branch feat/harmonyos https://github.com/JimmyWang0417/dzhz.git
cd dzhz
harmony/tools/build.sh test
harmony/tools/build.sh --skip-tests arm64-v8a
```

测试和打包使用当前提交记录的 compose-dzhz-ui 子模块版本。未初始化子模块时，脚本会将同一版本检出到 `harmony/.deps/dzhz-ui`。手机与模拟器打包共用 SDK 和 CPF Kotlin/Native 初始化流程，可用 `CPF_KOTLIN_NATIVE_HOME` 指定已安装的工具链。material-color-utilities-ohos 的本地构建产物放在 `harmony/.deps/team-maven`。

直接运行 `harmony/tools/build.sh` 会执行测试并只构建手机包。Manjaro 本机已有独立环境时，在仓库根目录使用 `harmony run harmony/tools/build.sh`。请在构建完成后再修改输入文件。

鸿蒙 x86_64 模拟器包使用独立入口 `harmony/tools/package-simulator.sh x86_64`，输出到 `harmony/build/artifacts/x86_64/`。该入口只供本地模拟器验证，不运行完整回归，不进入正式打包工作流；正式手机包仍由默认构建生成 ARM64。

要验证小岱骨骼动画，设置 `DZHZ_SIMULATOR_RIVE_SO` 为自行编译的鸿蒙 x86_64 `libohos_rive.so` 绝对路径。锁定的 `@ohos/rive@1.0.4` HAR 只带 ARM64 库。[社区源码](https://gitcode.com/openharmony-tpc/openharmony_tpc_samples/tree/master/ohos_rive) 的 `library/src/main/cpp/CMakeLists.txt` 会将 OHOS 工具链的 `x86_64` 映射到 `x64`。使用配套的 rive-runtime 子模块，确认静态库和最终动态库都以 OHOS 为目标。未提供动态库时，模拟器上的静态占位图不能证明动画可用。

首次构建优先使用[华为官方下载](https://developer.huawei.com/consumer/cn/download/)的 `commandline-tools-linux-x64-26.0.1.450.zip`。可将 ZIP 放在 `~/Downloads` 或设置 `HARMONY_TOOLS_ZIP`。找不到本地安装包时，[sdk.sh](tools/sdk.sh) 下载固定版本的社区镜像，验证分卷哈希，再核对从官方 ZIP 计算的目录、文件、链接和可执行位摘要。请遵守工具及镜像的许可。已配置 DevEco 命令行环境时可以直接使用它。安装位置、依赖版本、许可证和校验信息见[依赖清单](DEPENDENCIES.md)。

| 内容 | 路径 |
| --- | --- |
| 手机用 ARM64 未签名包 | `harmony/build/artifacts/arm64-v8a/dzhz-arm64-v8a-unsigned.hap` |
| 包校验 | 每个架构目录中的 `SHA256SUMS.sha256` 和 `verified.txt` |
| JVM 用例与日历用例 | `harmony/tests/build/test-results/` |
| JVM HTML 报告 | `harmony/tests/build/reports/tests/jvmTest/index.html` |
| 构建摘要 | `harmony/build/logs/` |

默认 ARM64 产物为 **未签名 Release-Lite**。ARM64 包还需要与 `com.xjtu.toolbox.hm` 和设备匹配的合法签名，未签名包不能作为正式版直接分发。签名材料不入库，普通 PR 不使用发布凭据。

```bash
abi=arm64-v8a
(cd "harmony/build/artifacts/$abi" && sha256sum -c SHA256SUMS.sha256)
python3 harmony/tools/verify.py "harmony/build/artifacts/$abi/dzhz-$abi-unsigned.hap" "$abi"
```

[打包脚本](tools/package.sh)每次调用 Gradle 的链接任务，清空对应架构的旧输出，创建干净的 Hvigor 工程，复制 Compose 资源和许可证。通过 [HAP 校验](tools/verify.py) 后再发布到产物目录。校验包括入口、Ark 字节码、资源、原生库架构（ARM64 还要求 `libohos_rive.so`），以及包内 `libkn.so` 和当次链接文件的代码段、常量段与构建标记。Hvigor 会剥离调试信息，因此不能只比整个动态库的哈希。

### Release HAP 无损压缩

[重打包脚本](tools/repack_hap.py)在 Hvigor 生成未签名包后、签名之前运行。默认模式保留每个文件的 ZIP 存储方式。对于已使用 DEFLATE 的 ARM64 原生库，脚本逐个比较系统 libdeflate 12 级和 zlib 9 级的输出，采用较小的结果。只需构建机提供 `libdeflate.so.0`（Ubuntu 包名 `libdeflate0`），手机端没有新增依赖。

- `DZHZ_HAP_COMPRESSOR=auto` 为默认值。构建机缺少 libdeflate 时自动使用 zlib 9。设为 `zlib` 可强制回退，设为 `libdeflate` 可在缺库时直接报错。
- `DZHZ_COMPRESS_RAWFILES=true` 仅供设备验证，默认关闭。它只尝试压缩指定目录的文本、KaTeX 字体和两份 Rive 动画数据。无体积收益的条目保持原样。验收时需检查冷启动、动画、公式、离线内容、学期报告及许可页面。

```bash
# 使用原有 zlib 打包路径
DZHZ_HAP_COMPRESSOR=zlib harmony/tools/build.sh --skip-tests arm64-v8a
# 单独验证资源压缩
DZHZ_COMPRESS_RAWFILES=true harmony/tools/build.sh --skip-tests arm64-v8a
```

## ARM64 手机验收

只使用支持 ARM64 的专用鸿蒙测试环境。下列脚本仅连接本机回环 HDC 端口，执行前请确认目标不含个人数据。只有测试环境允许安装未签名调试包时才使用 `--install`。需要签名的手机应在合法签名安装后跳过该参数。APK 行为基准取自未加入迁移改动的上游源码。

```bash
hdc tconn 127.0.0.1:15555
hdc list targets -v
# 首次安装时要求检出与云构建相同的提交。安装前重新检查哈希、来源、架构与原生库。
# 脚本只核对协议页面，不代为确认。
python3 harmony/tools/smoke.py --install "$RUN_ID" --first-launch
# 本人同意后在首次打开的账号页运行，不重启应用。
python3 harmony/tools/smoke.py --onboarding
# 返回主页后可单独复测日程，再运行完整访客检查。
python3 harmony/tools/smoke.py --schedule-only
python3 harmony/tools/smoke.py --extended
```

本机隔离环境用 `harmony doctor`、`harmony devices` 查看状态。尚未启动时运行 `harmony start -noWindow`。可为脚本指定 `--hdc 'harmony hdc'`，用 `--output` 为每个包指定不同的截图目录，默认目录为 `harmony/build/smoke/`。

| 检查 | 预期行为 |
| --- | --- |
| 首次启动 | `--first-launch` 只检查并截图协议页，随后退出 |
| 未登录主页 | 我的显示原生学号、密码表单，访客设置没有账号管理入口。未登录且无缓存的日程显示「查看学校课表需要登录」，点「去登录」进入账号管理 |
| `--login-page` | 等价于 `--onboarding`。只在首次账号页检查「已保存 0」并打开、取消原生添加账号表单。不会输入凭据或进入校方认证页面 |
| `--extended` | 检查搜索与系统返回、铃铛进入收纳、学辅搜索和排序控件、日程空态、日历弹层与返回、首页双向滚动、小岱按钮和未发送草稿、前后台恢复、冷启动与热启动深链、各服务认证入口、空闲教室和通知页 |

**截图验收需绑定构建来源。** 检查 Actions 产物的 `source.txt`、`verified.txt`、SHA-256 和 ABI，或核对本地构建输入、链接日志与包内 `libkn.so`。安装该包后冷启动，按上游原始源码核对控件、布局和交互。旧包截图、网页成功打开、脚本找到文字都不能单独证明页面一致。还需检查切换标签后状态保留、从底栏移除日程或学辅后再打开、键盘避让、末项可见性、玻璃效果、横屏及系统返回。

脚本不代为接受协议或授权，不提交草稿，不录入学校账号。截图不上传 Actions。真实账号验收需由本人在共享表单中输入账号和密码，并按校方要求完成二次验证，再核对课表、考试、成绩、思源消息、会话过期和退出。不要将 Cookie、网页转储或个人账号截图附到日志里。

### 手账音乐设备验收（待执行）

使用不含个人信息的学期和年度样例，分别确认默认开启、两首曲目切换、循环和音量渐入。关掉音乐后重新打开，应从暂停位置继续。加载期间离页、切号或退后台，确认迟到回调不会启动播放。播放期间退后台应暂停，回前台仅在开关仍开启时恢复。用系统音频中断覆盖渐入过程，确认不会自行抢回播放。

断网或歌曲不可用时，自动加载失败应静默关闭，手动重试失败才提示。检查报告正文和打码仍可离线使用。只记录请求域名、响应状态和播放状态，不保存签名链接、报告内容或账号资料。

## 维护与持续集成

[薄壳检查](tests/policy/check_shell.py)核对平台 Composable、ArkUI 控件、站点地址和登录入口，并禁止在应用构建脚本里截取或改写共享源码。[现存清单](tests/policy/shell-exceptions.txt)同时记录平台接口和仍待移除的旧实现，计数不代表验收通过。迁回共享层时同步删减对应行。GitHub Actions 对照上一次清单变更，PR 和推送还会对照目标提交或推送前的清单。新增条目、更换路径及增加次数均会失败。仅修改例外文件不能放行新实现。

### 共享页面与平台边界

- [HarmonyMobilePlatform.kt](client/src/ohosMain/kotlin/HarmonyMobilePlatform.kt) 提供平台能力。[KtorMobileApp.kt](../data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobileApp.kt) 管理账号工作区和会话，[KtorMobileShell.kt](../data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobileShell.kt) 连接 [MobileMainScreen](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileMainScreen.kt) 与路由栈。[KtorMobilePages.kt](../data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobilePages.kt) 注册页面，[KtorPublicFeeds.kt](../data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorPublicFeeds.kt) 提供公开数据源和教师照片缓存。分层与排错示例见[鸿蒙适配](../docs/skills/dzhz-harmonyos/SKILL.md)。
- [底栏定义](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/BottomTab.kt)、[手机顶栏](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileTopBars.kt)、[独立页容器](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/StandalonePages.kt) 和 [登录提示](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/LoginGate.kt) 位于 `core/commonMain`。两端使用已访问标签保留模式。两端共用手机窗口边距计算。鸿蒙通过共享的 [AppRouter](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/AppRouter.kt) 处理导航，系统返回通过平台适配传入。
- 首页速览和校园卡摘要由 [MobileHomeSummary](../feature/home/src/commonMain/kotlin/com/xjtu/toolbox/home/MobileHomeSummary.kt) 生成。周次、考试与课程数量复用 [HomeScheduleStats](../feature/home/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeScheduleStats.kt)。列表只展示当前账号已缓存的内容。
- 首页共用 [HomeHost](../feature/home/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeHost.kt)、[搜索结果](../feature/home/src/commonMain/kotlin/com/xjtu/toolbox/home/ServiceSearchContent.kt) 与[搜索目录](../feature/home/src/commonMain/kotlin/com/xjtu/toolbox/home/GlobalSearchIndex.kt)。搜索按[原文、全拼、首字母](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/util/SearchRank.kt)排序。铃铛由 [PhoneInbox](client/src/ohosMain/kotlin/PhoneInbox.kt) 接入共享收纳页，学校通知公告保留独立入口。应用公告另用共享[首页条幅](../feature/home/src/commonMain/kotlin/com/xjtu/toolbox/bulletin/BulletinUi.kt)和[公告详情](../feature/home/src/commonMain/kotlin/com/xjtu/toolbox/bulletin/NoticeDetailScreen.kt)，[公告逻辑](../data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobileApp.kt)按版本和有效期筛选，连接收纳、投票和平台更新入口。底栏候选只允许实际能渲染的页面，首页与搜索可另列网页。
- [我的](../feature/account/src/commonMain/kotlin/com/xjtu/toolbox/account/ProfileScreen.kt) 和[账号管理](../feature/account/src/commonMain/kotlin/com/xjtu/toolbox/account/AccountManagerScreen.kt) 共用页面结构。两端使用同一份账号事务、统一身份认证和短信验证代码。鸿蒙使用 Ktor Curl 连接学校，由系统 Asset Store 保管凭据。账号切换后不复用先前的网络会话，窗口重建不触发退出。学校真实响应、设备安全库和个人档案尚需实测。
- [学辅](../data/src/commonMain/kotlin/com/xjtu/toolbox/zyxf/ZyxfBrowseScreen.kt) 共用底栏页、独立页和搜索排序结构，平台提供输入控件及存储。[日历面板](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/SystemCalendarPanel.kt) 共用 ICS 导入流程。鸿蒙通过 [PhoneCalendar 与 PhoneCalendarWriter](client/src/ohosMain/kotlin/PhoneCalendar.kt) 接入系统日历读取和授权后的同步写入。
- [共享组件库](../thirdparty/compose-dzhz-ui) 的 `ui` 模块提供底栏导航项与玻璃效果。鸿蒙编译其 `commonMain`、`skikoMain` 和 `ohosMain` 源码。小岱使用 [PidaiNavButton](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/PidaiNavButton.kt)，语音输入通过 [KtorMobileShell](../data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobileShell.kt) 接入平台录音和转写能力。字体、阴影、触感和系统手势需实测。

### 工具链与分支

- `feat/harmonyos` 是 CPF 版本适配期间的开发分支。按[项目规范](../CONTRIBUTING.md)先面向 `dev` 集成，再随项目进入 `main`。[独立 Gradle 工程](client/build.gradle.kts) 使用 CPF 工具链，不改根工程的 Kotlin、Compose、Ktor 或 AGP 版本。底栏已移入共享源码，无需从 Android 应用目录复制。空教室、学辅与[思源解析](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsParsers.kt)使用原始共享 Kotlin 源码，构建脚本不再替换业务判断或截取函数。
- [HarmonyOS Packaging 工作流](../.github/workflows/harmonyos.yml)接收功能分支推送、面向 `main`、`dev` 或 `feat/harmony-pr*` 的相关 PR 和手动触发。[统一构建](../.github/workflows/build.yml)通过 `workflow_call` 调用同一工作流。主流程透传同次 APK 的完整版本名（含 dev 或 beta 序号）和版本号。独立运行从 [Android 应用配置](../app/build.gradle.kts) 读取基础版本。客户端、包清单和下载校验使用同一份版本记录。推送、PR、统一构建及手动触发均只打 ARM64。HAP Store 真实发布仅允许主仓 `main` 显式开启发布并关闭试运行，使用 `harmony-hapstore` 环境。
- [测试工程](tests/build.gradle.kts)编译生产解析代码，日历测试运行实际 ArkTS 逻辑并替换系统接口。模拟测试不能代替真机授权、同步、撤权和多账号验证。主工程回归另由 [PR Gate](../.github/workflows/pr-gate.yml) 负责。
