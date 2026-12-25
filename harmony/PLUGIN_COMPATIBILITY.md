# 插件兼容性核对

依据[市场目录](https://github.com/xjtu-dzhz/dzhz-server/blob/HEAD/services/web/public/plugin-market.json) 2026-12-15 23:28:17 +08:00 快照。下表链接定位到对应发布标签。逐包核对了市场大小、SHA-256、原始清单的 ECDSA/SHA-256 签名和清单所列文件的长度与摘要。公钥来自包内，首次信任仍需用户判断。离线检查未加载插件代码。

## 鸿蒙接入范围

| 入口 | 已接入代码 | 待验证或受限 |
| --- | --- | --- |
| Plugins、PluginDetail | 复用原移动端列表、市场、详情和安装确认。市场与手选 ZIP 共用签名和文件校验。已确认的普通网页包保存在应用私有目录 | 在设备上检查选择器取消、覆盖升级、重启、卸载及签名验证 |
| PluginWeb | 打开前重新检查已安装包，沿用网页地址与 WebVPN 选择，浏览器主框架按声明的来源限制跳转 | 不接插件专属 CAS，相关包拒绝安装。WebVPN 只做地址转换，未实现与 Android 相同的会话预热和 Cookie 交接，网关可能要求重新认证 |
| Plugin、PluginTools | 两条均未实现，仅保留路由和限制提示 | 未加载 DEX、未运行市场代码、未开放工具调用或网页脚本注入 |

ZIP 只读取单磁盘 ZIP32 中未加密的存储和 Deflate 条目。读取使用 CPF 的系统 zlib。包内路径不会成为本机路径。写入新版本后再替换注册表，注册表写入失败保留旧版本。重启时只清理注册表未引用的版本包。已有注册表必须明确包含 `plugins` 数组。字段缺失、为 null 或类型错误时停止清理和安装，保留原包。设备断电、存储空间不足与真实系统回执仍待验证。

## 插件与通用平台接口

目标是让同一份插件业务代码调用共享接口，由宿主映射各端系统能力。现有 [Android PluginContext](../plugin/api/src/main/java/com/xjtu/toolbox/plugin/api/PluginApi.kt) 仍包含 Android Context。[PluginHostBindings.kt](../core/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginHostBindings.kt) 保留通用宿主接口。当前没有具体代码插件注册或执行器，这些内部接口也未向网页或第三方插件开放。

| 能力 | 共享层负责 | 鸿蒙负责 | 目前边界 |
| --- | --- | --- | --- |
| 窗口圆角 | 共享 Compose 页面通过 LocalWindowCornerRadiusPx 读取当前窗口值 | [窗口桥](host/entry/src/main/ets/pages/WindowCorners.ets)读取屏幕圆角，无法获取时返回 0 | 随宿主编译的页面可复用，未开放网页原生桥 |
| 私有状态 | 按插件 ID 隔离键，限制读写大小 | 私有文件原子替换、读取、移除 | 调用方不能指定其他插件的文件路径。停用保留状态，卸载才清除 |
| 提醒与静默 | 按插件隔离提醒编号及静默请求，使用通用截止时间和标题、正文 | [系统提醒](host/entry/src/main/ets/pages/PluginNotice.ets)登记、回读、撤销及失败回退 | 应用内静默。未授权全局勿扰，也不能用系统提醒执行任意插件代码 |
| 生命周期 | 共享会话封装存储、提醒和静默操作；撤销后拒绝旧会话继续写入 | 通过通用宿主命令同步系统提醒与清理 | 只是可复用的宿主内部映射，不是第三方 SDK 或代码执行接口 |
| 普通网页 | 路由只保存插件 ID。打开时重新验证安装记录、来源和 WebVPN 选项，旧记录失效后不得重新入队 | ArkWeb 内容区呈现、页面生命周期 | 未开放独立 CAS、脚本注入或宿主登录票据。需要网关重新认证的网页可能无法完成登录 |
| 主题、版本、文件和通知 | 主应用已有可用接口 | 可复用已有系统绑定 | 尚无面向第三方 Kotlin 作者的通用调用约定 |
| 校园工具、资料与请求 | 需要按插件声明和授权核对数据范围、身份及会话隔离 | 不能将主应用完整会话交给插件 | 尚未接入。现有校方网页免密授权不扩展到插件 |

普通网页插件的安装、启停、升级和卸载继续使用原有包校验与安装记录。代码插件仅保留生命周期映射接口。验包通过不会启用任何 DEX 页面或工具。

宿主在启动和插件清单刷新时核对活动会话，清理中间测试版残留的专注静默和本宿主登记的旧提醒。系统查询失败时保留回执，下一次启动或刷新继续核对，即使插件清单已空。停用保留私有数据，主动卸载才删除。合成测试覆盖两个插件的存储与提醒隔离、旧回调失效、系统撤销失败后的清理，以及静默存储失败时继续尝试系统撤销。模拟器此前登记返回 1700002，仍需在允许代理提醒的系统上核实实际投递、回读和撤销。

## 构建与运行的分界

[模板的构建任务](https://github.com/xjtu-dzhz/dzhz-plugin-template/blob/v1.0.2/.github/workflows/build.yml) 调用 Android Gradle 的 assembleDebug，再用 package.py 把 plugin.apk、清单、签名和附加资源封入 ZIP。七个代码插件都依赖 Android 的 plugin-api 模块。其同步任务会在缺少源码时拉取宿主 API，多数指向 dev，番茄钟固定了提交。核对版本时要同时看实际生成的包。彭康的发布任务直接校验并发布已有 ZIP。教材助手和番茄钟的标签中有打包脚本，未见发布工作流。

七份 APK 均含 classes.dex，检查 ZIP 和内层 APK 的文件名未发现可替用的 HTML、JS 或 Wasm 入口。宿主的 PluginUi.kt 定义界面节点，PluginApi.kt 的 render() 由插件代码生成节点，PluginContext 还暴露 Android Context。仅复用节点渲染无法得到运行时的界面与点击行为。

| 插件与版本 | 核实的依赖 | 可行方向与限制 |
| --- | --- | --- |
| [网页插件 1.0.0](https://github.com/xjtu-dzhz/dzhz-plugin-web-template/tree/v1.0.0) | package.py 直接签名，起始地址为一网通办，限制来源并默认开启可选 WebVPN | 原包无需重编。已接安装与受限浏览器入口，校方网关登录仍待验证 |
| [插件模板 1.0.2](https://github.com/xjtu-dzhz/dzhz-plugin-template/tree/v1.0.2) | Kotlin 生成 UiNode，工具使用 JSON | 优先用模板验证共享节点、点击事件和宿主接口。保留 Android 旧接口，避免破坏已发布的包 |
| [彭康资料库 1.2.4](https://github.com/xjtu-dzhz/dzhz-plugin-pkxdt/tree/v1.2.4) | HttpURLConnection、MediaStore、Window 返回处理 | 作者可共用查询和界面源码，文件和返回委托宿主。若作者提供正式网页版，可按原 web 协议发布 |
| [计算器 0.2.0](https://github.com/xjtu-dzhz/dzhz-plugin-calculator/tree/v0.2.0) | EvalEx、big-math 和 BigDecimal | 作者需要跨平台计算后端及精度对照测试，或自行发布等价网页插件 |
| [校园网络遥控器 0.1.4](https://github.com/Hz6826/campusnet-remote-plugin/tree/v0.1.4) | 通过 Android Messenger 和 Binder 连接另一款应用 | 需要对应服务和双方认可的通信接口，仅移植客户端无效 |
| [小组约时间 1.4.0](https://github.com/guoqiang-sourse/dzhz-plugin-group-time/tree/v1.4.0) | 日期计算、AtomicFile、系统日历、剪贴板、在线 API 和 Android KeyStore | 可先抽取时间匹配。在线密钥和日历交互须分别评估，不能仅移植本地算法就算完成 |
| [教材助手 0.3.1](https://github.com/guoqiang-sourse/dzhz-plugin-textbook/tree/v0.3.1) | 签名清单有色板、笔宽和伴读声明。笔记页和工具依赖代码 | 可向上游提议单独声明批注能力。现有 DEX 包不自动启用，不提取 PDF 正文或交给模型 |
| [番茄钟 1.0.1](https://github.com/guoqiang-sourse/dzhz-plugin-pomodoro/tree/v1.0.1) | 宿主计时接口、AlarmManager、系统设置与本地存储 | 原包依赖 Android DEX，鸿蒙未内置计时页面或注册此插件。全局自动勿扰暂缓 |

## 方案取舍

1. 现有 web 协议能保留独立更新，维护成本最低。只运行作者明确发布的网页入口。web-ui 是向指定页面注入脚本，不能拿来承载普通插件页面。
2. 若上游愿意改模板，可把纯 Kotlin 节点、事件与业务放进 KMP 模块，Android 保留原 DEX 入口，鸿蒙在构建期编入审核过的模块。维护成本中等，插件代码升级需要重发 HAP。先用模板验证，再考虑业务插件。此方案尚未实施。
3. 若必须独立热更新，需由上游定义受限、可签名的声明式节点和动作，维护版本与权限边界。成本较高。[当前协议](../docs/plugins.md)明确拒绝 declarative，不能直接启用。新执行协议、脚本注入和工具执行均留待单独评审。

共享目录和包规则已通过八份真实清单的 JVM 离线解析。该结果不代表鸿蒙设备已验签或运行插件，五个插件路由仍需逐项验收。

## 2026-12-25 鸿蒙适配评估表与 JS + DEX 跨端插件体系提案

结合[市场目录](https://github.com/xjtu-dzhz/dzhz-server/blob/HEAD/services/web/public/plugin-market.json)（2026-12-24 快照）与[多端插件提案 #1069](https://github.com/xjtu-dzhz/dzhz/discussions/1069) 中「Android 保留 DEX + 鸿蒙 / iOS 独立运行 JS 逻辑、由宿主原生组件绘制界面」的方向，对全部 8 个市场插件做逐项评估，并提出可落地的 **v3 跨端能力插件体系**。

### 一、8 个市场插件鸿蒙适配评估表（JS + DEX 视角）

| 插件与最新版本 | 核心平台依赖 / 痛点 | JS + DEX 可行性 | 所需跨端宿主能力（Capabilities） | 鸿蒙壳落地策略与能力边界 | 建议优先级 |
| --- | --- | --- | --- | --- | --- |
| **网页插件** `1.0.0` (`web`) | 仅声明入口 URL、来源白名单与可选 WebVPN | **已跑通**（无需 JS/DEX） | 现有 `PluginWeb`（受限 ArkWeb） | 维持现行 `web` 协议；补齐 WebVPN 会话预热与单站 Cookie 交接后即可完整对齐 | **P0**（已接入） |
| **插件模板** `1.0.2` (`dex`) | 6 个演示页；后台取数页用 `Thread` + `org.json`，其余均为纯 Kotlin `UiNode` | **高**（首版基线） | `cap.storage`、`cap.school_tool`、`cap.http` | 剥离 `Thread`/`org.json` 改走异步宿主任务与标准 JSON；优先验证中文输入法防抖、焦点、滚动、乱序丢弃与 25 种 `UiNode` | **P0**（架构验证基线） |
| **番茄钟** `1.0.1` (`dex`) | `PomodoroTimer` 为纯 Kotlin；外围依赖 `AtomicFile`、`Handler`、`AlarmManager` 与系统勿扰/闹钟设置跳转 | **高** | `cap.storage`、`cap.reminder`、`cap.focus_quiet`、`UiCountdownNode` | 复用现有 `PluginHostBindings` + `PluginNotice.ets`（`reminderAgentManager`）；后台到期不拉起代码，`autoStart` 靠时间戳补算或预排下一段；**无法做系统级硬锁机**（`ScreenTimeGuardKit` 的 `MANAGE_SCREEN_TIME_GUARD` 仅限企业开发者 ACL 审批），可由鸿蒙壳补充 `onBackground` 切出分心检测与桌面服务卡片 | **P0**（验证状态 + 提醒） |
| **彭康资料库** `1.2.5` (`dex`) | `HttpURLConnection`、PDF 分片读取与缓存、`MediaStore` 导出、返回键处理 | **高** | `cap.http`（支持 Range / 二进制缓存）、`cap.storage`、`cap.file_export`、`cap.back_handler` | 检索、目录过滤与缓存状态逻辑走 JS，HTTP 分片下载和系统文件另存委托鸿蒙宿主（复用现有 `StagedExport` / `PdfFiles` 能力），无需额外维护网页版 | **P1**（高下载量刚需） |
| **计算器** `0.2.0` (`dex`) | 依赖 JVM 库 `EvalEx` + `big-math` + `BigDecimal`，并暴露小岱 `calc` 工具 | **中**（需验证精度） | `cap.storage`、`cap.agent_tool` | 3A Kotlin/JS 需替换 `EvalEx`/`BigDecimal` 为跨端高精度库（如 `bignum` 或 `decimal.js`），3B TeaVM 可试探能否保留旧 JVM 库；**必须跑通原算例精度与异常回归**，不能只看编译通过 | **P1**（验证工具 + 精度） |
| **小组约时间** `1.4.0` (`dex`) | 日期时段匹配、`AtomicFile`、系统日历编辑页、剪贴板、在线 API 与 `AndroidKeyStore` | **中** | `cap.storage`、`cap.secure_storage`、`cap.http`、`cap.clipboard`、`cap.calendar_draft` | 本地时间交集算法直接走 JS；密钥存储映射鸿蒙 `AssetStore.ohos.kt`（隔离分区）；日历写入复用现有 `openEventEditPage`（拉起系统日历编辑页由用户确认），剪贴板走宿主桥 | **P1** |
| **教材助手** `0.3.1` (`dex`) | 签名清单已有声明式色板/笔宽/`readerAssistant`；笔记页与 `read_textbook_page` 工具依赖代码 | **中（宜拆两层）** | `cap.reader_extension`（声明式）+ `cap.storage` + `cap.agent_tool` | **分层落地**：第一阶段宿主直接消费清单中的声明式批注色板/笔宽与伴读入口（零代码即可在鸿蒙阅读器生效）；第二阶段再通过 JS 补齐笔记页与单页授权读取工具 | **P2**（先声明式后 JS） |
| **校园网络遥控器** `0.1.4` (`dex`) | Android 侧靠 `bindService`/`Messenger` 遥控独立 App（`CampusNetLoginAndroid`）；真正登录依赖深澜 Srun 加密、强制绑 Wi-Fi 网卡、204 探测、上报连通性、`AndroidKeyStore` 与前台常驻保活 | **需重构整合**（单 App 内置或扩宿主能力） | `cap.http_wifi_bind`（新提案）、`cap.wifi_info`、`cap.secure_storage`、`cap.agent_tool` | **鸿蒙上不再拆第二个独立 App，直接把认证本体整合进插件/宿主**：Srun 协议与加密（`xencode`/HMAC-MD5/SHA-1）纯 Kotlin/JS 可复用；宿主通过 `OH_NetConn_GetAllNets` + `libcurl` 逐 Socket `OH_NetConn_BindSocket`（禁代理）强走 Wi-Fi 网卡，登录后调 `connection.reportNetConnected`，凭据存 `AssetStore.ohos.kt`，SSID 补 `GET_WIFI_INFO` + `wifiManager.getLinkedInfo`。**后台边界**：`wifiInteraction` 长时任务仅限系统应用且 `WorkScheduler` 下限 2 小时，不做 24h 轮询，改用「进前台自动登录 + 小岱工具 + 桌面一键登录卡片 + `xjtu://` DeepLink 配合智慧场景」 | **P2**（需新增网络绑定能力或先以 KMP 内置验证） |

---

### 二、新插件体系提案：v3「JS + DEX 双产物 + 能力分级」体系

在 [#1069 方案三](https://github.com/xjtu-dzhz/dzhz/discussions/1069) 的基础上，为避免“为了跑 JS 引入沉重引擎”“高频计时/输入跨桥卡顿”“重系统能力插件无法落地”三类问题，建议演进为 **三层分工 + 系统原生 JS 引擎 + 能力声明桥** 的 v3 体系：

#### 1. 三层插件分层（不强求一刀切）

| 层级 | 产物类型 | 适用插件 | 执行方式与更新模式 |
| --- | --- | --- | --- |
| **L1 · 声明 / 网页层** | `web` / 声明式扩展段（如 `readerAnnotations`） | 网页插件、教材批注色板与伴读配置 | 零代码执行，宿主直接校验清单并渲染；可独立热更新、商店审核风险最低 |
| **L2 · 跨端逻辑层（主干）** | **`dex` + `js-v1` 双产物** | 模板、番茄钟、彭康资料库、计算器、小组约时间、教材笔记、整合后的校园网认证 | 同一份 Kotlin 源码构建两份签名包：Android 沿用 DEX 兼容旧端，HarmonyOS / iOS 运行 JS 逻辑输出 `UiNode` 树与工具 JSON，**宿主原生 Compose/MIUIX 渲染，无 WebView DOM**；支持插件独立热更新 |
| **L3 · 原生增强壳层** | 宿主内建能力 / 桌面卡片 / 深度链接 | 桌面服务卡片（`FormExtensionAbility`）、切后台分心检测、Wi-Fi 网卡级 Socket 绑定、硬件资产库 | 由各端原生薄壳提供标准化 Capability 接口，插件通过 `hasCapability()` 按需调用或优雅降级，不把平台私有代码塞进插件包 |

#### 2. 零包体膨胀的系统原生 JS 执行引擎

为避免给鸿蒙已约 70 MiB 的 `libkn.so` 再叠加第三方 JS 引擎体积，两端优先直接绑定系统自带的无 DOM JS 引擎：

- **HarmonyOS NEXT**：使用系统原生 **JSVM-API（`libjsvm.so`）** 创建独立隔离虚拟机实例（无 DOM、无文件/网络全局对象），由宿主注入白名单异步桥函数，并配置单次执行超时与堆内存上限。
- **iOS / macOS**：使用系统内置 **JavaScriptCore（`JSVirtualMachine` / `JSContext`）**，零包体增量，且符合 Apple 2.5.2 / 4.7 对系统引擎解释执行脚本的基本边界（仍须遵守不动态下发未声明敏感系统能力的规范）。
- **编译链选型**：新模板默认走 **3A（Kotlin/JS）** 配合纯数据版 `plugin-api-v3`；存量重 JVM 依赖插件（如计算器）可小样验证 **3B（TeaVM）**，若精度或维护成本不划算则替换为跨端纯算法库。

#### 3. 标准化能力桥（Capability Bridge）与渲染优化

1. **剥离 `android.content.Context`，改为清单声明 + 逐项授权的异步 RPC**：
   - 必需能力写进签名清单 `requiredCapabilities[]`，可选能力写进 `optionalCapabilities[]`；宿主安装前核对，缺失必需能力直接拒装并给出明确原因，升级新增敏感能力需用户重新确认。
   - 核心能力集：`cap.storage`（4 KB–1 MB 隔离存储）、`cap.secure_storage`（硬件加密分区，映射 `AssetStore` / Keystore / Keychain）、`cap.http`（域名白名单 + 可选 `casSites`）、`cap.http_wifi_bind`（强绑 Wi-Fi 网卡与连通性上报）、`cap.wifi_info`（当前 SSID 只读）、`cap.reminder`（定时代理提醒 + 应用内静默）、`cap.file_export`、`cap.clipboard`、`cap.calendar_draft`、`cap.school_tool`、`cap.agent_tool`。
2. **解决跨 JS 桥交互痛点的两项 UI 协议增强**：
   - **会话 + 单调序号防乱序**：每次 `onAction(sessionId, seq, actionId, value)` 附带序号，宿主丢弃过期回包；`UiFieldNode` 由原生输入框维护 IME 组合态与光标，防抖回传文本。
   - **原生托管高频节点（如 `UiCountdownNode`）**：像番茄钟这类每秒跳动的倒计时，不再让 JS 每秒重算并跨桥传整棵 `UiNode` 树，改为下发 `{ endsAtMs, durationMs, pausedRemainingMs }`，由宿主原生 Compose 自行按帧/按秒绘制，只在到达 `endsAtMs` 时回调一次 `onAction("timer_due")`。

#### 4. 市场分发与向后兼容（平滑演进）

- **市场目录保持 `schema = 1`**：顶层字段继续指向原 Android `dex` 包，确保旧版 Android 零感知正常更新。
- **新增可选 `artifacts[]` 数组**：同一插件条目下按 `platform` / `runtime`（`dex` | `js-v1`）/ `minHostVersionCode` / `requiredCapabilities` 挂载各自独立签名的 ZIP（使用同一作者 ECDSA P-256 公钥，沿用 TOFU 校验规则）。新端按运行时与能力筛选，无匹配包时明确提示缺失条件，不回退下载 DEX。

#### 5. 分阶段落地建议

1. **Phase 1（最小闭环）**：定义 `plugin-api-v3` 纯数据接口 + 鸿蒙 `libjsvm.so` 沙箱执行器 + `cap.storage` / `cap.reminder` + `UiCountdownNode`，先跑通 **插件模板** 与 **番茄钟** 两款真实插件。
2. **Phase 2（高频工具与小岱工具）**：补齐 `cap.http`、`cap.file_export`、`cap.secure_storage`、`cap.calendar_draft`、`cap.agent_tool`，接入 **彭康资料库**、**计算器**、**小组约时间** 与 **教材助手**（先声明式批注，后笔记页）。
3. **Phase 3（强网络与系统增强）**：补齐 `cap.http_wifi_bind` + `cap.wifi_info`（或先以 KMP 内置模块在真机验收 `OH_NetConn_BindSocket` 与 `reportNetConnected`），整合 **校园网登录**（含桌面卡片与 `xjtu://` DeepLink）。
