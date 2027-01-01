# 插件兼容性核对

依据[市场目录](https://github.com/xjtu-dzhz/dzhz-server/blob/HEAD/services/web/public/plugin-market.json) 2026-12-15 23:28:17 +08:00 快照。下表链接定位到对应发布标签。逐包核对了市场大小、SHA-256、原始清单的 ECDSA/SHA-256 签名和清单所列文件的长度与摘要。公钥来自包内，首次信任仍需用户判断。离线检查未加载插件代码。

## 鸿蒙接入范围

[鸿蒙插件宿主](client/src/ohosMain/kotlin/PluginHost.ohos.kt)只声明 `web` 与 `web-ui`，未开放 v3 宿主能力，`jsEnabledByChannel = false`。安装时会拒绝要求其他运行时或未提供能力的包。仓库内的 [JSVM 引擎基础代码](client/src/ohosMain/kotlin/HarmonyJsvmEngine.ohos.kt)尚未接入市场插件执行流程。网页扩展在指定页面运行签名脚本与执行独立的 `js-v1` 插件是两条不同路径。

| 入口 | 已接入代码 | 待验证或受限 |
| --- | --- | --- |
| Plugins、PluginDetail | 复用原移动端列表、市场、详情和安装确认。市场与手选 ZIP 共用签名和文件校验。已支持 `web`、`web-ui`（同目标互斥）与 `webCasSites` 网页包管理（`PluginArchiveStore` 的 `setEnabled`/`setToolsEnabled`/`setToolEnabled`），升级、停用或卸载时通过 `onSitesInvalidated` 清理对应隔离会话 | 在设备上检查选择器取消、覆盖升级、重启、卸载及签名验证；DEX 执行器仍未启用（`supportedApi = 0`） |
| PluginWeb | 打开前重新检查已安装包，沿用网页地址与 WebVPN 选择，浏览器主框架按声明的来源限制跳转。Stage 5 已接 `PluginCasSiteOrigins` / `PluginWebVpnOrigins` 与 `PluginCasSessions`（`preparePluginWebSession` 使用 `LandingCasLogin(requireHttpsCredentials = true)`，`pluginWebBrowserCookies` 经 `BrowserCookieInstall.forPluginSite` / `forIssuer` 安装并严格排除 `login.xjtu.edu.cn`、`cas.xjtu.edu.cn` 与 `TGC`），补齐访客 WebVPN 拦截、`incognitoMode: true` 与 `Index.ets` `bindSession`/`isValidSchoolCookie` | 真实校方统一认证、WebVPN 网关免登与设备验收仍待完成 |
| Plugin、PluginTools | [移动端页面注册表](../data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorMobilePages.kt)将这两条路由标为不支持，保留限制提示 | 未开放代码插件的独立页面或动态工具。`web-ui` 的校验和脚本注入限于声明的网页目标 |

ZIP 只读取单磁盘 ZIP32 中未加密的存储和 Deflate 条目。读取使用 CPF 的系统 zlib。包内路径不会成为本机路径。写入新版本后再替换注册表，注册表写入失败保留旧版本。重启时只清理注册表未引用的版本包。已有注册表必须明确包含 `plugins` 数组。字段缺失、为 null 或类型错误时停止清理和安装，保留原包。设备断电、存储空间不足与真实系统回执仍待验证。

## 插件与通用平台接口

目标是让同一份插件业务代码调用共享接口，由宿主映射各端系统能力。现有 [Android PluginContext](../plugin/api/src/main/java/com/xjtu/toolbox/plugin/api/PluginApi.kt) 仍包含 Android Context。[PluginHostBindings.kt](../core/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginHostBindings.kt) 保留通用宿主接口。鸿蒙当前未向网页或第三方插件开放这些内部接口。

| 能力 | 共享层负责 | 鸿蒙负责 | 目前边界 |
| --- | --- | --- | --- |
| 窗口圆角 | 共享 Compose 页面通过 LocalWindowCornerRadiusPx 读取当前窗口值 | [窗口桥](host/entry/src/main/ets/pages/WindowCorners.ets)读取屏幕圆角，无法获取时返回 0 | 随宿主编译的页面可复用，未开放网页原生桥 |
| 私有状态 | 按插件 ID 隔离键，限制读写大小 | 私有文件原子替换、读取、移除 | 调用方不能指定其他插件的文件路径。停用保留状态，卸载才清除 |
| 提醒与静默 | 按插件隔离提醒编号及静默请求，使用通用截止时间和标题、正文 | [系统提醒](host/entry/src/main/ets/pages/PluginNotice.ets)登记、回读、撤销及失败回退 | 应用内静默。未授权全局勿扰，也不能用系统提醒执行任意插件代码 |
| 生命周期 | 共享会话封装存储、提醒和静默操作；撤销后拒绝旧会话继续写入 | 通过通用宿主命令同步系统提醒与清理 | 只是可复用的宿主内部映射，不是第三方 SDK 或代码执行接口 |
| 普通网页 | 路由只保存插件 ID。打开时重新验证安装记录、来源、WebVPN 选项及 `webCasSites` 隔离会话绑定，旧记录失效后不得重新入队 | ArkWeb 内容区呈现、受限 `bindSession` Cookie 交接（排除 CAS 主机与 `TGC`）、`webPageScript` 受控主题脚本注入与页面生命周期 | 不向插件交接主应用完整会话。真实网关免登与设备验收仍待完成 |
| 主题、版本、文件和通知 | 主应用已有可用接口 | 可复用已有系统绑定 | 尚无面向第三方 Kotlin 作者的通用调用约定 |
| 校园工具、资料与请求 | 已落位纯 KMP 契约（`KmpRegisteredPluginTool`、`KmpPluginUserProfile`、`PluginReaderHandoff`、`PluginUiNode`、`PluginRuntimeProvider`、`PluginReaderExtensionSeam`），按插件声明和授权约束数据范围与身份 | 不能将主应用完整会话交给插件；仅按 `webCasSites` 独立客户端与受限 Cookie 交接服务已验签 `web` 插件 | DEX 代码插件与动态工具执行器仍未启用（`supportedApi = 0`） |

普通网页及 `web-ui` 扩展插件的安装、启停、升级和卸载继续使用原有包校验与安装记录，升级、停用或卸载时触发 `onSitesInvalidated` 注销隔离站点会话。代码插件仅保留生命周期与纯 KMP 契约接口。验包通过不会启用任何 DEX 页面或工具。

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

1. 现有 `web` 协议能保留独立更新，维护成本最低。只运行作者明确发布的网页入口；Stage 5 已为 `web-ui` 接入 fail-closed 验签脚本注入（仅限声明目标且按目标互斥，不可拿来承载普通插件页面），并补齐 `webCasSites` 隔离会话与 WebVPN 预热。
2. 若上游愿意改模板，可把纯 Kotlin 节点、事件与业务放进 KMP 模块，Android 保留原 DEX 入口，鸿蒙在构建期编入审核过的模块。维护成本中等，插件代码升级需要重发 HAP。Stage 5 已提前落位纯 KMP 契约（`PluginRuntimeContract.kt` 与 `PluginRuntimeSeam.kt`），尚未接入具体第三方代码插件或 DEX 执行器（`supportedApi = 0`）。
3. [共享插件协议](../docs/plugins.md)已定义 `declarative` 声明式扩展和 `js-v1` 代码插件。鸿蒙宿主当前未将这两种类型列入支持范围。

共享目录和包规则已通过八份真实清单的 JVM 离线解析。该结果不代表鸿蒙设备已验签或运行插件，五个插件路由仍需逐项验收。

## 2026-12-25 鸿蒙适配评估表与 JS + DEX 跨端插件体系提案

> 以下各节保留 2026-12-25 的方案讨论。文中的能力表、阶段计划、示例文件名和性能目标均为当时的提案。当前可用范围见[鸿蒙接入范围](#鸿蒙接入范围)，协议定义见[共享插件文档](../docs/plugins.md)。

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

### 三、基于现有底座的最小改动清单（不推倒重来，不新建仓库）

核对当前分支已有代码：`shared/model`（`PluginModels.kt`）、`shared/network`（`MarketIndex.kt`）、`shared/data`（`PluginInspection.kt` / `PluginArchiveStore.kt` / `PluginCrypto`）和 `core`（`MobilePluginHost.kt` / `PluginHostBindings.kt` / `MobilePluginsPage.kt`）均已在 `commonMain` 就位；`plugin/api/PluginUi.kt` 除 `@JvmOverloads` 外已无平台依赖，`PluginContext` 13 个成员中已有 11 个是纯基本类型 / JSON。因此落地只需动 **5 处增量改动**：

1. **`PluginUi` 与 `PluginUiRenderer` 下沉公共层**：将 `PluginUi.kt` 25 种节点移入 KMP 公共层（新增 `UiCountdownNode`），Android 保留原 `plugin/api/` v2 签名与二进制兼容；将 `app/.../PluginUiRenderer.kt` 迁至 `core/commonMain`，三端共用同一份 Compose/MIUIX 渲染器。
2. **清单与市场增量字段（保持 `schema = 1`）**：`PluginPackageManifest` 增加可选 `js: PluginJsPart?` 并放行 `type == "js"`；`MarketEntry` 增加可选 `artifacts: List<MarketArtifact>`，顶层继续指向旧 Android DEX。
3. **跨端 `PluginContext` 最小替换**：沿用现有 `schoolTool`、`currentUserProfile`、`siteRequest`、`openPackageFile`、`notify`、`toast`、`log`、`scheduleTimer`、`cancelTimer` 同名同 JSON 契约；仅把 `dataDir()` 替换为接入 `PluginHostBindings.Session` 的 `readState/writeState`，移除 `applicationContext` 并按需补充跨端 Capability RPC。
4. **仅新增 1 个薄 JS 执行器（`expect/actual`）**：`core` 新增 `PluginJsRuntime` + `PluginJsSession`；鸿蒙新增 `jsvm_bridge.cpp`（`libjsvm.so`）+ `PluginJsRuntime.ohos.kt` 并在 `PluginHost.ohos.kt` 放开 `type == "js"`；iOS 新增 `PluginJsRuntime.ios.kt`（`JavaScriptCore`）。现有验签、注册表与安装页全部复用。
5. **仓库体系维持现状（暂不新建仓库）**：协议源码继续留在 `xjtu-dzhz/dzhz`，市场索引留在 `xjtu-dzhz/dzhz-server`，双产物构建模板与 `package.py --js` 留在 `xjtu-dzhz/dzhz-plugin-template`，各插件保持独立仓库与独立 TOFU 私钥；仅在跨端插件超过 ~10–15 个、需发版本化 Maven/Gradle 插件时再评估拆出 `dzhz-plugin-sdk`。

---

### 四、跨端能力接口表（Capability & Host Interface Matrix）

所有跨端能力均通过统一异步纯数据 RPC（`__host_invoke(cap, method, argsJson) -> resultJson`）调用，必需能力写入 `requiredCapabilities[]`，可选能力写入 `optionalCapabilities[]`：

| 能力 ID | 授权级别 | Kotlin SDK 调用 | JS 桥 RPC 方法 | Android 实现 | HarmonyOS 实现 | iOS 实现 |
| --- | --- | --- | --- | --- | --- | --- |
| `core.ui` | 必选默认 | `render()` / `onAction()` / `invalidate()` / `UiCountdownNode` | 宿主调 `__plugin_render` / `__plugin_action(sessionId, seq, ...)` | Compose / MIUIX | Compose / MIUIX | Compose / MIUIX |
| `core.meta` | 必选默认 | `nowMs()`、`platform`、`isDarkTheme`、`primaryColor`、`toast()`、`log()`、`openPackageFile()` | `meta.info` / `meta.toast` / `meta.readPkgFile` | 宿主状态 + 包目录 | 宿主状态 + `PluginArchive` | 宿主状态 + 沙箱包目录 |
| `cap.storage` | 默认隔离 | `storage.read/write/remove/keys`（原子写，限额 1 MB） | `storage.get/set/del/list` | `AtomicFile` 私有目录 | `PluginHostBindings` 原子文件 | `FileManager` 原子写 |
| `cap.secure_storage` | 需确认 | `secureStorage.get/put/remove`（按插件 ID 隔离） | `secure.get/set/del` | `AndroidKeyStore` AES-GCM | `AssetStore.ohos.kt`（`OH_Asset_*`） | Keychain Services |
| `cap.http` | 需域名白名单 | `http.request(method, url, headers, body, range?)` | `http.request` | Ktor / OkHttp | Ktor / `libcurl` | Ktor Darwin |
| `cap.cas_site` | 需站点声明 | `siteRequest(siteId, method, url, headers, body)` | `cas.request` | 现有 `casSites[]` 会话代理 | 共享 CAS 会话（隔离 Cookie） | 共享 CAS 会话 |
| `cap.http_wifi_bind` | 需确认 / 可降级 | `wifiHttp.request(...)`、`wifiHttp.reportValidated()` | `wifiHttp.request` / `wifiHttp.validate` | `Network.openConnection(NO_PROXY)` + `reportNetworkConnectivity` | `OH_NetConn_GetAllNets` + `libcurl` `OH_NetConn_BindSocket` + `reportNetConnected` | 降级默认路由 / 仅提示 |
| `cap.wifi_info` | 需确认 / 可降级 | `wifi.currentSsid(): String?` | `wifi.ssid` | `WifiManager` | `GET_WIFI_INFO` + `wifiManager.getLinkedInfo()` | `NEHotspotNetwork` |
| `cap.reminder` | 可选降级 | `reminder.sync(next, completed, dismiss)` | `reminder.sync` | `AlarmManager` + 通知渠道 | `PluginNotice.ets`（`reminderAgentManager`） | `UNUserNotificationCenter` |
| `cap.focus_quiet` | 可选降级 | `quiet.setFocusUntilMs(untilMs)` | `quiet.setUntil` | `AutoDndScheduler` / 应用内静默 | `PluginQuietRequests`（应用内静默） | 应用内静默 |
| `cap.file_export` | 用户确认 | `files.export(name, mime, bytesOrCacheId)` | `files.export` | `MediaStore` / SAF | `StagedExport.ohos.kt` | `UIDocumentPicker` |
| `cap.clipboard` | 用户确认 | `clipboard.copy(text)` | `clipboard.copy` | `ClipboardManager` | `pasteboard` | `UIPasteboard` |
| `cap.calendar_draft` | 用户确认 | `calendar.openDraft(title, startMs, endMs, location)` | `calendar.openDraft` | `Intent.ACTION_INSERT` | `openEventEditPage` | `EKEventEditViewController` |
| `cap.school_tool` | 只读授权 | `schoolTool(name, argsJson)`、`userProfile()` | `school.tool` / `school.profile` | 19 个白名单工具 + Hello 缓存 | 复用共享 `shared` 只读工具 | 复用共享 `shared` 只读工具 |
| `cap.agent_tool` | 清单声明 | 实现 `PluginToolV3.execute(argsJson)` | 宿主调 `__plugin_tool(name, argsJson)` | 小岱工具注册 | 小岱工具注册 | 小岱工具注册 |
| `cap.reader_extension` | 声明式（L1） | 清单内声明 `readerAnnotations` / `readerAssistant` | 无需 JS，宿主直接解析清单 | 阅读器直接消费 | 阅读器直接消费 | 阅读器直接消费 |

---

### 五、JS 执行提速与性能红线（方案 3 提速版）

实测/架构瓶颈主要在“Kotlin/JS 冷启动解析”和“高频跨桥全量传树”，而非 JS 本身算力（鸿蒙 `libjsvm.so` 底层为 V8、iOS `JSC` 为 Nitro，均享有系统级引擎加速）。落实时按以下 **4 条提速措施** 控住性能：

1. **字节码缓存（CodeCache）与独立工作线程**：鸿蒙侧在安装或首次加载时通过 `OH_JSVM_CreateCodeCache` 缓存编译产物，按 `(pluginId, versionCode, engineVersion)` 建键落盘，目标二次冷启动 `< 15 ms`；所有 JS 调用固定在后台工作线程执行，绝不阻塞主线程 Compose 渲染。
2. **高频 UI 原生托管与防乱序**：倒计时类高频刷新改走 **`UiCountdownNode`** 由宿主原生按帧/按秒绘制；`UiFieldNode` 由原生控件管住中文输入法组合态和光标，防抖回传并附带 `sessionId + seq` 丢弃过期回包。
3. **重操作全下沉原生 Capability**：网络请求、加解密（HMAC/SHA/AES）、PDF 分片读取与缓存、大文件导出全部在宿主原生侧完成，跨 JS 桥只传轻量参数与结果，不传大 `ByteArray`。
4. **产物体积瘦身 + 协议对语言解耦**：Kotlin/JS 构建开启 ES Module + tree-shaking / minify；同时桥接契约只认单文件 `plugin.mjs`，允许新作者直接写轻量 **TypeScript**（产物体积 5–20 KB，零 Android SDK 依赖）。每插件独立隔离上下文并设单次执行超时（如 `200 ms`）与堆上限，异常时可熔断重载。

> 注：未采用 Wasm（Kotlin/Wasm 依赖 WasmGC 且 iOS 禁止三方 JIT，轻量独立引擎难以兼顾）及 Luau（标准库过于精简，缺少 `JSON`、`Promise/async`、`URL`、日期与生态库，宿主桥接维护成本过高）。

---

### 六、待选项（Open Decisions）

以下决策点待三端维护者与插件作者在原型验证阶段共同拍板：

| 编号 | 议题 | 候选方案 | 当前倾向与取舍点 |
| --- | --- | --- | --- |
| **O1** | **插件编写语言定位** | **A.** Kotlin/JS 为主，同时开放原生 TypeScript 写 `plugin.mjs`<br>**B.** 仅官方支持 Kotlin/JS（统一用一份源码产 DEX + JS） | 倾向 **A**：老插件走 Kotlin/JS 复用代码，新轻插件允许 TS 降低开发门槛并缩小包体；需多维护一份极简 TS 类型声明（`.d.ts`） |
| **O2** | **Android 端是否也接入 JS 引擎** | **A.** Android 仅保持 DEX，JS 仅给鸿蒙 / iOS<br>**B.** Android 后续也接入 QuickJS / JSVM，支持纯 TS 的 `js-v1` 插件全端运行 | 短期 **A**（改动最小、不增 APK 体积）；若开放纯 TS 插件（O1 选 A），中期需 **B** 否则纯 TS 插件在 Android 上无法安装 |
| **O3** | **计算器等重 JVM 库插件迁移路线** | **A.** 替换 `EvalEx`/`BigDecimal` 为跨端库（如 `bignum`/`decimal.js`）走 Kotlin/JS<br>**B.** 试点 3B TeaVM 从 JVM 字节码转 JS<br>**C.** 作者改用纯 TS + `decimal.js` 重写计算页 | 建议先小样对比 **A** 与 **B** 的算例精度回归与包体大小，精度不过关绝不上线 |
| **O4** | **校园网登录的鸿蒙落地形态** | **A.** 先以 KMP 编译期内置模块在鸿蒙真机验证 `OH_NetConn_BindSocket` + `reportNetConnected` + 桌面卡片<br>**B.** 直接等 `cap.http_wifi_bind` + `cap.wifi_info` 就绪后作为 JS 插件发布 | 倾向 **先 A 后 B**：网络网卡绑定与 Captive Portal 解除必须先真机验通，再抽象成稳定的跨端能力桥 |
| **O5** | **教材助手批注能力接入时机** | **A.** 独立于 JS 引擎，优先让鸿蒙阅读器直接消费清单里的声明式 `readerAnnotations` / `readerAssistant`（L1）<br>**B.** 等 JS 运行时就绪后与笔记页、`read_textbook_page` 一起接入 | 倾向 **A**：投入极小、零动态代码风险，可立即解锁手写笔色板与伴读入口 |
| **O6** | **番茄钟鸿蒙增强与锁机取舍** | **A.** 明确放弃企业 ACL 硬锁机（`ScreenTimeGuardKit`），由鸿蒙壳补充 `onBackground` 切出分心检测 + 桌面卡片 + 引导系统专注模式<br>**B.** 等待未来挂靠企业开发者主体申请 `MANAGE_SCREEN_TIME_GUARD` | 现阶段只能 **A**（开源未签名自签 HAP 无法签出企业受限 ACL）；架构上可预留可选 `cap.screen_guard` 探测位 |
| **O7** | **SDK 仓库与分发方式** | **A.** 继续留在 `xjtu-dzhz/dzhz` + `sync-api` 同步，不新建仓库<br>**B.** 单拆 `xjtu-dzhz/dzhz-plugin-sdk` 发布 Maven/Gradle 插件 | 现阶段 **A**；跨端插件超过 ~10–15 个或构建胶水复杂化后再切 **B** |
| **O8** | **市场目录演进与商店分发边界** | **A.** 维持 `schema = 1` + 可选 `artifacts[]`；仅在非商店自签/开源渠道启用 `js-v1`，商店渠道按华为 3.13 / Apple 2.5.2 审核口径开关<br>**B.** 升 `schema = 2` 另建新端目录 | 倾向 **A**：零破坏旧版 Android，同时保留按分发渠道独立开关 JS 插件执行的能力以规避上架审核风险 |

### 七、通用原语全量清单（逐项对齐 `feat/harmonyos` 现有通用接口）

核对 `shared/model/.../platform/`、`shared/designsystem/.../platform/`、`shared/data/.../platform/`、`core/.../plugin/`、`harmony/client/src/ohosMain/kotlin/Platform.kt`、`Host.kt` 与 `harmony/host/entry/src/main/ets/pages/Index.ets` 的全部现有通用接口后，按 **「① 已有可直接复用」「② 已有但高敏/宿主独占」「③ 真正需新补的 5 项」** 重新完整梳理。

所有开放给插件的原语必须同时满足两条准入红线：**① 业务无关（宿主内不出现具体插件名词），至少可被 2 类以上插件复用；② UI 节点只增新类、不改旧节点构造器参数，确保已编译 Android DEX v2 插件二进制兼容。**

---

#### 1. 界面与高频交互原语（`PluginUi.kt` + `core/.../PluginUiRenderer.kt`，1 份通吃三端）

- **现有 25 种基础节点（整体下沉公共层，保持构造签名兼容）**：
  - 布局容器（7）：`UiColumnNode`、`UiRowNode`、`UiGridNode`、`UiScrollRowNode`、`UiFlowRowNode`、`UiWeightNode`、`UiFillWidthNode`
  - 展示与排版（11）：`UiCardNode`、`UiTextNode`、`UiRichTextNode`、`UiKeyValueNode`、`UiProgressNode`、`UiBadgeNode`、`UiListItemNode`、`UiImageNode`、`UiIconNode`、`UiDividerNode`、`UiSpacerNode`
  - 状态反馈（2）：`UiLoadingNode`、`UiEmptyNode`
  - 基础交互（5）：`UiButtonNode`、`UiIconButtonNode`、`UiSwitchNode`、`UiFieldNode`、`UiSelectNode`
- **新增 6 种高频 / 通用原语节点（只增新类 / 包装节点）**：

| 原语节点 | 核心字段 | 宿主本地消化内容 | 适用场景（≥2 类） |
| --- | --- | --- | --- |
| `UiCountdownNode` | `endsAtMs`、`durationMs`、`pausedRemainingMs`、`mode`、`showProgress`、`dueActionId` | Compose 按秒/帧自绘倒计时/正计时与进度，仅到期回调一次 `dueActionId` | 番茄钟、考试倒计时、抢课/讲座倒计时 |
| `UiDebouncedFieldNode` | `label`、`value`、`actionId`、`hint`、`debounceMs`、`submitActionId`、`secret` | 原生控件管住中文 IME 组合态、光标与密码遮罩，防抖或提交时异步回传 | 资料库搜索、计算器输入、校园网账密表单 |
| `UiCollapsibleNode` | `title`、`summary`、`expandedByDefault`、`child` | 展开/收起状态留在 Compose `remember`，不触发跨 JS 桥 `onAction` | 资料目录分组、运行日志折叠、高级设置区 |
| `UiConfirmActionNode` | `child`、`actionId`、`title`、`message`、`confirmLabel` | 二次确认弹窗由宿主原生弹出，用户确认后才发 `actionId` | 注销校园网、清空历史、删除记录、重置计时 |
| `UiKeyedNode` | `key`、`child` | 映射到 Compose `key(id)`，列表增删/过滤时稳定复用控件、保住焦点与滚动位置 | 动态搜索列表、多输入框表单 |
| `UiSliderNode` | `label`、`value`、`min`、`max`、`step`、`actionId` | 拖动过程本地预览数值，松手完成时回传一次 `actionId` | 笔宽调节、时长滑块、阈值设置 |

---

#### 2. `feat/harmonyos` 已有且可直接复用给插件的通用接口（零重复造轮子）

| 分组 | 插件 Capability ID | 已有跨端接口 / 鸿蒙桥（直接复用） | 开放方式与安全约束 |
| --- | --- | --- | --- |
| **存储与安全存储** | `cap.storage` | `PluginHostBindings` + `shared/model/.../KeyValueStore.kt`（原子快照） | 默认开放；按插件 ID 隔离命名空间，上限 1 MB，停用保留、卸载清除 |
| | `cap.secure_storage` | `shared/data/.../SecureStore.kt` + `AssetStore.ohos.kt`（`OH_Asset_*`） | 需安装确认；按插件 ID 分配独立 `AssetPartition`，与主应用 CAS 凭据彻底隔离 |
| | `core.pkg_file` | `PluginArchive` / `BoundedZip` / `openPackageFile` | 默认只读访问已验签包内文件 |
| **编码与压缩** | `cap.codec` | `Base64Url.kt`、`Deflate.kt` / `ZlibCodec.kt`、`SecureRandom.kt`、`QrCodec.kt`、`Code128Codec.kt`、`QrDecode.kt` | 默认开放；纯跨端实现，省去插件自带 QR/压缩库体积 |
| **窗口与感官** | `core.meta` / `cap.feedback` | `Toast.kt`（`showBriefMessage`）、`Log.kt`、`BackHandler.kt`（`DzhzBack`）、`WindowCorners.kt`（`LocalWindowCornerRadiusPx`）、`SmallestScreenWidth.kt` | 默认开放；`onBack` 限单次受控拦截 |
| | `cap.screen_ux` | `KeepScreenOn.kt` / `SkikoWindow.acquireScreenOn()`（`deviceAwakeOn/Off`）、`SkikoWindow.haptic()`（`deviceHaptic`）、`WindowBrightness.ohos.kt`、`SensitiveContent.ohos.kt`（防截屏） | 可选能力；仅在插件页前台生效，离开页面宿主自动释放常亮/亮度/防截屏租约 |
| **剪贴板、分享与外链** | `cap.clipboard` | `shared/designsystem/.../CopyText.kt` | 仅写不读（不读取用户剪贴板），需用户动作触发 |
| | `cap.share` | `Share.kt` + `Index.ets`（`share` / `shareFile` / `sharePng` / `shareIcs`） | 拉起系统分享面板由用户确认 |
| | `cap.external_link` | `ExternalBrowserUrl.kt` + `Index.ets`（`external`）、`Dialer.kt`（`webDial`） | 仅允许 `https://`（拨号仅拉起拨号盘），须在用户点击动作内触发 |
| **文件、图片与 PDF** | `cap.file_export` | `TextFile.kt`、`StagedExport.ohos.kt` + `Index.ets`（`exportFile` / `exportDownload` / `save` / `savePng`） | 拉起系统另存为由用户选定位置，不直接暴露任意本机路径 |
| | `cap.file_pick` | `Index.ets`（`pickText` / `pickPdf` / `pickImages` / `pickArchive`）+ `PhotoPicker.ohos.kt`、`CropPhoto.ets`、`ImageDecode.kt` | 用户手动选取后返回只读内容或 `blobId`，不扫描相册/目录 |
| | `cap.pdf_read` | `PdfFiles.ets`、`PdfPageRenderer.ets`（`pdfPageCount` / `renderPdfPage` / `agentPdf`）、`KmpAgentDocReader.kt` | 仅操作用户授权选取的 PDF 或当前阅读器单页（配合 `cap.reader_extension`） |
| | `cap.bg_download` | `BackgroundTransfer.ohos.kt` + `BackgroundTransfer.ets`（`backgroundTransfer`） | 仅限清单声明的 HTTPS 域名，写入插件隔离 `blobId` 缓存 |
| **提醒、静默与日历** | `cap.reminder` | `PluginNotice.ets`（`pluginReminderSync` / `pluginReminderPrune`）+ `NoticeDelivery.kt`（`textNotice*`） | 可选降级；鸿蒙到点仅弹提醒，不后台拉起插件代码 |
| | `cap.focus_quiet` | `PluginQuietRequests.kt` + `openSceneSettings` / `scheduleNoticeSettings` | 应用内静默；仅提供跳转系统设置入口，不越权改系统全局勿扰 |
| | `cap.calendar_draft` | `Calendar.ets`（`calendarOpen` / `openEventEditPage`） | 仅拉起系统日历编辑页由用户确认保存，不静默写日历 |
| **离线识别（可选只读）** | `cap.offline_ocr` / `cap.offline_speech` | `OfflineOcr.ets`（`agentOfflineOcr`）、`OfflineSpeech.ets`（`speechLocal` + `MicrophonePermission.ets`） | 需逐项安装确认与系统动态授权；离线识别结果仅返回文本 |
| **校园、小岱与阅读器** | `cap.school_tool` / `cap.user_profile` / `cap.cas_site` / `cap.agent_tool` / `cap.reader_extension` | 现有 19 个白名单工具、`HelloProfileParser`、`casSites`、`PluginTool`、`readerAnnotations` / `readerAssistant` | 沿用现有权限边界与逐次授权规则 |

---

#### 3. `feat/harmonyos` 已有但明确「不开放给第三方插件」的宿主独占接口

以下通用桥已存在于 `Index.ets` / `ohosMain`，因涉及隐私、系统配额、高危硬件或主应用专属体验，**禁止直接暴露给第三方 JS/DEX 插件**（仅限宿主内置功能或 L3 原生壳按需承接）：

- **账号与安全类**：`verifyDevice`（生物识别）、`deviceInstallId` / `AnonymousId`、主应用 `KeyValueStore` / `FileSyncStorage`（WebDAV 全库同步）、`marketCheck` / `marketUpdate`。
- **高敏权限与后台类**：`calendarRead*` / `calendarSyncWrite`（读全量日历/批量写日历）、`cameraStream`（实时相机流）、`foregroundFix` / `WebLocationLease` / `SportsBgLocation`（定位与后台定位长时任务）、`ble*` / `nearLink*`（蓝牙/星闪）、`deferredSchedule`（2 小时周期后台进程）。
- **宿主专属界面与系统入口**：`updateForms`（7 个桌面服务卡片）、`shortcutsSync`（动态快捷方式）、`WindowSnapshot` / `PageSnapshot`（整页截屏）、`gameSurface` / `video*` / `report*`（小游戏/回放/学期报告专用通道）、`web*` 宿主级免密浏览器会话。

---

#### 4. 真正需要新补的底层原语（全量盘点后仅剩 5 项）

| 序号 | 新增项 | 具体内容 | 落地位置 |
| --- | --- | --- | --- |
| **1** | **UI 公共化与 6 个高频节点** | 将 `PluginUi.kt` + `PluginUiRenderer.kt` 迁至公共层，新增 `UiCountdownNode` 等 6 个通用节点（见第 1 节） | `shared/model`（或 KMP `plugin/api`）+ `core/commonMain` |
| **2** | **JS 沙箱执行器与会话调度** | `PluginJsRuntime`（鸿蒙 `jsvm_bridge.cpp` 接 `libjsvm.so` + `OH_JSVM_CreateCodeCache`，iOS 接 `JavaScriptCore`）+ `PluginJsSession`（`sessionId + seq` 防乱序、`invalidate()` 同帧合并、后台线程、200 ms 超时/堆上限熔断、`hasCapability()`、节流 `onAppLeave`） | `core/commonMain` + `harmony/` + `ios/` |
| **3** | **按插件隔离的 `cap.blob_cache` 句柄层** | 在已有 `cacheDirectory` / `BackgroundTransfer` / `StagedExport` 上包一层 `blobId` 句柄（`put`/`readRange`/`stat`/`release`），防止 PDF/图片大 `ByteArray` 进出 JS 堆 | `core/commonMain` + `harmony/client/src/ohosMain/` |
| **4** | **受限 `cap.http` 与 `cap.crypto` 补齐** | `cap.http`（校验声明域名白名单、支持 `Range` 落盘 `blobId`）；`cap.crypto` 在已有 `CasCrypto`/`PluginCrypto`/`Base64Url` 基础上补齐 `sha1`、`hmacMd5`、`hmacSha256`、`aesGcm` 统一标准导出 | `shared/data` + `harmony/` + `ios/` |
| **5** | **Wi-Fi 网卡绑定原语（`cap.http_wifi_bind` + `cap.wifi_info`）** | `OH_NetConn_GetAllNets` + `libcurl` `OH_NetConn_BindSocket`（禁代理）+ `connection.reportNetConnected` + `GET_WIFI_INFO` / `wifiManager.getLinkedInfo()`（面向校园网认证等局域网门户场景） | `harmony/client/src/ohosMain/` + `harmony/host/.../PluginWifi.ets` |
