# 鸿蒙薄壳迁移进度

**当前基线：`upstream/dev` `0adac3f64` + Stage 6/7 + Batch A–E（成绩/图书馆/合成大西交修复、共享层收敛、`@ohos/rive@1.0.4` 2B 接入与通用纹理插槽策略、系统信号 `52..55`、MIUIX 圆角映射、共享 UI 与后台任务执行器、第三方声明对齐、`PhoneApp.kt` 等 17 个非平台文件删除与分层迁移，2026-12-26 更新，仅鸿蒙端适配）。** 已完成 Wave 1/2、Stage 2、Stage 3/4、Stage 5（`supportedApi = 0`）、Stage 6 包体积优化、Stage 7 HAP Store CI 发布链路（默认 `publish_hapstore: false` / `hapstore_dry_run: true`，未执行真实上架）及 Batch A–E 全量修复与结构瘦身。58 条路由分类维持不变（`完整对齐 4 / 等效替代 34 / 已接待验 9 / 系统受限 6 / 核心已接（扩展暂缓） 0 / 插件暂缓 3 / 未实现（插件排除） 2`）；整机与真实服务验收尚未完成。路由链接指向本分支的共享入口。

> **当前验证口径**　模拟器不是默认步骤。先用共享契约、离线合成、JVM/Node/ArkTS 定向测试和静态审计完成可验证工作。只有系统回执无法由替身覆盖，且目标 API 在隔离环境中确实可用时，才启动一次性探针。模拟器结果只记为模拟器结果，不能替代真机、真实校园服务、双机通信、市场渠道或真实里程验收。x86_64 可单独构建模拟器专用测试包；正式合并不纳入模拟器架构配置或产物。历史章节中的模拟器记录保留为证据，不表示本轮仍需重复启动。

## 自动换网与卡片回调

- [主仓库 #1332](https://github.com/xjtu-dzhz/dzhz/issues/1332) 鸿蒙默认网络信号 55 经过宿主 300 毫秒合并后，在自动模式下触发只读网络检查。切号、注销、新信号和手动设置会使旧结果失效。只撤销与新路径不一致的站点绑定，保留账号、固定网关和独立 Cookie。手动设置仍走 `applyNetworkMode()`。离线、超时及无效响应不强制换路，不重放业务请求。仍需在校园网与移动网络间双向实测。
- [本分支 #3](https://github.com/JimmyWang0417/dzhz/issues/3) 日历回包仍重新读取当前课表，用本次课表内的自建日程去重。两张同类卡片合并非空日历时，按代码路径统计，外部课表重载由三次降到两次（初始与回包各一次）。回包只为仍有效的卡片更新下一次刷新时间。未跨异步边界保留旧账号数据。

## 同步至 `0adac3f64`

- [#1327](https://github.com/xjtu-dzhz/dzhz/pull/1327) 本地教材改用共享 `LocalPdfPrefetch`，删除鸿蒙独立窗口实现。串行渲染优先当前页，重叠页在后台核对文件长度，缺失或长度变化时重读。前台读取继续校验 JPEG 头尾。清理单本书会取消其待处理任务。Android 的闹钟和桌面组件调度留在原端，鸿蒙课表卡片继续按类型复用同轮快照，保留各实例的交互状态。
- [#1328](https://github.com/xjtu-dzhz/dzhz/pull/1328) 复用壁纸玻璃着色器参数缓存与长对话分组缓存。切换会话或思考内容显示设置时重建分组缓存，定位推送复用已分组的行。浏览器轮询调整仅涉及 iOS。
- [#1325](https://github.com/xjtu-dzhz/dzhz/pull/1325) 复用拼音搜索和收纳角标优化。下载管理页按宿主能力订阅独立文件变更流。鸿蒙没有下载任务宿主时仍加载文件记录，保留手动刷新。Android 的目录扫描优化仅在该端生效。
- [#1330](https://github.com/xjtu-dzhz/dzhz/pull/1330) 协议与设置页按首页相同的 Dev 渠道判定提示稳定性。共享个人页登录框与账号管理页使用同一套 PR 风险提示。鸿蒙构建未提供 PR 编号，不从版本号推断 PR 身份。
- [ ] [#1299 小岱督学](https://github.com/xjtu-dzhz/dzhz/pull/1299) 待验证。保留共享存档对 `pidai_study/targets` 的集合类型声明，鸿蒙不展示开关，不申请应用使用权限。先在 API 20 及以上设备按[意图调试指南](https://github.com/openharmony/docs/blob/master/zh-cn/application-dev/application-models/insight-intent-debug.md)核对自定义后台意图，再单独验证小艺能否选择打开应用条件和后台动作。验收须覆盖不抢前台、切出或锁屏撤回、五秒展示和跨应用五分钟冷却。手动计时不能替代自动触发。

## 同步至 `dbf218499` 与 [#3 性能回归](https://github.com/JimmyWang0417/dzhz/issues/3)

合并 `13ad60b68` 后的 7 个 dev 提交。培养方案按账号保存，回放续传先校验文件和响应范围，同批重复任务只建一次。自建日程仍使用账号隔离和分行存储。整学期日历同步区分写入与重复日程能力，鸿蒙未实现的能力继续关闭。星闪订阅标记仍为一个零字节。

| 路径与条件 | 原路径 | 本次离线验证 |
| --- | --- | --- |
| 首页，有当前学期、无优化课表 | 命中也读 7 次 | 有效摘要 1 次。空、过期、另一账号无摘要或改学期均为 7 次 |
| 本地教材，连续移动 10 个五页窗口，每轮执行完毕 | 50 次预取 | 14 次，失败可重试。窗口仅记任务状态，前台仍读文件并检查 JPEG 首尾 |
| 小岱 PDF，查页数、正文、OCR | 3 次跨桥传原文、写文件和打开 | 原文跨桥 0 B，私有文件暂存一次，宿主替身打开 1 次。仍有令牌、操作参数和识别结果 |
| 两张同类课表卡，日历返回非空 | 2 次初始绑定、2 次日历查询、2 次合并绑定 | 各 1 次，异步回来重新读当前快照，单张取消不影响另一张 |
| 小岱，600 帧、每帧 3 个数值 | 1,800 条 | 合成输入 600 条，触发事件前单独刷新 |
| 公开图片，同 URL 并发请求，4 组显示配置 | 每次未命中都下载、解码 | 替身下载 1 次、解码 4 次。最后一个读者退出即取消，原图未加入长期缓存 |
| 扫码，每次消费前连续收到 3 帧，共 300 轮 | 900 次 Kotlin 像素复制 | 合成队列复制 300 次，未改变预览尺寸、格式或旋转 |

基线来自旧代码路径和 issue 样例。32 MiB 的 PDF 三阶段传输原先约 128 MiB Base64、96 MiB 写盘，现在写入 32 MiB，这些容量按输入推算。测试使用文件大小替身，没有在真机执行 32 MiB OCR。冷启动清理按进程和目录去重，后台只回收扫描开始前的遗留暂存文件，保留活跃导入。鉴权与会话校验仍在原路径。

### 真机验证与渲染计数

[可选诊断补丁](tools/perf-probe.patch) 只在独立的鸿蒙测试工作树中使用。仓库根目录执行 `git apply --check harmony/tools/perf-probe.patch` 和 `git apply harmony/tools/perf-probe.patch` 后构建测试包。按进程、单次启动拆分 HiLog，再用 `python3 harmony/tools/perf_summary.py < run.log` 汇总。补丁只记录事件、单调时间和计数，不记录账号、URL、文件内容或像素。正式构建不应用补丁。

- `preview`、`term`、`dashboard`、`refresh` 分别表示首页摘要预读返回、课表缓存读取返回、本地数据就绪和首页首轮刷新返回。结合 DevEco Profiler 的首帧与首次课表点击响应判断可操作时间。教材对照读取字节、锁等待 P95 和首张页图实际显示时间。
- `head_hidden` 统计头图在上拉完全离屏后的绘制。将 `glass_record` 的单调时间和图层编号对齐实际帧，检查同一帧内的多次录制。`grid_changed`、`grid_same` 统计首次组合后的网格提交。覆盖深浅色、经典与玻璃模式、转场、好友叠加、滚动返回。玻璃可能仍采样离屏图层，未暂停绘制或重置动画。
- 可选参数 `--frame-starts-us frames.txt` 读取同一次采样的实际帧起点，每行一个整数微秒，先与探针的单调时钟零点对齐。按相邻起点划分左闭右开区间，汇总同一帧内同图层的额外录制次数、离屏绘制和网格提交涉及的帧数。`outside` 是区间外事件数，`interval_p95_us` 是帧起点间隔的 P95，不能代替渲染耗时。没有对齐数据时省略该参数，避免用固定刷新率推测。
- 同机、同系统、同账号规模和操作轨迹下对比正式包与旧版本。用无日志包测帧耗时 P95、主线程长任务和峰值内存。额外核对 PDF 识别结果、同作者多帖与详情往返、扫码连续 30 秒成功率和首次识别延迟。日志开销会干扰耗时，未采集的指标不能记零。

## 同步上游 dev 至 `13ad60b68`

本次合并包含 `056eb919` 之后的 29 个上游提交。鸿蒙继续使用 `MobileApplication`、`MobilePageCatalog` 和 Ktor 移动会话。导航转场与页头共用现有实现，未在平台层复制业务页面。

- **语言与界面**　鸿蒙独立构建复用上游生成器编译通用和考勤字符串表。冷启动及回到前台时通过信号 `56` 更新系统语言，保留设置中的手动选择。共享日期选择器、加载动画和 WebDAV 全屏设置页沿用上游实现，WebDAV 仍不备份凭据。
- **首页与提醒**　正式账号的首页显示校园天气，小岱主动查询可刷新，后台仅使用有效缓存。日程通知合并出发、室外体育课和场馆预约降雨提示，提示受预报及预约时效限制。首页和通知卡片显示短标题，缓存原文和跳转标识保持不变。首页按共享课表规则区分放假、无课、已下课和缺失缓存，思源作业的相对截止时间随校园时钟刷新。
- **成绩与资料**　先显示教务成绩，再异步补充报表。成绩单另存等待系统返回，切号后不写入旧账号记录。学期手账资源跟随上游移到 `feature/termreport`，打包和验包使用同一目录，鸿蒙仍复用 `data/src/reportMain`。
- **认证与插件**　保留门户重试，继续限制回调目标、二维码登录入口和插件会话域。插件运行时契约与 WebUI 校验随上游同步，`supportedApi = 0`，不执行 DEX。旧版小岱每日预算只从同一账号的无损分区继承。
- **发包**　沿用 [同步前的 CI](https://github.com/JimmyWang0417/dzhz/actions/runs/51937292834) 的 Release-Lite 与 libdeflate 12 设置。该次 HAP 为 43,578,782 B。未开启 ArkGuard 或商店发布。
- **离线验证**　`harmony/tools/build.sh test` 策略 49 通过、1 跳过，Python 58、桥接 403、日历 18、JVM 142 套 933 项均通过。另在鸿蒙独立测试工程临时引入原有考试和学期排序函数，定向运行 `ScheduleTodayTest` 与 `LmsHomeTest` 共 19 项通过，未计入常规回归。
- **同步后验包**　[修复后的 CI](https://github.com/JimmyWang0417/dzhz/actions/runs/51945535864) 对应 `44fc84d83`。Material 3 已经引入 CPF 的 `graphics-shapes`，重复编译源码会导致原生链接报 `already bound`。改为复用同一 KLIB 后，测试和 ARM64 打包成功，商店发布跳过。未签名 HAP 为 43,768,277 B，较同步前增加 189,495 B。包内 `libkn.so` 压缩后为 36,855,071 B，原始大小为 108,559,352 B。下载后校验和与 `verify.py` 复验通过，仅有小岱猫和鲸两份 `.riv`。动态符号表保留全部 20 个 `@CName` 入口，`_konan_function_` 为 0。工作流未提供本次头文件。
- **待设备验收**　系统切换语言后的前台恢复、真实天气与日程通知、门户登录和成绩单系统另存，以及 WebDAV 全屏页返回和恢复流程。

## 通用鸿蒙壳实现原则

鸿蒙适配直接以通用宿主为目标，把 ArkWeb、定位后台任务、权限和生命周期等系统能力映射到共享层接口。业务规则由共享层承载，鸿蒙层负责平台 API 与生命周期映射，不为单个页面或业务另建一套规则。具体场景可用于验证映射，但不先针对单一场景硬编码、再重构成通用壳。

| 核对维度 | 结果（Batch A–E） | 如何理解 |
| --- | --- | --- |
| [路由定义](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/nav/AppRoute.kt) | 58 种 | 完整对齐 **4** · 等效替代 **34** · 已接待验 **9** · 系统受限 **6** · 核心已接（扩展暂缓） **0** · 插件暂缓 **3** · 未实现（插件排除） **2**（详见[离线路由审计](OFFLINE_ROUTE_AUDIT.md#58-条路由)） |
| 暂不做项声明 | 已单列 | 见[暂不做项与原因声明](OFFLINE_ROUTE_AUDIT.md#暂不做项与原因声明)（动态 DEX 执行器、应用市场渠道、独立 ArkUI 转场/金标联盟、UI 壳改写 PR6、无公开写接口的系统免打扰） |
| Batch E 本机 ARM64 Release-Lite 未签名 HAP | **44,999,190 B（42.91 MiB / 45.00 MB）** | 相对基线 `191,015,804 B（182.17 MiB）` **−76.44%**（较 Batch D `+92,096 B`），仍远低于 `50 MB` 目标；含 `@ohos/rive@1.0.4`（`libohos_rive.so` 与 `pidai_{whale,cat}.{riv,webp}`，打包临时目录剔除 93 个未用示例 `rawfile` 19.43 MB）；`libkn.so` 压缩 `38,344,251 B` / 原始 `108,010,992 B`，SHA-256 `6fac9678125335302b8d0c23b2ff3cf99445fcc91934f9601b1401ab4d1e8fab`，`build_id` `7557aa42a940f6f631f65e3b2997811228ef1915` |
| 离线回归（Batch E） | 全通过 | `build.sh test` 策略 **50（49 通过 / 1 跳过）** · Python **53/53** · Node 桥接 **401/401** · 日历模拟 **18/18** · JVM **137 套 / 883 通过**（含 `KtorLmsAndCardTest`） · `Calendar.ets` / `VideoPlayer.ohos.kt` / `PluginHost.ohos.kt` / `OfflineOcr.ets` / `shell-exceptions.txt` 未改动 · 零真实网络上传 |
| 全部操作通过鸿蒙设备回归 | 本版本暂无逐条通过记录 | 旧版本的登录、冷启动与课表反馈不替代本版验收 |
| [薄壳例外清单](tests/policy/shell-exceptions.txt) | [3 条逐项核对](SHELL_REVIEW.md) | 包括平台绑定和历史差异。条数不等于缺失页面数，列入例外也不代表获得批准 |

## 当前总览与推进路线（2026-12-26）

### 已完成（Wave 1 `c7e299dd` + Wave 2 `a09d8c7a` + Stage 2 `761a9601` + Stage 3/4 `5ae69db6` + Stage 5 `7d88f0af` + `upstream/dev` `056eb919` 同步 `e5dcacb3` + Stage 6 `a7caa725` + Stage 7 + Batch A `50c85f50` + Batch B `238f42c9` + Batch C `a5211791` + Batch D `d17fbe62` + Batch E）

- **58 路由细化审计**：完整对齐 **4**、等效替代 **34**、已接待验 **9**（`#1`/`#3`/`#10`/`#17`/`#19`/`#35`/`#42`/`#44`/`#49`）、系统受限 **6**（`#2`/`#21`/`#30`/`#32`/`#38`/`#45`）、核心已接（扩展暂缓） **0**、插件暂缓 **3**（`#24`/`#34`/`#37`）、未实现（插件排除） **2**（`#33`/`#36`）。
- **Wave 1–2 并行交付**（已合入 `c7e299dd` / `a09d8c7a`）：
  - `H19e` 星闪公开 **`@kit.NearLinkKit`** + BLE 透明回退；`AutoDnd` 方案 A+；`#1`/`#32`/`#38`/`#49` APK 行为对齐。
  - `#3 Agent` 9 项非插件扩展与方案 A 本机优先 `@kit.CoreVisionKit` / 可切换 `KtorDeepSeekOcr` OCR、`@kit.PDFKit` 文档读取、`KtorDeepSeekWebTools`/`KtorWechatSearch`、`TransientLease`、`publishAgentAlarm`（`0x800000..0x80ffff`）、`general.image` 分享、`PageSnapshot.ets` 与 `PidaiDeferredWork.ohos.kt`（Work ID `20`）。
- **Stage 2 并行交付**（`761a9601`，同步 `upstream/dev` `11eabe37`）：
  - 补齐 WebDAV 同步与三方合并（`FileSyncStorage.ohos.kt`、`WebDavAutoSync.kt`、`DeferredTask` ID `21`）、整学期课表日历同步（`TermCalendarPolicy.kt`、`PhoneCalendar.kt`）、空教室「我坐这儿」提醒（`StudySeatReminderPlan.kt`、`localReminderSync` `0x7fff00`）、刷卡提醒（`SwipeReminders.ohos.kt`、`SwipeReminderWork.kt`、Work IDs `22..23`、通知 ID `3105`）、纯 KMP `TermReportFill`（`#1239`）与随包 `termreport/*` rawfile 资源，并完成 `#1215` `KtorAccounts` 薄适配器对齐。
- **Stage 3/4 全部 6 项获批升级（`5ae69db6`）**：
  - **Browser（U1a）**：将 16 域 `SCHOOL_COOKIE_HOSTS` 与 `keepOutOfWebView` 迁至 [SchoolLinksRules.kt](../shared/network/src/commonMain/kotlin/com/xjtu/toolbox/browser/SchoolLinksRules.kt)（Android `BrowserScreen.kt` 与 `CasKtorBindings.kt` 复用去重）；`CampusSession.schoolWhitelistBrowserCookies`、`BrowserSessionHandoff.forSchoolHost`、`PhoneBrowser.kt` 与 `Index.ets` 收紧为单站不可变 `cookieHosts`，删除无关 `gateways` 循环，保持 `incognitoMode: true`、CAS `TGC` host-only + `Secure` 与关闭清理。
  - **LMS `L1+L2+L3`（U1b）**：`BackgroundTransfer.ets` 新增 `LegacyContinuousTaskCoordinator`（API 17–20 串行引用计数共享长时任务，与 `WebLocationLease.ets` 共用）；`CampusSession.lmsBrowserCookies` 直连分支补入 `https://identity1.xjtu.edu.cn/` SSO Cookie（绝不向 `lms-h5` 导出 `session`）；`Files.ets` 使用 `picker.DocumentPickerMode.DOWNLOAD` 直存下载目录并在低版本/不可用/写失败自动回退 `saveAs`（`LmsFiles.ohos.kt` 接入）。
  - **Fitness `F1+F2` 与 Schedule（U2a）**：`MobileCampusSportsScreen.kt` 新增默认开启的 `SportsDarkScreenCover`（OLED 纯黑防误触遮罩，长按或右滑 ≥`120.dp` 解锁）、`SportsRunToolbarActions` 与 `SportsBgLocationConfirmDialog`；新增默认关闭实验开关 [SportsRunPreferences.kt](client/src/commonMain/kotlin/SportsRunPreferences.kt) 与 [SportsBgLocation.ets](host/entry/src/main/ets/pages/SportsBgLocation.ets)（`ACCURACY`/`TRAJECTORY_TRACKING` + `.javaScriptOnDocumentStart` 注入前台透传/后台 WGS-84 推送，忽略模拟位置、零 `backgroundTaskManager`/`LOCATION_IN_BACKGROUND`/日志落盘）。Schedule 在 `CalendarRead.ets` 新增 API 26+ `calendarReadOpenEvent`（`calendar.openEventEditPage(eventId)`，`Calendar.ets` 未改动），`PhoneCalendarWriter.openEvent` 与 `SystemCalendarOpener.Exact` 接入，`ScheduleDetailSheets.kt` 新增删除引导与一键「复制日程标题」。
  - **Settings 动态快捷方式、有界代理提醒与 AutoDnd 文案（U2b）**：`LauncherProfile.kt` 生成 4 项可见默认入口与其余合法目录服务隐藏候选；新增 [Shortcuts.ets](host/entry/src/main/ets/pages/Shortcuts.ets)（`@kit.AbilityKit` `shortcutManager` API 20+/26+）、[LauncherShortcutPreferences.kt](client/src/commonMain/kotlin/LauncherShortcutPreferences.kt) 与共享 `LauncherShortcutEditor`（`PhoneApp.kt` 严格候选 URI 回退）；新增 [ScheduleProxyReminderPlan.kt](client/src/commonMain/kotlin/ScheduleProxyReminderPlan.kt)（独立槽位 `0x810000..0x81000f`、72h 窗口、60s 提前下限、上限 12 条）、`PluginNotice.ets` `syncScheduleProxyReminders` 与 `ScheduleTiming.PROXY`；微调「系统情景模式（全局免打扰）」引导文案。
  - **一镜到底方案 A（U3）**：新增 [OverlayOriginRect.kt](client/src/commonMain/kotlin/OverlayOriginRect.kt)，由 `PhoneApp.kt` 读取 `ExpandOrigins.originOf(AppRoute.Browser::class)` 经 `PhoneBrowser.kt` 传至 `Index.ets`，实现 `280ms`/`220ms` 窗口圆角对齐展开/收起动画与全异常路径同步复位。
  - **ArkTS 编译修复**：修复 `BackgroundTransfer.ets` 与 `Files.ets` 共 4 处 `arkts-limited-throw`（`10605087`）后，完整 ARM64 HAP 编译、打包与 `verify.py` 全部通过。
- **Stage 5（Wave 3）通用插件鸿蒙壳（`7d88f0af`）**：
  - **3A `web-ui` 验签互斥脚本注入**：新增 [PluginWebUiScript.kt](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginWebUiScript.kt)（同目标互斥 `withPluginEnabled`、纯 KMP 严格来源校验 `isWebUiTargetUrl`、受控主题 IIFE `VerifiedWebUiScript.buildInvocation`）；`PluginArchiveStore.kt` 新增 `setEnabled`/`setToolsEnabled`/`setToolEnabled` 与 fail-closed `readVerifiedWebUi`；`PluginHost.ohos.kt`（保持 `supportedApi = 0`）启用 `web-ui` 与 `webCasSites` 管理、`readSportsRunUi()` 及 `onSitesInvalidated` 回调；`PhoneApp.kt` `liveRunScreen` + `PhoneBrowser.kt` `pageScript`/`syncPageScript()` + `Index.ets` `webPageScript` 实现按来源/文档状态严格守卫的实时主题脚本推送。
  - **3B `PluginWeb` `webCasSites` 隔离 CAS 与 WebVPN 预热**：新增 [PluginCasSiteOrigins.kt](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/auth/PluginCasSiteOrigins.kt) 与 [PluginCasSessions.kt](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/auth/PluginCasSessions.kt)，扩展 `BrowserSessionHandoff.forPluginSite`、`CasClient.pluginSiteCookies`、`CampusSession`（独立 `pluginCasLock`/`pluginWebVpnLock` 无锁下网络 I/O）与 `KtorAccounts`（`preparePluginWebSession` / `pluginWebBrowserCookies` / `unregisterPluginSites`）；`PhoneApp.kt` `webPlugin` 补齐访客 WebVPN 拦截与 `BrowserSessionHandoff`，`Index.ets` 扩展 `bindSession`/`isValidSchoolCookie`（严格排除 `login.xjtu.edu.cn`、`cas.xjtu.edu.cn` 与 `TGC`，保持 `incognitoMode: true`）。**`#35 PluginWeb` 由「插件暂缓」推进至「已接待验」**。
  - **3C 纯 KMP 通用插件契约（零硬编码插件 ID）**：新增 [PluginRuntimeContract.kt](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginRuntimeContract.kt)（`CanonicalJsonNumber`、`KmpRegisteredPluginTool`、`KmpPluginUserProfile`、`PluginReaderHandoff`）与 [PluginRuntimeSeam.kt](../core/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginRuntimeSeam.kt)（`PluginUiNode`、`PluginUiPageSession`、`PluginRuntimeProvider`、`PluginReaderExtensionSeam`）；DEX 执行器仍维持排除（`supportedApi = 0`）。
- **`upstream/dev` `056eb919` 同步与 `SavedPages` 鸿蒙新壳适配（`e5dcacb3`）**：
  - **合入 PR `#1248` 及其 5 个后续修复（`9f1ef1a5` / `fb128b68` / `792f0fba` / `7f2cc50c` / `b8e3aa06`）**：保留 `LmsReminder.messageBatches(..., owner)` 必填收件账号、`CommunityWatch` 老版游标一次性平滑迁移、`withExamReminderCacheCleared` 删号清理 `CommunityWatch`、`ReminderState.seenExams`/`pendingExamKey` 去重隔离老版 `seen_schedule`、`ArchiveRegistry` `reminder_watch` 集合键声明、`BrowserDownload` `endsWith("DownloadAttachUrl")` 与 `? -> _` 文件名替换、`browserActionUrl(url, WebVpnUtil)`、`OfficialServicesDirectoryScreen` `DirectoryFavorites`/`overScrollVertical`、`SchoolCalendarImageSlot` `Log.w` 失败日志、`DegreeAgentTools`/`RoomAgentQueries` `FriendlyError.of(...)` 原因透传，以及围棋/五子棋/象棋赛后断开保留结果；同时完整保留鸿蒙 `CollectionRows` RDB 行级读写（`InboxModels`、`SelfTodo`、`CustomCourseStore`、`AgentFileSessions`、`LmsDeadlineCache`、`JsonJiaocai1ShelfStore`）、`AutoQuietPolicy.bulletinUntil`、`SettingsStore` 公共常量、`ScheduleDiff.record`、`ReminderChecks` 的 `TermReportGrades` 回调、`CampusReminderWork`、`CommunityDiagnostics.LocalCommunityDiagnostics` 与 Wave 2 小岱扩展。
  - **合入 PR `#1251`（`SavedPages`）并新增鸿蒙壳**：在 [PrivateScheduleStorage.kt](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/PrivateScheduleStorage.kt) 的 `storesCacheKey` 纳入 `page_*` 前缀键（跨重启落盘，自动纳入清除缓存 `visitCache` 与删号 `clearAccount`，不进设置存档）；在 [PhoneApp.kt](client/src/ohosMain/kotlin/PhoneApp.kt) 绑定 `SavedPagesHost.open`（带 `switchEpoch`、安全库就绪态、`DEMO_ACCOUNT_ID` 与 `ownsSession` 守卫）、传入 `RoomAgentQueries` `reasonOf` 并复用共享 `OfficialServicesQuery.ORIGIN`（无硬编码 URL）；在 [MobileNavDisplay.kt](../core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileNavDisplay.kt) `SettlingGate` 接入 `SavedPagesHost.awaitSettled`（1s 超时兜底）；将 `#1251` 的 `SavedRun`/`savedAt`/`savedPages`/`savedSubtitle`/`isRefreshing` 同步补齐到 `core` 的 [CampusSportsViewModel.kt](../core/src/commonMain/kotlin/com/xjtu/toolbox/sports/CampusSportsViewModel.kt) 与 [MobileCampusSportsScreen.kt](../core/src/commonMain/kotlin/com/xjtu/toolbox/sports/MobileCampusSportsScreen.kt)；同步合并 `SsActivityViewModel`/`CouponViewModel`/`VenueViewModel`/`NotificationViewModel` 的 `SavedPages` 与既有安全守卫。
  - **重复声明与重命名碰撞清理**：消解 6 处跨模块重复定义（`QrCamera`、`OfficialServicesQuery`、`AppRoute.isPluginManagement`、`lmsHomeSummary`、`publishGradeChange`/`GradeChangePublisher.kt`、`core` `CampusSportsViewModel`），恢复 `ServiceSearchContent.kt` 与 `GlobalSearchScreen.kt` 重命名碰撞，并修复 `AgentHost.kt` 与 `CampusGuide.kt` 两处自动合并重复项。
- **Stage 6 ARM64 包体积深度优化（`a7caa725`，远低于 `≤ 50 MB` 目标）**：
  - **导出白名单裁剪**：新增 [c_export_entry_points.txt](client/c_export_entry_points.txt) 并通过 `-Xbinary=cExportEntryPointsPath` 仅保留全部宿主 `@CName` 入口 + `androidx.compose.export.ui.arkui.*` + `org.jetbrains.compose.ohos.generated.*`，将 `_konan_function_` 导出桩从 `90,287` 降至 **`0`**、`libkn_api.h` 从 `4.68 MiB` 降至 `20,072 B`，解锁 `internalize,globaldce` 死代码消除。
  - **16 GiB 内存可控 Release-Lite 链接**：在 [build.gradle.kts](client/build.gradle.kts) `RELEASE` 启用 `smallBinary=true`、`codesizeOpt=true`、`llvmOptimizationLevel=Os`、`runtimeAssertionsMode=ignore`、`-Xllvm-lto-passes=internalize,globaldce`、`-Xoverride-konan-properties=clangOptFlags.ohos_arm64=-O1 -ffunction-sections -fdata-sections` 与 `-Xbackend-threads=1`（默认禁用高内存全局分析阶段，保留 `DZHZ_FULL_LTO=true` 开关）。
  - **无损标准 DEFLATE-9 打包**：在 [package.sh](tools/package.sh) 中将 `arm64-v8a` 默认切至 `release`（`x86_64` 维持 `debug`），并在 `release` 模式下仅对 Hvigor 原生标记为 `ZIP_DEFLATED` 的动态库重压至 RFC 1951 `compresslevel=9`，其余资源/配置条目保持 `ZIP_STORED`。
- **Stage 7 HAP Store CI 发布链路与离线 dry-run（未执行真实上架）**：
  - **官方 CLI 与编排脚本**：原样引入 [hapstore_cli.py](tools/hapstore_cli.py)（可选 CI/本地发布辅助脚本，不打入 HAP），新增 [hapstore_publish.py](tools/hapstore_publish.py)（`SHA256SUMS.sha256` 与 `verified.txt` 校验、默认 `--mode dry-run`、密钥脱敏）。
  - **工作流隔离接入**：在 [harmonyos.yml](../.github/workflows/harmonyos.yml) 新增独立 `publish-hapstore` job（默认 `publish_hapstore: false`、`hapstore_dry_run: true`）。
- **Batch A（`50c85f50`）**：修复成绩（`LoginType.JWAPP`）、图书馆（`LoginType.LIBRARY`）及「合成大西交」白屏（`loadData` + `GAME_DOCUMENT`），补齐共享接线并删除 `PhoneInsightHost.ohos.kt`。
- **Batch B（`238f42c9`）**：将 `MobileProactive`、`KtorAgentImageLoader`、`cardActionTools`、`alarmAgentTools`、`superAppGearIcon`、`PidaiHideOrb` 及 `MobileApplication` 槽位收敛至共享层，删除 `PhoneProactive.ohos.kt` 并精简 `PhoneAgent.kt` / `PhoneApp.kt`。
- **Batch C（`a5211791`）**：以方案 2B 接入 `@ohos/rive@1.0.4`（仅顶层 `'@ohos/rive'` 公开 API、通用纹理 `XComponentType.TEXTURE` 槽位 [RiveSurface.ets](host/entry/src/main/ets/pages/RiveSurface.ets) + [SurfacePidaiRig.kt](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/SurfacePidaiRig.kt)），采用方案 1 通用结构化纹理插槽策略（[check_shell.py](tests/policy/check_shell.py)，`shell-exceptions.txt` 维持 3 条），并在 [package.sh](tools/package.sh) 临时目录剔除 `@ohos/rive` HAR 附带的 93 个未用示例 `rawfile`（19.43 MB）及在 [verify.py](tools/verify.py) 新增泄漏 `.riv` 护栏。
- **Batch D（`d17fbe62`）**：
  - **系统信号 `52..55` 与窗口/音频/网络能力**：在 `Device.ets` 新增 `BarState`（`deviceBars` / `deviceLightStatusBar` 独立覆盖与销毁复位）与 `RingerModeWatcher`（信号 `52`）；在 `WindowCorners.ets` 发布刷新率（信号 `53`）与物理短边 dp（信号 `54`，API `< 23` 不触发 `windowStage`）；新增 [NetworkWatcher.ets](host/entry/src/main/ets/pages/NetworkWatcher.ets)（`@kit.NetworkKit` 300ms 合并信号 `55`）；在 `Index.ets` 移除死分支 `agentOfflineOcr`（保留 `OfflineOcr.ets` 供 `PdfFiles.ets` 复用）；扩展 `SkikoWindow.kt`、`PlatformSystemBars.skiko.kt`、`ImmersiveDialog.jvm.kt`（反转极性 `light = !lightSystemBars`）、`Haptics.skiko.kt`、`CouiPlatform.skiko.kt`、`Host.kt` 与 `PhoneApp.kt`。
  - **MIUIX 系统圆角映射**：在 [miuix.gradle.kts](miuix.gradle.kts) 固定 `NavSystemCornerRadius.skiko.kt`（`be4d6e312caf1c813bce7430f6ecf0d5499f7831ff24e81ea220f99b0c36e479`），注入 `LocalSystemCornerRadiusPx` 并接入 `getRoundedCorner()` 与 `rememberNavSystemCornerRadius()`；通过 `test_miuix_adapter.py` 直接校验。
  - **共享 UI、小岱对齐与后台执行器**：新增纯 Kotlin 12 段三次贝塞尔 `MorphingLoader.jvm.kt`、MIUIX 三滚轮 `AppDatePickerDialog.jvm.kt`、`AgentComposer` `"松手填入"` 提示、全 5 类 `HarmonyNetworkFailure.kt` 分类（含 `HarmonyNetworkFailureTest.kt`）、`PhoneAgent` `termWeek`/`loginKey`/`mfaRequests` 接线，以及共享 [KtorPidaiBackgroundRunner.kt](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/agent/KtorPidaiBackgroundRunner.kt)（最多 4 轮只读工具循环，支持 `API_CHAT`/`API_RESPONSES`/`API_ANTHROPIC`，结果同步追加至 `pidai_push`）。
  - **第三方声明与文档对齐**：与原生三端 Rive 精简口径一致更新 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)、[harmony/NOTICE/README.txt](NOTICE/README.txt)、[harmony/DEPENDENCIES.md](DEPENDENCIES.md) 与 [docs/pidai-rive.md](../docs/pidai-rive.md)。
- **Batch E（`9926a083`）**：
  - **结构瘦身（删除 17 个文件 / 3,845 行）**：自 `harmony/client/src/ohosMain/kotlin/` 删除 `PhoneApp.kt`（2,458 行）、`MorePages.kt`、`PhoneSourcesLms.kt`、`PhoneSources.kt`、`KtorDirectory.kt`、`CampusHostsLibrary.kt`、`Schedule.kt`、`HomeSources.ohos.kt`、`Match.ohos.kt` 及 8 个 `*Agent*.ohos.kt`；`Sports.ohos.kt` 精简为仅保留 `RunWindow`。
  - **分层迁移**：纯 Compose 移动助手迁入 `core/src/commonMain/kotlin/`（`MobileEmbeddedBrowser.kt`、`MobileSportsRunScreen.kt`、`MobileAuthExpiry.kt`、`MobileAgentScreen.kt`，WasmJs 安全检查通过）；Ktor LMS / 校园卡 / 匿名客户端迁入 `shared/data/`（`KtorLmsIdentity.kt`、`KtorLmsSource.kt`、`KtorCampusCard.kt`、`ktorCampusPublicClient`）；15 个平台无关 Ktor 移动壳与宿主/Agent 编排文件迁入 `data/src/ktorMain/kotlin/`（零 `com.xjtu.toolbox.harmony` / `Host.` 耦合）；鸿蒙端仅留零 `@Composable` 的 680 行薄绑定 [HarmonyMobilePlatform.kt](client/src/ohosMain/kotlin/HarmonyMobilePlatform.kt)，由 [Host.kt](client/src/ohosMain/kotlin/Host.kt) 接入。
  - **测试与基线指标**：更新 `test_shell.py`、`test_archive_backends.py`、`test_bulletin_history_wiring.py`，新增 [KtorLmsAndCardTest.kt](tests/src/jvmTest/kotlin/KtorLmsAndCardTest.kt)；离线全绿（策略 **50：49/1 跳过**、Python **53/53**、Node **401/401**、日历 **18/18**、JVM **137 套 / 883 通过**），`:client:compileKotlinOhosArm64` 零错误。ARM64 Release-Lite 基线 HAP `44,999,190 B`（`libkn.so` 压缩 `38,344,251 B` / 原始 `108,010,992 B`，`.rodata` `0xbcd7ac`、`.text` `0x39fed78`、`.data.rel.ro` `0x1116df0`，`libkn_api.h` `20,072 B`、`_konan_function_` = `0`）；本机峰值内存 `15,740.8 MiB`、Swap `7,467.7 MiB / 8 GiB`、`clang++` 单进程 `8,449.8 MiB`。

### Phase 2 ARM64 Full LTO 实测

**保留默认 Release-Lite。** 在同一 fork 的 GitHub Actions 上，Full LTO 将 HAP 缩小 779,575 B（1.72%），低于 1,000,000 B 的启用门槛。实际链接多用 15 分 27 秒。两次链接都没有命中 Gradle 任务缓存。

| 指标（大小单位 B） | Batch E 本机 | [Batch E CI](https://github.com/JimmyWang0417/dzhz/actions/runs/51922005085) | [Full LTO CI](https://github.com/JimmyWang0417/dzhz/actions/runs/51930128315) |
| --- | ---: | ---: | ---: |
| 未签名 HAP | 44,999,190 | 45,362,459 | 44,582,884 |
| 包内 `libkn.so` 压缩 / 原始 | 38,344,251 / 108,010,992 | 38,367,716 / 108,000,928 | 37,588,140 / 103,995,224 |
| `.text` | 60,812,664 | 60,813,368 | 57,829,712 |
| `.rodata` | 12,375,980 | 12,375,996 | 12,371,412 |
| `.data.rel.ro` | 17,919,472 | 17,908,720 | 17,281,976 |
| Gradle 链接调用耗时 | — | 13 分 14 秒 | 28 分 41 秒 |
| 打包脚本耗时（含准备与验证） | 约 34 分钟 | 24 分 49 秒 | 36 分 16 秒 |

- [首次实验](https://github.com/JimmyWang0417/dzhz/actions/runs/51927650820)在 `ModuleDFGBuilder` 耗尽 Kotlin/Native 子进程默认的 3 GiB Java 堆。Gradle 自身的堆配置不能控制该子进程。[打包脚本](tools/package.sh)仅在 `DZHZ_FULL_LTO=true` 的 ARM64 Release 链接调用中通过 `-Pkotlin.native.jvmArgs` 将堆上限调至 12 GiB。未设置或传 `false` 继续使用 Release-Lite。低内存机器请使用默认模式。
- 修复后在 15 GiB RAM、18 GiB Swap 的 runner 上，每 30 秒采样的内存与 Swap 使用量最高分别为 15,695 MiB 和 3,082 MiB，`oom_kill` 为 0。两份 CI 包都通过 `verify.py`，仅包含预期的两个 `.riv`。Batch E CI 的段大小取自包内 ELF，验证脚本在打包时已对照链接产物核验三段内容。Full LTO 的未剥离 ELF 和包内 ELF 三段大小一致。
- Full LTO 实验提交 `7a53da023` 的 `libkn_api.h` 为 20,072 B，`_konan_function_` 为 0。20 个 `@CName` 入口在头文件和包内动态符号表中均完整。HAP SHA-256 为 `15a5c10648f9e017754d11b488c7d8423367cf118a94cc7c3d65441d62f106ee`，`build_id` 为 `ced4f8ff88776b8ad8d1fd9d9ac05e2ab4723494`。未做真机运行验证。
- [打包回归](tests/test_phone_package.py)覆盖显式开启、默认模式、显式关闭、调试包和模拟器。仅显式开启的 ARM64 Release 链接接收 12 GiB 堆参数。

### Phase 3 ARM64 HAP 无损重压缩

以 [`4296f0388` 的 CI 产物](https://github.com/JimmyWang0417/dzhz/actions/runs/51934846751)为输入，在 Linux 构建机使用 libdeflate 1.23 对同一未签名 HAP 的副本进行对照。保持 Release-Lite、原生代码和资源内容不变。

| 打包选项 | HAP 大小（B） | 相对 zlib 9 减少（B） | 改变 ZIP 存储方式的条目 |
| --- | ---: | ---: | ---: |
| zlib 9 回退 | 45,362,458 | 0 | 0 |
| 默认自动选择，构建机有 libdeflate | 43,578,782 | 1,783,676（3.93%） | 0 |
| 另启用资源压缩 | 42,449,851 | 2,912,607（6.42%） | 54 |

- [打包参数和回退方式](README.md#release-hap-无损压缩)。默认模式下 `libkn.so` 压缩后从 38,367,716 B 降到 36,668,953 B，原始大小仍为 108,000,928 B。zlib 回退包与输入包逐字节相同。
- 三份包均通过 `verify.py` 和鸿蒙 SDK 的 `app_unpacking_tool.jar` 解包检查。107 个文件解压后逐一比对，内容全部一致。
- **待真机验证**。额外资源压缩默认关闭。实验包仅将 2 个 Rive 文件、20 个 KaTeX 字体、20 个声明文件、3 个离线内容文件和 9 个学期报告文件从存储改为 DEFLATE，游戏、图片、Ark 字节码与清单保持原存储方式。

### 后续待办与暂缓项

- **Stage 1–7 与 Batch A–E 开发及离线验证已全部完成**；本轮仅鸿蒙端适配，未执行真实 HAP Store 上架，也未启用 ArkGuard。
- **待条件具备后推进**：真机与真实校园服务验收；配置 `HAPSTORE_API_KEY` 与 `HAPSTORE_APP_ID` 后按需手动触发 HAP Store 真实发布。
- **继续暂缓**：动态 DEX 执行器（`supportedApi = 0`）、应用市场正式更新渠道、独立 ArkUI 转场/金标联盟、`PhoneBrowser.kt` UI 壳改写（PR6；`PhoneApp.kt` 已在 Batch E 删除）。


## 历史快照：2026-12-21 上游增量与验收边界

以下为 2026-12-21 历史快照（当时口径为 4 / 34 / 18 / 2），保留作演进证据；最新口径见上方[当前总览](#当前总览与推进路线2026-12-26)与[离线路由审计](OFFLINE_ROUTE_AUDIT.md#58-条路由)。

| 范围 | 代码与离线证据 | 仍需验证或处理 |
| --- | --- | --- |
| Fitness | 对照 [#1088](https://github.com/xjtu-dzhz/dzhz/pull/1088) 合入 dev 的 `2f85cd6cd0`。[共享检测器](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/sports/RunSignals.kt)先在前台观察待跑，再要求两个递增的正计时样本。路由、单次点击和倒计时均不够。仅指定来源使用网页定位，脚本只读取开跑状态和计时。 | [已有模拟器对照](tests/device/run/README.md)隐藏期间网页定位回调为零。尚需验证学校页面真实开始、暂停、结束和锁屏里程，不能承诺后台连续。 |
| Tips | 对照 [#1098](https://github.com/xjtu-dzhz/dzhz/pull/1098) 的 `fd51ab9af5`。[历史通知](../feature/home/src/commonMain/kotlin/com/xjtu/toolbox/bulletin/BulletinHistory.kt)允许离线查看已关闭和过期通知，过滤撤回、未来、版本不符、投票和合成更新项。阅读不重置首页关闭或重要通知确认状态。 | 设备复核离线重开、版本变化和跳转返回。 |
| Settings 与 NoticeDetail | [共享版本和公告判断](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/bulletin/MobileUpdates.kt)绑定同一实例。[系统映射](host/entry/src/main/ets/pages/MarketUpdates.ets)只查询当前应用和调起其更新面板，不接收包名或下载链接。离线覆盖未配置、无更新、可更新、强更、失败及取消。 | 当前未签名包没有有效发布渠道，默认不查市场、不推送 APK、不强更。签名和商店发布继续暂缓。 |

### 2026-12-21 学堂消息精确落点

- 思源提醒沿用上游 `ReminderRules.lmsMessageRoute`。单条课程活动或公告尽量打开对应课程、活动或公告详情，多条或缺少可信编号时打开学堂消息页。公开 `xjtu://lms` 仍只打开学堂首页。
- 鸿蒙系统通知不携带课程、公告或收纳内容。共享 `LmsNoticeHandoff` 为当前账号保存短期一次性引用，引用失效、过期、切号或格式异常时回退消息页。按组发布时系统通知 ID 继续稳定，点击 WantAgent 的请求码按引用区分，避免旧点击打开新一轮目标。
- 只有学堂页面实际解析并落到目标后，鸿蒙才按引用中的收纳 ID 标记已读。登录失败、页面取消、切号、查询失败或回退首页不会确认收纳。交接写入失败不应发布带精确落点的系统通知。
- 定向验证：`LmsNoticeHandoffTest` 3 项、`LmsMessageRouteTest` 3 项，以及学堂消息与提醒回归通过。系统 WantAgent 在同组替换、冷启动和真实账号上的行为仍需设备验证。

本轮离线复核补了三条边界：交接引用存储失败时单条通知回退到普通收纳入口，不中断同批发布；同一学堂消息路由已完成解析后再次点击通知，可按当前账号直接确认新收纳回执，不依赖重复导航；离开路由或切号会清除已解析标记。修正了回执测试的 nullable 比较。`CampusReminderWorkTest` 18 项、`LmsNoticeHandoffTest` 3 项和 `LmsNoticeAckStateTest` 1 项通过。上述为 JVM 合成回归，WantAgent 的冷启动、同组替换及系统实际投递仍待模拟器验收。

### 2026-12-21 #1098 历史通知及通用更新接线复核

- 鸿蒙已通过共享 `MobileCampusPage` → `TipsScreen` 接入 `announcements.history`，复用 `BulletinHistorySource`、`BulletinStore` 和共享 `TipsUi`。离线历史按上游过滤未来、版本不符、投票、合成更新及明确撤回项目，正常缺项仍可回看；打开历史不重置首页关闭或强提醒确认状态。接线由 `harmony/tests/policy/test_bulletin_history_wiring.py` 静态回归保护，不另建平台历史页。
- 设置页和公告详情使用同一个 `MobileUpdates` 实例。鸿蒙 `phoneUpdates` 只在正式 AppGallery 渠道开关启用时映射到本机市场查询及系统更新面板。未配置正式渠道时结果为不可用，不请求市场、不推送 APK、不展示无法兑现的强制更新。测试夹具只用于测试，正式上架仍暂缓。

### 2026-12-21 增量复核

- **Android #1088 已合并**，此前“等待 PR 合并”的历史记录不再是当前阻塞。常规鸿蒙包已复用 `RunSignals.kt` 的精确来源和页面检查，并连接通用 `WebLocationLease`，没有 `DZHZ_WEB_LOCATION_TRIAL` 构建门槛。只有前台观察到空闲状态后，连续两个正计时样本递增，才请求定位长时任务；暂停/结束信号、无效采样、页面离开、账号变化、授权丢失、超时或取消会释放。桥接不传坐标给原生检测器。`RunSignals.kt` 当前只读取学校 H5 的 `vm.isStart` 与 `vm.runTime`，没有使用离线信号夹具里的 `startConfirmed/ended`。因此模拟通过不证明学校 H5 实际信号可靠，也不证明锁屏里程连续。
- **#1098 历史通知**已确认经共享 `MobileCampusPage`、`TipsScreen`、`TipsUi`、`BulletinHistorySource` 和 `BulletinStore` 接入。共享历史规则过滤未来、版本不符、投票、合成更新和明确撤回项目，保留普通已关闭/过期项目。`BulletinStoreJvmTest` 覆盖关闭、已读确认、撤回和版本变化；`MobileBulletinsTest` 覆盖详情解析、收纳确认和版本策略。离线重新进入及实际已读写回仍需目标系统验收。
- **更新接线**：`PhoneApp` 把同一个 `MobileUpdates` 传给首页公告与 `MobileBulletinDetail`，`MarketUpdates.ets` 仅查询调用方应用并打开系统更新面板，不接收任意包名或下载 URL。未打开正式渠道时状态是 `Unavailable`，不发起市场请求。合成回归覆盖无渠道、当前版本、普通/强制更新和失败回退。签名、发布渠道与系统真实更新面板尚未验收，仍属暂缓发布能力，不计为缺失公告业务规则。
- **当前构建与定向回归**：先强制重跑 `:client:portableSources`，再执行 `:client:compileKotlinOhosArm64`，两步均成功。历史编译错误来自过期生成目录，不是当前 Kotlin 源码错误。`feature:home:jvmTest` 与 `BulletinStoreJvmTest`、`data:MobileBulletinsTest`、`shared:model:MobileUpdatesTest` 的离线定向 Gradle 回归通过。此处仅有编译和 JVM 结果，没有为本轮改动重链 HAP，也没有新增模拟器或真机结果。
- **计数澄清**：58 条路由仍按源码分类为完整 4、等效替代 34、部分 18、未实现 2、另列未验 0。五条插件相关路由中三条落在“部分”、两条为“未实现”。排除五条后为 4、34、15、0。此前“14 条非插件优先项”是历史工作清单，不是全部非插件路由差异总数，也不是 17 条部分路由已完成三条或新的完成率；当前逐项差异以[15 条清单](OFFLINE_ROUTE_AUDIT.md)为准。

### 2026-12-21 乐跑后台定位模拟器复核

- **历史构建决策，已由当前源码复核取代**：用户要求开始前不持有后台定位，开跑后允许锁屏和切应用期间定位，结束立即停止。当时以 `DZHZ_WEB_LOCATION_TRIAL=true` 隔离构建验证。该参数已从当前构建接线移除，当前常规包直接通过共享开跑检测器调用通用定位租期；下列模拟器记录仍是当时的测试证据，不能代表当前 H5 或系统行为已通过。
- 当时获准的隔离测试仅用于验证开跑后的锁屏和切应用行为，不是应用内设置。当前行为已接入常规包，但学校 H5 开跑、暂停、结束字段和真实里程仍未核实。
- 本轮从当前工作树完成 ARM64 Kotlin/Native 链接、ArkTS 编译、HAP 组装和包校验。隔离产物已移至 [`build/artifacts/isolated-trials/run-location/`](build/artifacts/isolated-trials/run-location/)，大小 184,177,142 字节，SHA-256 `c2fe87ccefd0f0cf09b3dd96ed32e4f3313fc53eee893da513e274b65a61bb1a`。这不是默认或发布包。
- 另构建并安装了仅含本地合成网页的 ArkTS 探针，复用生产 `WebLocationLease`。API 26.0.1 x86_64 模拟器接受通知及前台定位权限请求，但系统位置服务报告 `enabled=false`，应用页的测试记录为 `0,0 enabled=false`。系统快速设置项未能开启位置服务，未形成定位回调，也未取得锁屏或切应用定位结果。测试没有访问学校网页、校园账号或记录位置坐标。
- 本机目前没有 ARM64 Harmony 模拟器镜像。x86_64 探针不加载 Kotlin/Native 业务库，只能用于 ArkTS 平台桥验证；不能安装 ARM64 HAP，也不能验证学校 H5 的开跑/暂停/结束语义。此前空白模拟器关于隐藏页的结果仅表明原生位置回调可能继续而网页回调停止，不能据此保证学校里程连续。探针已从模拟器卸载并关闭本轮启动的模拟器。
- 用户澄清允许在测试构建中验证锁屏和切应用定位，目标仍是 APK 行为，产品不增加手动试验开关。重启现有 API 26.0.1 x86_64 模拟器后，`Emulator -gps -city Beijing` 能注入模拟场景，但探针 `geoLocationManager.isLocationEnabled()` 持续返回 `false`。从系统快捷面板点击定位开关并重新进入探针，仍为 `enabled=false`，没有任何定位回调。隔离探针显式启动 `MODE_LOCATION` 任务后，切桌面 8 秒再回读得到一条 location 任务且 `suspendState=0`；熄屏 8 秒后任务仍在，但 `suspendState=1`，探针原生回调仍为 0。手动停止后任务列表为空。此次因此实测了任务登记、桌面存续、熄屏挂起标记和清理，没有验证后台定位持续性。阻塞来自模拟器系统定位服务未开启并在熄屏时挂起任务，不是用户权限未批准；未连接学校 H5、使用账号或读取坐标。测试探针未向业务包注入代码。
- `node --test harmony/tests/device/run/signal.test.mjs harmony/tests/device/run/leave.test.mjs harmony/tests/device/run/tick.test.mjs` 通过 30 项；`node --test harmony/tests/bridge/bridge.test.mjs` 通过 111 项。上述是离线合成测试。正式功能仍须在可用定位服务的兼容模拟器或设备上，使用合成网页先验开跑前无后台保持、开跑后锁屏/切应用、结束释放；学校真实里程需另行实跑验证。
- 离线回归通过 `:shared:model:jvmTest` 的 `MobileUpdatesTest`、`:feature:home:jvmTest` 的 `BulletinStoreJvmTest`、`:data:jvmTest` 的 `MobileBulletinsTest`。这些 JVM 测试验证共享历史、关闭与确认状态、撤回及版本变化、无渠道和更新失败回退；未据此宣称系统市场、冷启动历史或设备 UI 已验收。模拟器/设备仍需核验历史离线重开、返回、已读保存，以及市场系统回执。

### 2026-12-21 小岱校园工具与网页会话差异复核

- **小岱课表、考试、成绩工具**　鸿蒙宿主已把查询绑定到当前账号会话。共享 `ReviewedAcademicTools` 在每次工具结果发给模型前显示并等待用户确认；后续模型轮次若要再次发送既有查询结果，也会重新确认。合成回归验证拒绝时不发送结果、批准时只发送已展示内容，定向 `:feature:agent:jvmTest --tests com.xjtu.toolbox.agent.ReviewedAcademicToolsTest` 通过。未改生产接线。校方真实响应和鸿蒙设备行为仍待验收。
- **历史通知与更新**　独立复核未发现共享逻辑缺口。历史页通过共享归档离线显示已关闭或过期且未撤回的适用公告，不重置首页关闭或重要通知确认状态；无更新渠道时不查询市场、不推送安装包、不触发无法兑现的强制更新。`MobileUpdatesTest`、`BulletinStoreJvmTest`、`MobileBulletinsTest` 定向 JVM 回归通过。系统市场回执、历史冷启动和页面交互仍待模拟器或设备验收。
- **浏览器 Cookie**　官方服务点击、证明材料、团报和场馆订单均显式使用各自的共享会话范围，并绑定精确目标、账号代次及单次消费；失败时回退网页登录。官方目录点击使用 `DIRECTORY_TAP`，仅在用户点击后执行会话预热并向目标或实际签发域安装合规 Cookie。普通网页未达到 Android WebView 的完整站点 Cookie 同步行为，不把这项差异扩展成任意 Cookie 导出。离线规则已测，校方真实认证、重定向后的接受情况和关闭清理仍待设备与真实服务验收。
- **模型密钥删号清理**　`PhoneAccounts` 的账号删除回调现清除该账号的 `SecureAgentConfig` 安全库分区，不影响其他账号，也不写普通存储。`SecureAgentConfigTest` 的双账号删除契约测试通过；完整整包及原生 AssetStore 删除回执仍待系统验收。本轮没有启动模拟器。

### 2026-12-21 当前源码 ARM64 整包回归

- `harmony/tools/package.sh arm64-v8a` 从当前工作树完成 Kotlin/Native 链接、ArkTS 编译、HAP 组装与包校验。未签名 HAP 位于 `build/artifacts/arm64-v8a/dzhz-arm64-v8a-unsigned.hap`，大小 **184,176,902 字节**，SHA-256 为 `e720ab4d51741f8faff98f613636fc7fe14a7ff8e5b34fa6b0fbb3f2c2118edf`。未签名、未上架。
- 当前离线脚本通过 Python 策略 **42 项（跳过 1 项）**、附加 Python 回归 **42 项**、宿主桥接 **325 项**和日历模拟 **18 项**。随后使用 `./gradlew -p harmony/tests jvmTest --offline --rerun-tasks --max-workers=2` 强制重跑，JVM 测试 **743 项通过，0 失败**。
- 在线模拟器为 API 26 `x86_64`，与本次 ARM64 HAP 架构不兼容，因此没有安装或启动完整应用。此前隔离通知探针在该环境中得到代理提醒拒绝码 `1700002`；这只证明该模拟器当前未获系统代理提醒登记能力，不证明真机权益，也不代表通知权限被拒绝。真实通知定时投递、冷启动和撤销仍需系统实际回读与真机复核。
- 本轮没有真实校园账号或校方服务验收。桥接和日历结果为本地合成输入，未把模拟结果计作路由或系统功能已完成。

### 2026-12-21 本轮离线修复

- 静态证明网页拒绝首次主文档重定向时，宿主此前可能等不到 `PageEnd`，页面一直停留加载状态。现在只对有 `downloadOrigin` 的受限公开页、首次文档请求和主框架重定向发送无 URL 的失败事件，使用共享浏览器错误页和原入口操作。普通页面与后续主动跳转沿用现有策略。网页附件确认后撤销精确匹配的待加载标记，并按导航代数拒绝迟到回执。`bridge.test.mjs` 与 `web-downloads.test.mjs` 共 125 项通过。
- 学堂消息提醒在完成用户信息查询后复核消息提醒自己的开关代数，再决定是否发送通知列表 GET。作业提醒可继续独立执行。学堂消息 API 与校园提醒定向 JVM 共 27 项通过，宿主桥接全量 323 项通过。
- 首页首屏已通过共享 `home_stats_snapshot` 按账号持久化完整摘要，读取时校验账号会话并在空值或过期时回退课表与现有局部缓存。`:core:jvmTest --tests com.xjtu.toolbox.home.HomeSessionPreviewTest` 6 项通过，未启动模拟器；切网、会话续期和真实账号冷启动仍待设备/真实服务验收。

当前常规包通过[网页定位长时任务](host/entry/src/main/ets/pages/WebLocationLease.ets)映射已批准的系统能力，不设试验开关。精确与大致位置、通知均可用且共享层确认前台开跑后才申请；只对当前学校跑步页的来源生效。结束/暂停、离页、失效、切号、授权丢失、超时或满三小时释放，且只停止自己登记的任务。离线共享/JVM/Node 检查已通过，尚未验证学校 H5 字段语义、后台网页实际收到定位、真实里程连续性，以及与后台下载并存的系统行为。正式渠道配置就绪后才可设置 `DZHZ_APPGALLERY_CHANNEL=true`，系统缺能力或缺版本字段时不触发升级。

### 12 月 21 日思源课堂、学习统计、学习记录与历史通知撤回

- 对照 dev [#1101](https://github.com/xjtu-dzhz/dzhz/pull/1101) 的 `808ad5c1d`，Android 与鸿蒙共用[课堂区块](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsClassroomSection.kt)、[学习统计区块](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsStudyStatsSection.kt)及请求解析。课堂可读取签到状态、个人记录及互动，学习统计保留校方原单位，两个区块的查询可单独重试。鸿蒙沿用当前账号会话与网页登录代数；本人编号变化、身份失效或切号时中止。新增六个只读路径均来自[共享请求目录](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsPath.kt)，不接签到或作答写入。
- 两端也共用[学习记录页面](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsLearningRecordsView.kt)与[只读请求](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsLearningRecordsApi.kt)，包括最近访问课程、课件小测、本人提交和未看片段。各区块按需请求，无新增权限或提交操作。
- 三端共用撤回判断。明确撤回后只保留 ID 标记，旧详情路由、后续空响应和重启均不能恢复正文。公告源普通缺项仍可离线回看。历史通知存储及页面 38 项，思源网页 7 项定向 JVM 通过。
- 本轮鸿蒙整套离线回归通过，JVM 736 项、宿主桥接 323 项、日历模拟 18 项、策略检查 41 项（另跳过 1 项）、额外 Python 42 项。课堂、学习统计和学习记录共有 17 项合成用例，计入 JVM 总数。
- 思源路由仍部分实现。待补课程工具和消息／公告精确落点。思源原生会话与网页会话分离，网页仍可手动登录。校方真实响应和设备上的异步行为仍待验收。

### 12 月 21 日专区详情、外观偏好与本轮验证

- [官方服务离线索引](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/officialservices/OfficialServiceIndex.kt)修复同账号同会话重开专区时，子服务的说明与联系方式被截断的问题。只有本地索引与当前会话快照匹配才使用内存详情。不会恢复网页地址和图标。切号、重启或清缓存后仍使用持久索引的脱敏显示字段。
- [外观存档](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/AppearanceImport.kt)新增首页卡片圆角、液态折射、背景模糊与不透明度的往返。两端使用现有设置键和范围。导入只补未设置项，预览后若被本机编辑则停止。图片、卡片布局和账号均不进入此外观文件。完整应用备份与镜像恢复仍未对齐。
- 上游 [#1098](https://github.com/xjtu-dzhz/dzhz/pull/1098) 的历史通知保留本机曾适用的公告，包括已关闭、已确认及已过期的条目。升级后仍可回看旧正文。撤回依赖明确的服务端标记，普通缺项会保留旧快照。历史通知与系统更新渠道独立，历史快照本身无法触发安装。
- 离线结果按套件单列。鸿蒙 JVM 719 项、宿主桥接 323 项、日历模拟 18 项、乐跑模拟 30 项通过。策略套件执行 41 项且跳过 1 项，额外 Python 检查 42 项通过。专区详情 24 项和外观存档 31 项为定向 JVM 回归。模拟器之前仅证明熄屏后原生定位继续回调，网页自身回调仍为零。实际跑步、后台持续性、设备和双机验收另计。

### 12 月 21 日外观偏好往返与网页附件命名

- 设置中的「导出偏好与场馆收藏」会从现有偏好中提取受支持的显示选项。共享[导入计划](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/StoreArchive.kt)将[可选外观条目](../docs/archive-format.md#optionalappearancejson)限定为补缺，避免旧版镜像导入删除协议确认或网络模式。未开放全量镜像、凭据导入或图片导出。
- [网页下载](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserDownload.kt)共用最终响应类型补名，保留明确的文档格式，未扩大允许的请求来源、重定向或凭据范围。校方证明的实际签发与保存仍待验证。
- 以 `d6bfb218` 的 ArchiveSource 和 ArchivePaths 核对旧版枚举规则。Android JVM 测试覆盖合并、镜像、同名冲突和预览期间编辑，鸿蒙选择性解压测试覆盖新旧路径。主工程 17 模块 717 项定向测试、鸿蒙 JVM 719 项、桥接 320 项、策略 41 项及乐跑模拟 30 项通过。未签名 ARM64 HAP 共 183,725,755 字节，SHA-256 为 `59e4be0634ee7f8bad278b401440839d86e2a95c419826dbcd0ba890a236b0e0`。已核对四个动态库架构、Kotlin 主库代码及只读数据段。本轮未连接设备，未用旧版 APK 实机导入。

### 12 月 21 日官方服务电话、头卡配色与成绩查询

- [官方服务联系方式](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/officialservices/OfficialServiceContact.kt)在离线保存和预填时共用西安固话识别。括号区号、分组号码、换行分隔的号码可用。混有移动电话或网址时不写入离线联系方式，拨号只预填第一个号码。
- [外观导入](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/AppearanceImport.kt)区分头卡自选配色和自定义图片。校验色值及本机已有设置，提交前重新核查冲突，不导入图片。
- [小岱成绩查询](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/ReviewedAcademicTools.kt)普通失败时只回退当前账号会话内相同学期条件的上次结果，标明时间，逐次确认。取消、身份失效或切号时不回退，空结果会清除旧值。
- 学期参数只有省略时才默认查询全部。两学期合成数据验证了空白、数字、布尔和复合类型在取数前被拒绝，单学期结果和回退不含其他学期。
- 主工程 17 模块 713 项定向测试、鸿蒙 JVM 716 项、桥接 320 项、策略 41 项和乐跑模拟 30 项通过。未签名 ARM64 HAP 共 183,688,251 字节，SHA-256 为 `45caf893309789633cc5f368e7989d7260301fc0236be42efe10367f53c2c3c6`。已核对包内四个 ARM64 动态库及 Kotlin 主库代码和只读数据段。未在设备上验证拨号预填、导入预览及真实成绩请求。

### 12 月 21 日思源网页返回、考勤恢复与学籍缓存

- 思源[活动详情](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsActivityDetail.kt)在页面隐藏时取消本轮加载，返回后重新请求。共享层按页面、账号和会话代数拒绝迟到结果，学期总结的提交记录显式使用请求发起账号。作业网页仍可能要求登录，未扩展凭据交接范围。
- 首页[考勤恢复](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeAcademicPreview.kt)可读取全量扫描后的增量更正，仍以同周完整扫描时间计算失效点。没有新增成绩明细落盘。
- 小岱[公开学籍查询](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/PublicStudentInfoQuery.kt)仅在个人资料缓存缺失时查当前账号的公开学籍缓存，限原七个字段，仍须逐次确认。此路径不联网补查。
- 预热期间返回课程列表，即使随后重开相同作业，旧请求也不能跳转。主工程 17 模块定向测试 707 项、鸿蒙 JVM 716 项、桥接 320 项、策略 41 项及乐跑模拟 30 项通过。未签名 ARM64 HAP 为 183,670,363 字节，SHA-256 为 `486a57268046cdbbb7624710dad36f2c5412ea9f1321db6c9dc6ec2f975d8306`。包内四个动态库均为 ARM64，Kotlin 主库代码段和只读数据段与链接产物一致。本次未连接设备，网页返回、切号和缓存恢复仍需运行验收。

### 12 月 21 日网页附件与证明材料关闭

- [网页下载](host/entry/src/main/ets/pages/WebDownloads.ets)按完成响应传递文件类型，去除参数。异常类型回退通用二进制，HTML 错误页继续拒绝。[文件历史](client/src/ohosMain/kotlin/WebStage.ohos.kt)按账号写入，重新打开时使用原有预览接口。未重发下载请求。
- 同源公开证明页可请求关闭，旧页面、隐藏页面或不允许的来源无效。文件选择、传输和系统另存期间忽略网页自动关闭，保留用户返回和切号取消。未改变网页登录、定位或文件选择授权范围。
- [API 26 隔离模拟器](tests/device/browser/README.md#api-26-下载类型和关窗回调)对普通链接和新窗口链接各请求一次，临时文件内容核对通过，类型分别为 PDF、纯文本，点击关闭触发一次回调。仅本地合成数据。真实签发、跨域下载、系统保存及从历史打开仍待验，证明材料和浏览器保持部分实现。
- 本轮 17 模块 702 项定向测试、鸿蒙 JVM 716 项、桥接 320 项、策略 41 项和乐跑模拟 30 项通过。未签名 ARM64 HAP 共 183,648,379 字节，SHA-256 为 `cba350512c7fae70ff4f757a7e13a41414dd1537d3deb64ead990044225aaa17`。已核对生成头文件、下载和关窗两项原生符号的导入导出、包内四个动态库架构及 Kotlin 主库代码和只读数据段。
- 思源普通附件沿用现有记录查询，补测失效重试、大小变化和切号。回放任务仍由原队列处理。

### 12 月 21 日偏好归档、考勤提醒与官方入口

- [设置导入](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/AppearanceImport.kt)识别启用中的自定义主题色，保留旧版单色回退。颜色来源冲突、取值无效或本机已选配色时跳过整组。预览期间本机发生修改则重新预览。
- [偏好存档](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/PortablePreferences.kt)复用原场馆收藏集合，导入前显示数量，已清空的本机集合不会被覆盖。导出只收录完整的已知存储，防止旧客户端镜像恢复时删除同一存储的其他字段。Android 合并与镜像两种模式均已用鸿蒙生成的场馆 ZIP 做定向回归。完整应用镜像仍未开放。
- [考勤提醒](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeAcademicPreview.kt)缺少完整统计时，从同账号收纳显示有效的本周未读提示。跨周、过期或统计恢复即撤下。仅显示提示与日期，不从消息推算出勤率。
- [官方服务](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/officialservices/OfficialServiceIndex.kt)重启后可回看上次入口为微信小程序或明文网页的提示。新增字段只保存提示类别。打开操作仍须联网获取并核验唯一匹配的最新目标。
- 目录与内置浏览器共用[微信小程序域名判断](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/browser/MiniProgramHost.kt)。[目录测试](../feature/campus/src/jvmTest/kotlin/com/xjtu/toolbox/officialservices/OfficialServicesQueryTest.kt)和[浏览器测试](../feature/webvpn/src/commonTest/kotlin/com/xjtu/toolbox/browser/BrowserDestinationTest.kt)覆盖大小写、相似域名和查询参数。
- 本轮通过 17 个模块 689 项定向测试、鸿蒙 JVM 715 项、桥接模拟 317 项、策略 41 项、乐跑模拟 30 项及 ARM64 Kotlin 编译。定向测试包含 [主题及场馆收藏](../feature/settings/src/commonTest/kotlin/com/xjtu/toolbox/archive/AppearanceImportTest.kt)、[考勤回退](../core/src/commonTest/kotlin/com/xjtu/toolbox/home/HomeAcademicPreviewTest.kt)和[官方入口刷新](../feature/campus/src/jvmTest/kotlin/com/xjtu/toolbox/officialservices/OfficialServicesDirectoryViewModelTest.kt)。
- 未签名 ARM64 HAP 共 183,623,784 字节，SHA-256 为 `3e439117e3fedead19559c8143f2655b7782b58ef31759bdce4804811ca1e2b5`。已核对包内四个 ARM64 动态库及主库代码和只读数据段，未安装到设备。
- 三条路由仍按部分实现统计。设备待验包括文件选择器往返、主题重建、收藏同步显示、考勤提醒已读或切号、目录断网重开及恢复联网后访问。

### 12 月 21 日小岱课表与首页成绩提醒

- [共享日程格式](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/SystemCalendarNote.kt)沿用 Android 的去重和日期规则。鸿蒙通过现有日历接口读取授权范围，工具不申请权限。日历分享默认关闭。开启后只处理单天和单周，发送前检查账号、设置版本、授权范围与前台会话。离开前台后旧预览失效，即使回来时权限相同。
- [首页冷启动](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeAcademicPreview.kt)只从当前账号已有收纳恢复未读成绩提示，不解析消息正文，不增加成绩明细持久化。空收纳也监听首条变化，同毫秒同标题取后到记录。查询失败保留有效提示，成功返回空结果可清除。
- 17 个模块 678 项定向测试、鸿蒙 JVM 715 项、桥接模拟 317 项、策略检查 41 项和乐跑模拟 30 项通过。ARM64 Kotlin 编译通过。[日程格式](../feature/agent/src/commonTest/kotlin/com/xjtu/toolbox/agent/SystemCalendarNoteTest.kt)、[确认前后撤权](../feature/agent/src/jvmTest/kotlin/com/xjtu/toolbox/agent/ReviewedAcademicToolsTest.kt)和[首页提醒](../core/src/commonTest/kotlin/com/xjtu/toolbox/home/HomeAcademicPreviewTest.kt)都有离线回归。
- 本轮未签名 ARM64 HAP 共 183,589,328 字节，SHA-256 为 `9b28e6d4174bd256f618c5e3d7242fceb78229eec2b44e7b203fdabae804c7eb`。包内四个动态库均为 ARM64，主库代码和只读数据段与本次链接产物一致。未安装到设备。
- 两条路由保持部分实现。设备待验时使用合成日程和测试模型。预览后退后台再回来，确认旧预览不能发送。重新查询并确认后，核对模型只收到标题、时间和地点，不含日历名或事件 ID。冷启动后核对首条成绩提醒、同一时刻连续提醒、已读后刷新和切换账号。

### 12 月 21 日网页另存、下载提示和异常清理

- [共享下载规则](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserDownload.kt)检查建议名、响应头、路径和备用名。不把含网址、验证码或票据参数的候选名直接放入提示和历史。响应头中引号内的分号不再切断文件名。Android 在发出请求前按实际路径或附件类型及验证码判断一次性链接，鸿蒙继续接收 ArkWeb 的原始响应。
- [公开证明页](host/entry/src/main/ets/pages/Index.ets)接受原 HTTPS 主机名大小写差异和显式 443 端口。不开放子域、其他端口、文件上传或校园登录凭证。跨站下载仍可从原入口转系统浏览器。
- [ArkWeb 下载](host/entry/src/main/ets/pages/WebDownloads.ets)收到缺少任务编号的终态回调时，按原对象、私有暂存路径或原句柄已撤销或中断的状态判断能否清理，不接受无编号文件。若系统无法提供任何归属依据且原句柄未确认停止，会保留活动文件直到有效回调或页面退出，防止误删另一任务。
- 本轮主工程 17 模块 662 项定向测试、鸿蒙 JVM 715 项、317 项桥接、41 项策略和 30 项乐跑模拟通过。桥接使用模拟对象。此前[独立测试页](tests/device/browser/README.md)的模拟器结果不覆盖本次异常回调。
- 包含首页校历、设置归档、离线目录和本次下载修复的未签名 ARM64 HAP 共 183,508,712 字节，SHA-256 为 `8aba5892cfe81ee564382fa779fe74cb80ef31418ea35aa1e68869e2327b8595`。已核对包内四个 ARM64 动态库、下载来源字段和原生代码段一致性。未在设备上安装。

### 12 月 21 日首页校历、偏好导入与官方服务离线目录

- [首页](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/MobileDashboard.kt)首屏复用当前账号的假期表，校历活动到达后优先显示活动。头卡区分未同步课表和已同步空课表。未同步时保留已知自建日程、系统日历和周次，不误报课程已经结束，也不推算空堂。
- [偏好导入](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/AppearanceImport.kt)可从标准归档预览并补入课表考勤角标、宿主支持的频道角标、头卡形状及默认、浅色和深色底色。保留本机已有配色及预览期间的修改。未改变镜像恢复或整份备份范围。
- [官方服务索引](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/officialservices/OfficialServiceIndex.kt)读写时分别检查分类、服务名和部门。含网址、查询参数或不支持字符的标签只影响相应条目，空专区不会变成可点击的服务。支持带电话说明、区号括号和分隔符的西安固话。在线列表照常显示，离线无法直接取用旧地址。
- 主工程 17 模块 659 项定向测试和鸿蒙 JVM 713 项通过，鸿蒙 ARM64 Kotlin 编译通过。覆盖已同步空表、缺课表时的自建日程、异常目录标签、同名专区、配色回退和导入时并发修改。本批已包含在上方网页另存更新包。

### 12 月 21 日教室数据源、思源直播和首页通知

- 此前空教室只接公开课表，列为等效替代时漏查了实时和直查两个来源。本轮补入[智慧教室实时查询](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/emptyroom/LiveRoomQuery.kt)和[教务直查](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/emptyroom/DirectRoomQuery.kt)，两端复用请求、解析和逐节合并，平台未增加权限。页面的来源选择和研究生限制仍由共享页面决定。访客只用公开课表。
- [智慧教室会话](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/auth/CampusSession.kt)复用课表登录，仅允许三个固定校区的实时 GET，不跟随跳转。小岱静默查询与页面共用本次账号的实时快照，首次取数、手动刷新和过期重取分别处理，发送给模型前仍需确认。首页和小岱不调用教务身份切换。
- [直查教务](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/emptyroom/DirectSessionRooms.kt)由空教室页请求，包括综合模式下公开课表不可用时的补查。与 Android 一样，如教务当前角色不是学生且提供学生角色，查询前会切换到学生。按楼先取全楼清单再查 11 个节次，失败或切号不缓存半份结果。鸿蒙只保留当前账号会话的缓存，未实现 Android 的跨进程旧数据回看。
- 首页本地教务通知可在课表和书架加载前显示前四条链接。思源直播在单机位和地址重复时不重复拉流，双机位优先屏幕，保留上游 HLS 类型和请求头。真实课室查询、身份切换、离线恢复及多路播放待验。
- 综合模式按楼直查时，换楼会清除旧楼结果并重查。公开课表可用时保留本地筛选，旧缓存显示实际日期。研究生账号不直查。仅页面直查可能按 Android 规则切换教务学生角色，首页和小岱不触发该操作。
- 本轮整包包含上轮官方服务、加餐券和下载修复。主工程 17 模块 630 项定向测试、鸿蒙 JVM 713 项、315 项桥接、41 项策略和 30 项乐跑模拟通过。未签名 ARM64 HAP 共 183,478,423 字节，SHA-256 为 `596d032a80766bc167231e30def756542b162c9ba70af20266930eb35fabfba7`。已核对包内四个 ARM64 动态库、ArkTS 下载来源字段及原生代码段与未剥离库的一致性。未在设备上安装此包。

### 12 月 21 日官方服务会话详情、首页加餐券和浏览器下载

- [官方服务目录](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/officialservices/OfficialServiceIndex.kt)在相同账号、相同激活代数和磁盘索引完全一致时，允许重开页面查看本次会话取得的说明、联系方式。仅内存保留完整显示内容，磁盘仍限原有字段。预览无网页目标或图标地址。切号、索引写入失败、清缓存和进程结束后不得从旧会话补入这些字段。打开服务仍需在线确认地址。
- [首页加餐券](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/CouponHome.kt)从当前账号已有待办显示上次待领或临期提示，忽略已隐藏、过期或超过六小时的记录，不新增缓存、刷新时间戳或实时张数。详情页和网络查询结果优先。
- [共享浏览器下载](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserDownload.kt)在扩展文件名含非法 UTF-8 时尝试备用文件名。Android 预拦截一次性下载前检查实际查询参数，排除片段、相似名称和空验证码。鸿蒙仍使用原下载响应。
- 两项查券均失败时保留有效提示，按共享的 30 分钟间隔重试；成功空结果撤下提示。主工程 17 模块 600 项定向测试、315 项桥接、39 项策略检查和 ARM64 Kotlin 编译通过。本批改动已包含在上方教室更新包。三条仍为部分实现。待验的设备场景包括断网重开目录、首页切号和真实附件另存。

### 12 月 21 日触感及教材阅读偏好互通

- [共享偏好存档](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/PortablePreferences.kt)沿用标准 ZIP、全局存储登记和布尔类型。仅输出完整的触感、教材纵向滚动独立设置文件。跳过含额外键的文件，不导出残缺的 app_settings。Android 合并和镜像导入测试覆盖保留未声明的其他存储。
- [设置预览](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/MobileArchivePreference.kt)按文件检查取消、当前会话与本机设置，分别提交。后续文件失败时保留已写入项并允许重新预览。自建日程按原始编号定位并要求唯一命中，保留旧格式和未知字段。两者均不修改系统日历。
- Settings 仍为部分实现。共享数据存档的非凭据导出已接入，下载任务行族仍跳过。全量导入和全量镜像恢复未开放，系统文件选择、离页取消和切号仍待设备验证。
- 本轮含上一轮日程替换等改动。主工程 17 模块 584 项定向测试、鸿蒙 JVM 704 项、315 项桥接、41 项策略和 30 项乐跑模拟通过。未签名 ARM64 HAP 共 183,301,207 字节，SHA-256 为 `43a675faa923b376fddc9f23df0973498bba29ddb44097df8fccbc1a3c2fa666`。已核对包内四个 ARM64 动态库、ArkTS 下载来源字段及原生代码段与未剥离库的一致性。未在设备上安装此包。

### 12 月 21 日自建日程按项替换、小岱和浏览器

- [日程导入](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/CourseArchiveImport.kt)沿用共享行比对。默认合并仅新增。可选替换需单独预览并确认，按业务标识选取唯一匹配的本机行。保留本机主键、未知字段、其他账号和备份外行。新增和替换在同一事务中完成。预览后账号或日程变化时停止，不调用系统日历。
- [小岱候选日程](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentScheduleEventPlan.kt)共用周次、节次及正式课时间重叠判断。Android 沿用原有存储和冲突处理，计划卡冲突由用户确认，直接工具调用仍可传 force。鸿蒙暂未开放模型直接写入。共享候选计算不等于日程写入功能已完成。
- 浏览器支持单次解码的电话号码及缺少根路径的校内 HTTPS 备用地址。保留用户手势、来源和服务码限制，不向外部应用转交任意 intent。
- 主工程 17 模块 579 项定向测试、鸿蒙 JVM 704 项、桥接 315 项、策略 41 项、乐跑模拟 30 项通过。SQLite 测试覆盖新增与替换一起提交、切号回滚和未知列保留。ARM64 Kotlin、ArkTS 分别编译通过。本批已包含在上方教室更新包，尚未上机。

### 12 月 21 日官方服务主动刷新、证明附件和评教首屏

- [官方服务](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/officialservices/OfficialServicesDirectoryScreen.kt)在离线详情提供「刷新并打开」。普通刷新只换详情。显式打开绑定账号、选中项和当次刷新，复用在线目录的地址、部门和校内标记核对，随后走原有风险提示、网络选择和登录等待。关闭详情、换号或本次刷新失败后不在下次刷新时补开。原始网址仍不写入离线索引。
- [证明材料](../feature/account/src/commonMain/kotlin/com/xjtu/toolbox/profile/CertificatesScreen.kt)按共享清单给出公开入口的下载来源。通用浏览器校验当前页面和附件同源，复用原响应和系统另存。没有给其他静态页开放下载或上传，未扩大 Cookie 交接。跨域和 Blob 仍受限。
- 首页复用当前账号有效评教待办，沿用七天期限。被忽略、已过期和未来时间均不展示，实时结果优先。尚需验证冷启动、实际目录登录和证明附件保存。
- 小岱的闹钟工具仍缺等价的系统确认入口。本地 API 26 声明中的旧 ACTION_SET_ALARM 没有可核实的预填与用户确认契约，直接发布代理提醒不能替代此流程。没有新增权限。
- 本轮合并前一批自建日程导出等变更，主工程 17 模块 573 项定向测试、314 项桥接、41 项策略和 30 项乐跑模拟通过。鸿蒙 JVM 输入未变，沿用 703 项通过结果。未签名 ARM64 HAP 共 183,201,167 字节，SHA-256 为 `a2687537c28a4a68dc4ffb6d343464965a130eae6898d101bc2dbaa483f6bd19`。已核对包内四个 ARM64 动态库、ArkTS 下载来源字段及原生代码段与未剥离库的一致性。原生库有日程导出、评教预览、服务刷新打开和公开证明来源解析符号。未在设备上安装此包。

### 12 月 21 日自建日程导出与首页、浏览器、小岱修正

- [日程导出](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/CourseArchiveExport.kt)复用共享存档清单和 Android 自建日程排序。仅导出当前账号的自建日程，明确确认明文内容后调用系统另存。未导出设置子集，避免镜像导入时误删未包含的设置。整包备份和镜像恢复仍缺。
- 首屏和完整首页共用教学周与校历活动的合并规则。浏览器取消 Blob 下载后显示原共享提示，下载标识读取失败时清理状态。小岱拒绝无效加餐券筛选，避免将查询扩大到全部券。
- 主工程 17 模块定向测试 569 项、鸿蒙 JVM 703 项、桥接 311 项、策略 41 项和乐跑模拟 30 项通过。Android Room 行经 ZIP 导入共享存储，再导出由 Android 读回，字段一致。Kotlin OHOS ARM64 与 ArkTS 分别编译通过。本批未重新链接 HAP，以下阶段包不含本批修改。
- 以上四条路由维持部分实现。系统另存、切号时取消、冷启动首屏以及真实网页下载仍需设备验收。

### 12 月 21 日网页备用入口、官方服务与思源跳转

- [共享链接处理](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserExternalAction.kt)支持从普通校内网页主动点击的 Android intent 中取一个明确的校内 HTTPS 备用地址。未执行 intent，未增加权限，也未放开静态页、插件或隔离页。原文档与历史地址都须通过检查，跳转仍经原有导航范围校验。用户切走、页面隐藏或手势已消费时不执行旧命令。
- [模拟器记录](tests/device/browser/README.md#api-26-单页路由与备用链接)使用独立无权限测试包。三次冷启动后均可区分脚本跳转和主动点击，当前地址匹配单页应用新路由。未运行真实校方页面。
- [官方服务](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/officialservices/OfficialServiceIndex.kt)刷新后只恢复唯一匹配的专区和详情，不自动打开网页。目录、打开和收藏操作绑定当前账号快照，离线索引不存网址。小岱查询空教室时，非法日期不会改查今天，缺课表数据与网络失败、无空教室分别处理。
- [思源](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsScreen.kt)共用可见性和账号有效性检查。预热中切号、离页或任务取消，旧请求不再打开作业页。鸿蒙仍由校方网页处理登录，未把原生会话转给新的登录域。**该轮历史状态**的乐跑包仍只使用网页前台定位；当前常规包状态见本文件的增量复核和实时乐跑专项记录。
- 此包包含上一节开发批次的自建日程、首页及浏览器增量。主工程 17 模块定向测试 562 项、鸿蒙 JVM 702 项、桥接 309 项、策略 41 项及乐跑模拟 30 项通过。未签名 ARM64 HAP 183,110,833 字节，SHA-256 为 `bd931e55622bb49e743570f77a159f56fdc57d1776ca94bd097046cdd04cb9aa`。已核对压缩包、四个 ARM64 动态库和 ArkTS 备用页命令。未签名整包未安装。

### 12 月 21 日自建日程、首页缓存及浏览器外部操作

- [自建日程合并](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/CourseArchiveImport.kt)通过共享行族按业务身份去重。单独选 ZIP，只合并当前账号，按学期展示新增数。保留本机已有记录，重新分配本机编号。周次不含有效周、超过 62 位或缺少身份列的记录跳过。预览遇损坏的本地记录中止，不触发读错备份。确认后在同一 RDB 事务核对账号与本地快照，再追加多个学期的记录。未执行系统日历操作。
- [Android 导出对照](../app/src/test/java/com/xjtu/toolbox/archive/AppArchiveImportTest.kt)用 Room 行转换、Android 档案组装、ZIP 编解码和共享导入器核实双账号隔离、主键重分配、字段往返与重复导入。[SQLite 合成回归](tests/src/jvmTest/kotlin/CollectionBusinessContractTest.kt)验证提交前切号回滚及保留未知列。鸿蒙文件选择器到原生 RDB 的全流程仍待设备验证。
- [首页预读](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeRefreshState.kt)在首次缺少学期或课程时保留重读机会。考勤、成绩和思源摘要可在对应详情返回时重读已有缓存，实时查询及主动清缓存优先。没有增加后台网络请求。
- [浏览器对外操作](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/ShareableUrl.kt)共用体育启动字段清理，鸿蒙在清理前先执行原链接限制。体育哈希路由问号后的参数整体移除，分享后可能需要重新选页。四个公开证明入口支持从菜单或加载失败页打开清单原址，不外发当前页面地址或会话。未扩展内置浏览器跨域与下载权限。
- [周期调度](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/DeferredTask.kt)由平台映射统一应用周期下限，单次任务仍是单次。思源两项共享的查询在鸿蒙按至少两小时登记，Android 为一小时。实际后台唤起时间仍由系统决定。
- 主工程 16 模块定向测试 543 项、鸿蒙 JVM 702 项、桥接 308 项、策略 41 项及乐跑模拟 30 项通过。ARM64 Kotlin 编译通过。本节增量已收入上方网页备用入口批次的 ARM64 包。未连接真实账号或验证最新客户端的设备行为。

### 12 月 21 日设置导入、后台提醒及下载清理

- [共享设置导入](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/AppearanceImport.kt)补充首页布局、头卡预设、常用功能、课表和网页显示选项。旧 widgets 按 cards 写入，最多八个常用入口按当前身份和能力统一校验。滚动预览后只补未设置项，已有值不覆盖。共享数据存档导出已接入，仍不开放全量导入及镜像恢复，避免删除未导出的本机数据。
- [校园后台检查](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/CampusReminderWork.kt)在访问安全库之前固定启用订阅及代数。切号、取消或关开后，旧任务不能使用新订阅登录。思源的新订阅等下一轮，图书馆沿用独立的预约校验。未使用真实校园账号。
- [后台传输映射](host/entry/src/main/ets/pages/BackgroundTransfer.ets)补登记回执前的撤销和遗漏任务 ID 的核对，旧回执取消不能清空新一轮队列，归属不明时不停止整个 Ability。API 21 以下仍只支持前台与续传。[模拟器复核](tests/device/transfer/README.md#api-26-登记与撤销回归)在熄屏、回桌面两轮合成进度后都确认系统任务归零。连续停启实测系统任务数 0 → 1 → 1 → 0，旧回调迟到仅在 Node 模拟。未测真实文件及深度休眠。
- 主工程 16 模块定向测试 489 项，鸿蒙 JVM 701 项、桥接 307 项、策略 41 项和乐跑模拟 30 项通过。未签名 ARM64 HAP 182,975,042 字节，SHA-256 为 `8c1bb0d045cee2ca717ccb85b828c3bbb2dab060d774539358997059c50d4884`。只安装了独立测试包，完整客户端未上设备。

### 12 月 21 日手账、外部证明及目录详情

- [首页手账](../data/src/reportMain/kotlin/com/xjtu/toolbox/termreport/TermReportHome.kt)复用年度揭晓、倒计时和学期状态判断。离线预览只读已有校历及本账号归档索引，不刷新联网时间戳。补测归档后校历缺失时撤下原提示。
- [共享证明页](../feature/account/src/commonMain/kotlin/com/xjtu/toolbox/profile/CertificatesScreen.kt)为学信网及四六级的四个固定公开入口提供可选系统浏览器操作，使用现有打开网址接口。不传网页当前地址、统一认证或查询参数，校方证明和成绩单保留原路径。
- [官方服务目录](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/officialservices/OfficialServiceIndex.kt)刷新后只恢复唯一匹配的详情，服务网址、部门和访问方式变化均需重新选择。旧点击不能用作新页面的打开授权。尚未实现 Android 完整离线清单，地址不落盘。
- 主工程 16 模块定向测试 473 项，鸿蒙 JVM 701 项、桥接 302 项、策略 41 项和乐跑模拟 30 项通过。未签名 ARM64 HAP 182,950,429 字节，SHA-256 为 `196c4f7be06260b28d3e025d5b81cabfd78ad510f71ba7d99b6a68132f50c360`。该版未安装，未使用真实账号或实际外部浏览器。三条路由仍按部分实现记录。另用[独立 ArkWeb 探针](tests/device/browser/README.md#拨号链接手势)验证了 API 26 模拟器上的自动跳转与用户点击标志。

### 12 月 21 日首页会话摘要、待办和网页拨号

- 首页按身份过滤本次会话已有摘要，读取当前账号有效的图书馆座位缓存，过期和切号后不展示。没有新增持久化。部分来源的冷启动预览仍待补齐。
- [小岱只读查询](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/ReviewedAcademicTools.kt)复用共享待办排序和格式，只允许 list。仅返回本账号手工或小岱创建的未完成待办标题和截止时间，逐次确认后发送，不包含备注，无修改操作。
- [网页号码处理](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserExternalAction.kt)仅预填系统拨号盘。已覆盖普通页面直接点击、非手势、重定向、受限页面、重复命令、后台和跳转。其余自定义协议继续拦截。
- 主工程定向测试 463 项，鸿蒙 JVM 701 项、桥接 302 项、策略 41 项和乐跑模拟 30 项通过。跨端构建在临时配置中停用了受影响模块的增量编译。未签名 ARM64 HAP 182,903,973 字节，SHA-256 为 `a4dc1011039c6bd9f1cc011cd83212c8fccb8cfd4931113caa41efad425c17e4`。未在模拟器或真机运行本轮包。路由分类不变。

### 12 月 21 日底栏导入、场馆回执及社区同步

[15 条非插件路由的剩余差异](OFFLINE_ROUTE_AUDIT.md#15-条非插件路由的剩余差异)按交付影响分组。8 条需继续开发，4 条主要待实测，2 条受系统或发布渠道限制，1 条涉及暂缓的教材插件。已逐行回查 58 个分派入口。未把模拟数据结果记作设备验收。

- [导航存档预览](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/TabImport.kt)沿用底栏候选与启动页解析规则。导入须经预览确认。已配置项保持不变，重复和不适用的组合跳过，切号或关联选项被改后取消本次写入。完整归档导出和镜像还原仍未接入。
- 第二课堂只以原接口顶层成功响应续期。同账号的“我的报名”有效读取可免去五分钟内的重复检查。校方证明首页经 WebVPN 还原时保留根斜杠，团报单次交接绑定选中活动，均未扩大来源。目录离线单击先展示已有信息。
- 场馆下单后响应丢失或损坏时需查看订单，不自动重发。社区同一页面实例内按登录代数回填已离开详情页的操作，避免旧请求覆盖新回执。未实际下单、报名、发帖或使用真实账号。
- 主工程定向测试 455 项（本轮包含共享导航），鸿蒙 JVM 701 项、桥接 301 项、策略 41 项和乐跑模拟 30 项通过。未签名 ARM64 HAP 182,854,282 字节，SHA-256 为 `61e171960a966ef0d471e68be88cd7248351d68e1ca9ec80e014f5284cabab2a`。包内四个 AArch64 动态库及校验清单已核对，未安装本版。

### 12 月 21 日思源提醒、首页预览和只读查询

- [后台任务](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/CampusReminderWork.kt)共用一次思源登录，分别检查作业和学堂消息的开关、代数与投递回执。覆盖查询中开关变化、迟到回执及切号。没有用真实账号测试。
- [首页预览](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeAcademicPreview.kt)只读已有缓存。成绩按当前学期汇总，重启后可能没有明细。考勤仅用两小时内完整的本周流水，按校园时间周一失效。预览不写成绩游标或延后实时刷新。
- [学籍查询](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/PublicStudentInfoQuery.kt)仅接受指定的公开栏目。模拟工具请求覆盖拒绝、切号、旧版工具重复注册和逐次确认。未调用真实模型。
- 官方服务补充离线说明和固话，旧索引可读。其他自由文本、网址和会话仍不落盘。目录开页及真实站点登录待验。
- 主工程定向测试 427 项，鸿蒙 JVM 699 项，桥接 301 项、策略 41 项和乐跑模拟 30 项通过。未签名 ARM64 HAP 182,803,050 字节，SHA-256 为 `3142bbf49897aed965faa479760368c113ebcb57bbef4d1027727ea81e6a5152`。已检查 ZIP、校验清单及四个 AArch64 动态库。未在设备上安装该版本。

### 12 月 21 日切号隔离和传输任务验证

- 小岱的会话、草稿、工具确认和异步写入绑定发起时的账号与会话。回归覆盖切走后再切回、同 ID 会话和旧任务排队。未搬迁历史目录。
- 第二课堂在预检后和实际提交前复核原账号与详情，定位时阻止冲突操作。场馆关闭验证或切号后丢弃旧结果，订单回跳分页失败可重试。只用合成数据，未实际报名、签到或支付。
- [后台传输隔离验证](tests/device/transfer/README.md)使用 API 26 模拟器和原宿主模块。两轮各两项合成传输共用一个系统任务，熄屏期间仍有采样，切到桌面后可见进度，最后一项完成后任务和通知消失。未测真实文件、深度休眠或网络切换。
- 主工程定向测试 405 项、鸿蒙 JVM 699 项、桥接 301 项、策略 41 项、乐跑模拟 30 项通过。未签名 ARM64 HAP 182,732,986 字节，SHA-256 为 `43af949ddc962caafe04cc3e1c426aee01a0d5a53e32e085d0851c4c5a99d250`。包内四个动态库均核实为 AArch64。以上结果不作为整条路由设备验收。

### 思源提醒落点回执复核补充

- 通知交接引用写入失败时，该项改回普通收纳深链，不再使整批系统通知组装失败；投递失败后的回收是尽力执行。重复点击已解析且仍位于顶部的同一学堂路由，会按当前账号直接确认本次收纳条目，不依赖导航栈重复入栈。导航或账号变化会清除已解析状态。
- `:data:jvmTest` 对 `CampusReminderWorkTest`、`LmsNoticeHandoffTest` 和 `LmsNoticeAckStateTest` 的定向回归通过。包括重复同路由、不同账号不确认和交接存储不可用时仍发布普通收纳链接。真实系统 WantAgent 冷启动、同组替换后的旧通知点击及真实校园账号行为仍需模拟器或设备验收，未计为通过。

### 12 月 21 日归档、日程分享及网页附件

- 设置页复用 [Android 导入入口和共享预览](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/MobileArchivePreference.kt)。[合并规则](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/AppearanceImport.kt)只补入缺失的四类外观选项。已有值保留，预览期间发生冲突则整次停止。同一设置页按导入结果重读。未把系统转场或壁纸取色映射为其他开关。
- [ZIP 适配](client/src/commonMain/kotlin/SelectedZip.kt)使用现有选择器、私有暂存、系统解压和 CRC，限制见[功能说明](FEATURES.md#从-zip-补入外观设置)。正常退出清理临时文件，进程中断后首次创建界面时尝试清理遗留的导入文件。用原 Android ZIP 写入器验证读取，独立测试覆盖非法路径、损坏和超限。尚未用实际设备选取存档。
- 鸿蒙现已接入共享 `StoreArchive.export` 的完整导出入口。设置页会按账号清单投影非凭据 KV、收纳/课表缓存、`agent_sessions` 和成绩文件，并复用统一 ZIP 编码与切号/epoch 校验。文件未经加密，确认文案明确提示部分导出。
- 下载任务行族仍跳过。其 Android 行格式含本机 `filePath` 和临时媒体 URL，当前没有安全的跨端恢复投影，因此不能把这份档案宣称为完整设备镜像。密码、Cookie、GitHub 令牌、模型密钥、签名地址和本机文件路径均不进入档案。自建日程和非本地教材书架通过共享行族投影，PDF 本地文件条目跳过。
- 鸿蒙全量导入/镜像恢复仍未接入 `ArchiveImportTarget`，也没有 `FullArchiveImportPreference` 的 ZIP 预览、账号核对及确认接线。现有偏好与自建日程导入入口保持原有保守规则。离线契约核对发现两个共享边界需要先补齐：① `ArchiveImportTarget.writeRows()` 只在整次写入返回后才把 `RowsUndo` 交给 `StoreArchive.apply()`。Harmony 的 `custom_courses` 分散在按账号命名的独立 `rows_<partition>.db` 文档中，跨账号写入不能由一个 RDB 事务覆盖；若第二个账号文档失败，适配器需自行回滚前一文档，而回滚失败时共享层没有拿到可恢复记录。共享契约需要提供写前行族预检及能覆盖全部目标文档的原子提交/可验证回滚边界，不能把逐账号事务拼接称为一族原子写入。② `StoreArchive.plan()` 目前只跳过 `isExcluded`，没有导入目标的只读数据预检或拒绝/归一结果。下载任务行含 `videoUrl` 和 `filePath`，教材本地 PDF 行可能引用设备文件；可选凭据档也可能出现在 Android 存档中。若只在 `writeRows()` / `putKey()` 时拒绝，预览仍会显示将导入这些数据，且不能在计划阶段明确报告跳过原因。共享计划需先能按共享 schema 校验/净化这些行及凭据店，再决定预览差异。单 KV、单原子文件或单 RDB 文档的实现不能代表全量或镜像恢复已经安全接通。
- 本次仅做静态契约与实现边界核对，未改生产源码、未运行构建或模拟器。上述是共享 API 与导入编排边界问题，模拟器无法证明它们满足原子性或预览安全；完成共享预检和事务契约后，应以 JVM/SQLite 故障注入及 OHOS ARM64 离线编译验证，再单独安排设备文件选择验收。
- 此前仅针对导出投影的 `ArchiveBackends.ohos.kt` 静态边界检查 2 项及 `compileKotlinOhosArm64 --offline --no-daemon` 有通过记录；这些结果不验证导入目标或镜像回滚。本次导入边界核对未重跑编译。未启动模拟器或设备，系统文件选择和实际 ZIP 保存仍待后续设备验收。
- [日程分享](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleExport.kt)等待系统回执，发起前复核有效性，异步写入时取消会清理暂存。网页附件合并扩展名与 MIME，选择器启动失败回填一次并提示。文件已保存而历史登记失败时单独说明。团报实际提交、分享面板与系统选择器仍需实测。
- 通过根工程 14 模块定向测试 360 项、鸿蒙 JVM 699 项、桥接 301 项、策略 41 项、乐跑模拟 30 项。未签名 ARM64 HAP 共 182,708,562 字节，SHA-256 为 `eed36b9f07165f31f4b33ff225f10cfb5d2c2e7cb6f04da25076b475257a2a45`，已检查 ZIP 完整性、4 个原生库及校验清单。未新增模拟器或真机验收结论。

### 12 月 21 日官方服务离线目录、思源首页和社区

- [目录索引](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/officialservices/OfficialServiceIndex.kt)按校园账号保存分类、名称、部门、使用次数、校内标记、层级及收藏匹配摘要。复用现有私有缓存清理和账号删除路径，另保存符合格式的中文说明和西安固话，不存服务地址、图标地址、原始 ID、其他自由文本或响应原文。离线可查，点击服务需先刷新。当前清单替换后，不继续上一份清单的登录等待、选路或详情操作。真实服务的分类、登录及切号仍需复验。
- 收藏顺序沿用 Android 的设备级偏好。鸿蒙打开目录时尝试把旧收藏键改写为摘要，写入失败可于下次打开重试。未验证既有损坏备份，不能据此认定历史网址均已清除。
- [思源首页](../core/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsHomeSummary.kt)共用学期筛选和摘要排序。离线预览限 7 天内已有缓存，不缩短思源列表本身的寿命。缺少课纲时不显示“暂无作业”，在线空结果和清缓存可撤下预览。首屏修正教学周优先级、最近游戏及已读取书架。
- 社区列表选择缩略图时跳过不支持的来源，详情保留外链。编辑器生成的带括号图片链接支持查看和重试。手动登录遮罩输入，按状态码和限流信息提示，设备码申请中不能切换登录方式。未使用真实 GitHub 账号。
- 通过根工程 13 模块定向测试 300 项、鸿蒙 JVM 693 项、网页与系统桥接 298 项、策略 39 项和乐跑模拟 30 项。未签名 ARM64 包 `harmony/build/artifacts/arm64-v8a/dzhz-arm64-v8a-unsigned.hap` 共 182,577,324 字节，SHA-256 为 `20b23271f0522973a1e09bab5eea098e726310fc8716be05902cf54a7808800f`。已核验清单、ZIP 和 4 个 ARM64 原生库。这轮没有模拟器或真机运行结果。

### 12 月 21 日首页、社区和网页返回复验

- [共享首页](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/MobileDashboard.kt)按账号从已有缓存生成首屏预览，排除访客、旧账号和过期余额，刷新后使用新数据。没有为成绩和考勤新增持久化快照。
- 社区反馈帖默认关闭诊断。用户主动勾选后可预览机型和系统版本，诊断不随草稿保存。没有向真实社区发帖。
- [官方服务](client/src/ohosMain/kotlin/KtorDirectory.kt)接入共享页面的统一认证预热。隐藏页面或切号时阻止过期请求打开网页。交接仍限目标站匹配会话。含临时链接的原始目录不落盘。真实校内站点免登待验。
- [普通网页返回](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserBack.kt)复用 Android 脚本。[隔离模拟器对照](tests/device/browser/README.md)中，原生后退曾落到登录页，复测收到后退一步、两步的请求并按测试历史跳过登录页。新窗口同页打开，两种附件链接均只请求一次。独立测试页没有链接 Kotlin，仍需完整应用、系统文件选择器和真实站点联测。
- 离线通过根工程 13 个模块定向测试 255 项、鸿蒙 JVM 693 项、桥接 298 项、策略 39 项及乐跑模拟 30 项。首次首页测试遇到 JVM 方法名错误，改写 Compose 分支后复跑通过。路由分类保持不变，详见[逐项审计](OFFLINE_ROUTE_AUDIT.md)。
- 未签名 ARM64 包 `harmony/build/artifacts/arm64-v8a/dzhz-arm64-v8a-unsigned.hap` 共 182,484,492 字节，SHA-256 为 `03e7755256ade39fe38c9b9a9e1a415db7eb80dc5b625dadb15fb5e1aeb6ded2`。已检查 ZIP 完整性、4 个 ARM64 原生库及校验清单。未作真机验收。

### 12 月 21 日页面差异与后台消息验证

此前阶段的 ARM64 未签名 HAP 位于 `harmony/build/artifacts/arm64-v8a/dzhz-arm64-v8a-unsigned.hap`，共 182,412,929 字节，SHA-256 为 `ebe44855ecb5569f6942db0f09590e71ca4eb68a45bf8033c4d9d769760e483f`。包校验、ZIP 完整性和 4 个原生库的 ARM64 架构检查通过。根工程定向回归 222 项、鸿蒙 JVM 693 项、桥接 294 项、策略 39 项、跑步页面与信号测试 30 项通过。以下模拟器结果来自独立测试包，未在真机运行本版 HAP。

- [日程详情](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleDetailSheets.kt)根据宿主能力显示操作。Android 打开原事件，鸿蒙在用户点击后打开系统日历首页并提示查找。不传日程内容，不执行删除。无能力时隐藏按钮。主页跳转有 10 秒期限，取消、退后台、切号后不得延迟启动。
- [公告详情](../data/src/commonMain/kotlin/com/xjtu/toolbox/bulletin/MobileBulletins.kt)区分渠道暂时失败与已过期。用户重试后再次检查版本和撤回状态。无渠道时不触发商店查询，不打开 APK。
- [帖子图片](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/markdown/GithubMarkdown.kt)根据图片来源的加载能力显示提示。鸿蒙沿用匿名图片客户端的地址检查，未扩大域名范围。来源不受支持时仍可主动用浏览器查看。
- [隔离测试 E](tests/device/run/README.md)仅发送原生回调序号、时间和运行代号。切到系统设置收到 15/15 个及时确认，熄屏并解锁收到 17/17 个，最长往返 5 毫秒。网页自身隐藏期间定位回调仍为 0。测试没有向网页传递原生位置。真实跑步页、长时连续性和里程仍待验。

### 12 月 21 日后台提醒与定位复核

- 六类校园提醒沿用 APK 默认值和独立开关，只有成绩默认开启。[共享任务](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/CampusReminderWork.kt)在创建只读会话前检查账号、激活时间和开关状态。课表与思源多项查询遇认证阻断或取消时停止，普通单项失败可继续。未用真实校园凭据测试。
- [课表分享](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleExport.kt)共用安全文件名，保留 ICS 内原文。Android 每次独立生成分享文件，避免连续导出同名课表覆盖接收方尚未读取的内容。
- [定位任务](host/entry/src/main/ets/pages/WebLocationLease.ets)遇任务 ID 缺失时按通知与所属应用、Ability 和模式核对，枚举异常或暂不可见最多查三次，避免误停并发下载。[空白模拟器对照](tests/device/run/README.md)中，切到设置和熄屏期间，原生定位分别收到 15 和 18 次回调，网页隐藏期间均为 0。未读取坐标，未将原生位置交给网页。这是当时的隔离模拟器结果，不是当前正式包或学校 H5 的实测。当前常规包已接入共享开跑门槛及通用定位租期；Fitness 仍因 H5 信号和锁屏里程未验而计部分实现。
- Android 与共享模块及桌面定向回归 173 项、鸿蒙 JVM 693 项、桥接 294 项、策略 39 项、跑步页面与信号 28 项分别通过。ARM64 Kotlin 和 ArkTS 编译通过。本轮定位实验使用单独的 ArkTS 测试包，未重新链接应用整包。

### 12 月 21 日可见页面与后台切换

- [首页](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeRefreshState.kt)的内存卡片和磁盘恢复用同一有效期。首页持续显示时会移除过期的校车和空教室信息。读取缓存、网络失败与重试退避均不延长摘要的有效期。
- [课表工具](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/ScheduleAgentQueries.kt)在当前课表匹配同账号的思源课程缓存，补入课程 ID、待交数量和最近期限。自建课与历史学期不附加，不额外联网，发送仍须逐次确认。
- [ArkWeb 宿主](host/entry/src/main/ets/pages/Index.ets)处理同源历史返回时核对预期地址和当前地址。受保护网页的返回操作绑定文档与前台周期，页面换代或进入后台后拒绝旧命令。粗略定位不足时申请精确定位，未获授权不放行网页。历史定位探针在系统撤销长时任务时提示用户；这只说明任务状态，不代表网页在后台持续收到位置。
- Android 调试编译及根工程 148 项定向测试通过，包含首页、学期查询及通知历史。鸿蒙 JVM 693 项、桥接 289 项及策略 39 项通过。该轮的定位启动提示仅说明任务已登记，不保证锁屏定位连续。

- [独立 API 26 模拟器测试](tests/device/run/README.md#api-26-离开确认与网页历史复核)连续三次启动，待跑、活动、暂停和字段异常的退出判断均符合预期，覆盖期间网页未进入隐藏状态，返回列表时历史事件和实际地址相符。仅用合成页面，没有申请定位或接触真实账号。
- 该轮 ARM64 未签名包 182,370,612 字节，SHA-256 为 `19143e0759003b2565016f934f0ca9b2e7df53d371b5f29b66c567f075999380`。实链、ArkTS、HAP 校验、ZIP 和摘要通过。旧版包大小与摘要只作历史记录。

### 12 月 21 日补充对齐

- 小岱通过[共享工具注册](../core/src/commonMain/kotlin/com/xjtu/toolbox/agent/MobileAgentModules.kt)接受手填地图起点。[第二课堂查询](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/SsActivityAgentQuery.kt)复用站点只读请求，静默认证不能提交报名、取消或签到。账号变化后丢弃旧结果，发送给模型前逐次确认。
- [浏览器](client/src/ohosMain/kotlin/PhoneBrowser.kt)修复片段变化造成的加载状态残留。登录和认证回跳时跳过桌面布局，场馆继续要求精确落点。两端乐跑共用[离开判断](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/sports/RunSignals.kt)。运行页亮屏，返回时只有同一可见文档明确返回空闲才直接离开。脚本失败或超时保留确认。两端共用[离开确认框](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/MobileBrowserToolbar.kt)。返回先检查允许的网页历史，网页主动关闭走独立路径。确认框仅遮挡网页并拦截触摸，选择留在页面不会主动撤销原有定位。该判断不授予后台定位。
- 历史通知、公告详情和首页按当前渠道及原公告门槛判断更新。缺失门槛的旧记录不能恢复强制更新，鸿蒙无渠道时不展示 APK 下载。切号后旧操作失效。正式渠道仍未启用。

### 12 月 21 日增量构建

- Android 调试编译通过。根工程 9 个模块的定向测试共 197 项通过，其中 `:data` 通知包 66 项覆盖校园检查、社区、公开通知和待办。鸿蒙 JVM 693 项通过，包括安全库不可用、验证码、取消、切号及关闭后重新开启的旧请求隔离。各套件可能有共用用例，未按总数折算功能完成率。
- [网页桥接测试](tests/bridge/bridge.test.mjs)所在套件 283 项通过。乐跑离线验证 28 项通过，其中[退出脚本](tests/device/run/leave.test.mjs)直接运行共享脚本，覆盖待跑、跑步、暂停、字段异常和脚本环境缺失。薄壳及审批边界 39 项通过，未新增例外。
- ARM64 Kotlin/Native 链接、ArkTS 编译和 HAP 校验通过。该轮未签名包 `harmony/build/artifacts/arm64-v8a/dzhz-arm64-v8a-unsigned.hap` 共 182,327,634 字节，SHA-256 为 `b198690812cf3bbabf149e49885c728f1f9050cc9587ead4db4adcad5ac5be94`。前一轮产物记录仅供追溯。
- 当前 HDC 目标为空。此前[隔离模拟器探针](tests/device/run/README.md)在网页隐藏期间未收到定位回调。离线测试只验证状态与调用，不证明常规接线下的学校网页能维持定位。

### 12 月 21 日首轮离线验收

- 共享模型 6 项、共享数据 18 项、首页 15 项、数据模块 16 项、桌面 6 项、Android 13 项定向测试通过。Robolectric 首次因工作区空格造成离线依赖路径解析错误，复测临时指向已解析的本地依赖目录。Android 调试编译通过。
- 鸿蒙 JVM 691 项、Node 桥接 279 项、独立信号模拟 27 项、薄壳与权限策略 39 项通过。部分共享测试也在鸿蒙套件运行，各组数量不相加。没有把模拟当作学校网页、真机或实际市场验收。
- **该轮历史构建状态**：默认构建通过 ARM64 Kotlin/Native 实链、ArkTS 编译、HAP 校验和 SHA-256 复验。未签名包 `harmony/build/artifacts/arm64-v8a/dzhz-arm64-v8a-unsigned.hap` 共 182,210,573 字节，SHA-256 为 `7de403554cd1541bfa3fe8ef532a15657559759696d15b1c8db9f905b0877961`。包内 `libentry.so` 引用与 `libkn.so` 导出的网页定位、后台回执及冷启动代次接口匹配。EntryAbility 声明数据传输和定位长时任务模式，未申请后台定位权限。**当时**两个试验及发布配置均为关闭。未运行真实账号或设备。该句不描述当前常规包开跑后的定位租期状态。
- 回归关注点包括应用失去前台时网页授权不延续到另一个文档，系统拒绝、延迟登记、切号或停止时不影响下载任务，重回前台后提示中断。模拟测试覆盖三小时时限对应的计时器释放逻辑，未做三小时实跑。

## 2026-12-20 非插件优先项复核

[58 条路由审计](OFFLINE_ROUTE_AUDIT.md)保留按源码划分的状态。下表逐项区分已经修正的行为和仍需验证的结果。应用内转场沿用 Compose，独立 ArkUI 转场暂缓。

| 路由 | 当前工作树与证据 | 仍需核对 |
| --- | --- | --- |
| Main | [首页 17 个来源](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeFeedSpec.kt)共用刷新有效期、站点和服务目录适用人群，研究生不再额外查询本科学业进度。两端共用 [首页状态行](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/MobileHomeEntry.kt)。两端首装常用功能先取四项再去重，显示校园卡、空闲教室、通知公告。恢复前台或从设置返回时重新读取开关。站点明细观察已登录集合，其他站点等待验证时保留已就绪项。自动模式复用十分钟内的校方判断，手动下拉重新判断。校园卡按余额是否存在区分无卡和欠费。体测和校园卡遇切号立即中断。离线、强制模式不发检测请求 | 同账号默认卡顺序、返回动画、切网。鸿蒙无持续网络监听，页面保持可见期间可下拉更新 |
| Schedule | [小课表翻页](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/widget/ScheduleCards.kt)先按校园日期恢复选择，跨天先归今天再应用方向。入学年筛选、调课收纳沿用共享规则。系统日历仅辅助打开并回读 | 普通应用缺少按旧快照原子删除的接口，保留手动移除，避免误删已编辑事件 |
| Agent | 两端共用[聊天页组装](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileAgentScreen.kt)、[形象面板](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/MobilePidaiAppearancePanel.kt)、首屏问候、视线与回应气泡。鸿蒙仅发送可见对话与已确认的工具结果，角色外观不额外发送口吻提示词。草稿和编辑按会话隔离，小岱两种形象都在宿主停止、页面隐藏和转场时暂停刷新。Android 和鸿蒙共用 [请求组装](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentRunner.kt)、[三种接口的流解析](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentStreamReader.kt)和模型列表解析。鸿蒙由 [Ktor 传输](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/agent/KtorAgentWire.kt)使用选定格式。模型拒绝参数时不自动重发 | 回复流后台可能中断。聊天页最多可用的 28 项工具，其结果仅在逐次预览确认后发给模型，[配置与密钥](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/SecureAgentConfig.kt)按账号同存系统安全库，其他校园工具、MCP 和自动续写仍未接入。下载专用长时任务不供生成回复使用 |
| SsActivity | 团报和场馆共用 [网页返回判断](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/nav/PendingBrowserReturn.kt)，返回后单次刷新，系统选件不触发报名刷新 | 校方真实附件上传、团报提交及返回 |
| Certificates | Android 与鸿蒙按 WebVPN 地址对应的原站确定证明表单布局。此判断只影响显示 | 真实免密、签发与下载 |
| Venue | 支付网页返回后按原有分页范围查找订单，滑块回调仅消费一次。主文档 HTTP 失败时阻止后续订单跳转。子资源错误不阻断主页面。支付页返回后只读刷新订单，旧账号结果不能覆盖新列表 | 网关会话与真实订单回跳，不代付 |
| Lms | 回放失败后可立即重试，重定向逐跳核对账号，回到详情重新核对完成文件大小。批次取消后旧任务不再覆盖新进度。系统选择器逐份另存，区分取消、保存失败和历史写入失败 | 锁屏、切网、进程恢复、系统文件回执。旧系统后台能力受限 |
| Jiaocai1Reader | 本地 PDF 和在线页图共用单页失败重试，预取异常不再中止整本书，保留取消 | 真实 PDF 页图与低内存。批注和伴读等待通用插件方案 |
| Fitness | [共享体育页](../data/src/commonMain/kotlin/com/xjtu/toolbox/sports/MobileFitnessPage.kt)绑定账号、学期、网页和成绩摘要。[首页回写](../core/src/commonMain/kotlin/com/xjtu/toolbox/sports/FitnessSummary.kt)在刷新锁释放后重新核对账号和摘要才更新时间戳。已对照合并后的 #1088 复用开跑检测 | 验证构建的后台持续性及学校里程待实测 |
| Browser | 共享原站布局判断。宿主区分主框架 HTTP 错误、子资源错误和历史页面的迟到事件 | 实际学校网页重定向、文件下载和授权范围内的免密。无通用 Cookie 导出 |
| Settings | [动态通知开关](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/DynamicScheduleControls.kt)共用授权、关闭、取消与过期回执规则，系统负责权限询问与登记。已接连接模式、版本说明，双端共用版本名、构建号和预览标识格式。Android 更新器依赖 APK；当前鸿蒙工作流只提供未签名 HAP 工件 | 缺可安装、可校验的鸿蒙发布源。签名、上架暂缓 |
| Community | 社区仓库绑定获取时的登录代次，重进检查安全库。缩略图按 HTML 与 Markdown 实际顺序提取，支持带括号的地址。同名账号重新登录时隔离旧请求，慢请求不能覆盖已手选内容。GitHub 图片仅允许原附件 UUID 匹配的一次匿名 HTTPS 跳转 | 实际附件地址、登录和发帖，未扩大诊断采集 |
| CommunityPost | 保存帖号及返回目标，按 GitHub 用户隔离详情。社区回复与提及可分别开启后台只读检查。恢复失败回到列表 | 冷启动、切号、图片和回复 |
| NoticeDetail | 共享公告内容和链接，恢复快照时核对同 ID 缓存和版本。与设置共用更新判断，实际渠道未启用 | 继续保留未签名交付边界，不把 Android 安装包当鸿蒙更新 |

### 2026-12-20 校园后台提醒

六类提醒独立构建的未签名 ARM64 包通过实链、包校验和 SHA-256 核验，大小 181,868,492 字节。此为后续上游增量之前的阶段包。

本轮离线验证共 1,114 项通过。共享模型 16 项、设置 62 项、数据模块 65 项、Android 图书馆用餐时段 2 项、鸿蒙 JVM 670 项、Node 桥接 260 项、薄壳及权限策略 39 项。Android 调试编译通过。数据模块用临时 Gradle 配置关闭增量编译，仓库构建选项不变。HDC 未列出设备，未登录真实账号。Settings 仍为部分对齐，例外维持三条。

复查后将任务选择、思源两类检查的部分失败处理以及[图书馆预约恢复与重试](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/notification/LibraryReminderWork.kt)放到共享层。前台刷新相同预约时保留较新的座位时间，后台仍能交接下一次检查。换座后丢弃旧结果。单次任务登记失败不阻断周期任务。访客和演示账号不能改校园后台检查开关。

临考回执按账号去重。无法判断归属的旧记录不用于抑制新提醒，升级时可能重复提醒一次。成绩游标对纯字母数字账号沿用原存储名，其他账号使用无损后缀并重建基线，避免不同账号共用提醒计数。删除账号时清除相应的临考、低余额和成绩提醒状态。

用户确认按 APK 开关执行，允许后台从安全库读取当前账号并静默登录，仅对开启的项目只读查询。[共享设置](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/MobileBackgroundCheckPreferences.kt)统一顺序、说明、开启时的通知授权和拒绝提示。拒绝通知权限时沿用 Android 保存开关的行为，关闭开关停止检查。教务公开通知、社区 GitHub 收纳和本地待办仍走各自路径。

| 检查 | 共用规则与默认值 | 鸿蒙调度和待验差异 |
| --- | --- | --- |
| 新成绩 | 默认开，首次非空只建基线，和首页共用游标。通知只含课名和数量，失败保留待提醒门数 | 每 6 小时尝试。检查前后台同时取到新成绩的去重与收纳 |
| 校园卡余额 | 默认关，按最近 50 条流水估算续航，流水失败跳过，余额恢复后解除去重 | 每 4 小时尝试。检查失败重试、余额恢复、关闭重开 |
| 课表与考试 | 默认关，复用课表差异、考试变动和考前三天提醒 | 每 4 小时尝试。检查多条并发投递、临考回执、课表源回退 |
| 思源作业 | 默认关，检查 48 小时内未交作业，保留收纳待办 | 与消息共用任务，系统周期下限 2 小时，Android 为 1 小时 |
| 学堂消息 | 默认关，分页取未读消息，按组投递，排除已由作业提醒覆盖的项目 | 按组确认后去重，作业和消息分别检查开关及回执代数。系统实际乱序投递、拒发、切号和恢复待验 |
| 图书馆签到及返座 | 默认关，按预约状态登记，触发时重查待办动作，遵循原提醒次数与时限 | 依赖 API 22 起的最早启动时间，系统可能延后。核对换座、跨日、取消及后续任务 |

[共享计划](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/notification/CampusWatch.kt)和[后台检查](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/CampusReminderWork.kt)决定业务和去重。[短期会话](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/auth/ReminderSession.kt)遇到锁库、验证码、失效身份或关闭时停止，系统任务参数不包含凭据。鸿蒙在[调度扩展](host/entry/src/main/ets/entryability/DeferredWork.ets)回报系统发布结果。回执仅说明系统接口接受请求，实际锁屏显示、进程终止和设备调度仍待验证。

### 2026-12-20 课表导出、教材重试、公告和通知偏好

本轮 Android 调试编译与鸿蒙 ARM64 Kotlin 编译通过。离线检查合计 2,242 项通过，含共享模块 JVM 1,267 项、服务端 8 项、Android 7 项、鸿蒙 JVM 666 项、桥接 255 项、策略 39 项。下列定向测试已计入总数。例外清单仍为 3 条。未重新链接 HAP，未做设备验收，路由分类维持原判。

- Schedule 在分享前复核取消状态、账号、学期和开学日期，节假日查询失败只回退缓存。壁纸保留同名异时和晚间日程。离线 [导出](../feature/schedule/src/jvmTest/kotlin/com/xjtu/toolbox/schedule/ScheduleExportTest.kt) 8 项和 [壁纸](../feature/schedule/src/jvmTest/kotlin/com/xjtu/toolbox/schedule/ScheduleWallpaperTest.kt) 4 项通过。系统分享和壁纸查看器仍需设备验证。
- Jiaocai1Reader 重试沿用阅读页码，保存进度失败不打断阅读，清缓存后丢弃过期预取结果。[共享阅读器测试](../feature/jiaocai/src/jvmTest/kotlin/com/xjtu/toolbox/jiaocai1/Jiaocai1ReaderViewModelTest.kt) 17 项通过。批注与伴读继续等插件方案。
- NoticeDetail 读取正文后按可见性和账号标记收纳已读，保留确认与关闭状态。公告订阅换源时清除旧展示与同步时间，保留各来源基线。[共享公告测试](../data/src/jvmTest/kotlin/com/xjtu/toolbox/bulletin/MobileBulletinsTest.kt) 12 项通过。应用内升级尚未接入。
- Settings 两端通过 [MobileNotificationPreferences](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/MobileNotificationPreferences.kt) 排列通知、动态日程、日历、后台检查和社区偏好。社区订阅只进收纳。鸿蒙权限回执使此前发出的状态查询失效。
- [Android 的六类后台检查](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/notification/ReminderKind.kt) 在当次检查时尚未接通。后续授权与对应进度见上方校园后台提醒。

### 2026-12-20 网关登录前页、首页离线摘要和社区消息

- Browser 两端共用 [BrowserContinuation](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/webvpn/BrowserContinuation.kt)。普通校内 HTTPS 网页遇到网关登录前页时，最多两次尝试进入原统一认证。Android 在主框架请求时判断，鸿蒙等已知 GET 的主文档成功结束后判断。插件、外站、演示模式和受控页面不启用此操作。主文档失败、迟到事件不能消费后续订单地址。不新增凭据来源。实际网关重定向和过期会话待验证。
- Main 按账号保存校车、空教室、校历、黄页和教务通知五类公开摘要，恢复时沿用共享有效期。显式清理同时使旧轮次失效，保留登录源记录。访客与独立 GitHub 数据不写入该分区。
- Agent 两个配置入口共用保存流程。每次读取及保存固定使用同一账号分区，同内容的两次工具请求仍分别确认。鸿蒙继续以安全库保存地址与密钥，未扩大可发送的字段。
- Community 与 CommunityPost 对两路查询各自识别回复、提及并去重。单独关闭一个开关不会丢弃另一类已返回的消息。回复成功后按节点 ID 定位，主楼和楼中楼可分别重试。离线合成测试覆盖登录代次、锁库、迟到请求、附件来源及回复定位。真实 GitHub 授权、系统后台投递、点赞、发帖与图片渲染仍待验证。
- 最终离线复跑通过 2,192 项，其中根工程选定 JVM 1,220 项、服务端 8 项、Android 单测 7 项、鸿蒙 JVM 663 项、桥接 255 项、策略与审批边界 39 项。Android Debug Kotlin、鸿蒙 ARM64 Kotlin、独立 ArkTS 编译通过。复核确认空来源列表的插件也不能启用普通页面的自动登录。例外清单维持 3 条。未重链 HAP，HDC 无设备，实际页面与跨进程恢复仍待验。

### 2026-12-20 缓存清理、写请求保护和思源批量下载

- Settings 和 Schedule 共用 [缓存入口](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/MobileCachePreference.kt) 与[文件遍历](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/AppCacheFiles.kt)。按可重建内容计量，显示值不代表文件系统实际回收空间。鸿蒙当前账号的课表和思源快照同时清理行存储和迁移前副本，成绩按会话清理。保留自建课程、忽略状态、凭据、下载原件和其他账号的在线教材。公共楼层图和本地 PDF 渲染图可以重新生成。Android 保留更新包、导出交接目录、导入中的插件包和临时文件。
- Venue 和 SsActivity 共用请求重放限制。登录过期或重定向时，取消订单、报名、撤回和签到等写操作不会自动重发。真实站点响应与订单回跳待验。
- Lms 共用批次收集、回放去重、重名处理和失败反馈。Agent 的系统分享回调有超时和失效检查，保留用户确认发送。系统文件选择器、切号、冷启动分享和跨进程清理仍需设备验证。
- 离线通过 2,160 项，含根工程选定 JVM 1,189 项、Android 单测 7 项、服务端 8 项、鸿蒙 JVM 663 项、桥接 254 项和策略 39 项。缓存回归覆盖已标删除的旧快照、在线教材账号分区、符号链接和分享中的文件。Android Debug Kotlin、鸿蒙 ARM64 Kotlin、独立 ArkTS 编译通过，未重链或打包，HDC 未连接设备。例外清单仍为 3 条。
- 上述改动保留原路由等级。教材插件和通用执行器等待生态方案。

### 2026-12-20 系统分享、社区外链和已有会话预热

- [分享文字规则](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/nav/SharedMaterialText.kt)统一去重、分段与 30,000 字符上限。鸿蒙分享仅接收文字和链接，深链形状的分享内容仍进草稿。系统读材料前绑定接收代次，读取完成、原生解码及分派时复核。冷启动绑定首次恢复的会话，网页占用期间连续分享按接收顺序处理。新导航会取消未读完的旧分享。收件箱最多保留 30 条，7 天过期，鸿蒙访客不落盘。
- [收件箱提交](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentShareStore.kt)成功后才打开面板。Android 分享与拖入复用同一接收逻辑，切号、取消或保存失败释放本次未提交的附件。未增加鸿蒙图片接收、自动发送或模型数据权限。
- [社区帖子](../feature/community/src/commonMain/kotlin/com/xjtu/toolbox/community/CommunityScreen.kt)区分明确的浏览器操作和正文内链接。点「在浏览器打开」不再重复加载当前帖，带评论锚点的地址保持完整，切换 GitHub 账号后旧回调失效。
- [前台会话预热](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/MobileHomeSessionWarmup.kt)共用底栏站点顺序、前台 10 分钟间隔和常用站点前四名。Ktor 目前只验证已有登录和对应票据的智慧社区、电子凭证，5 分钟内不重复验证。不会为此发起登录、要求验证码、跟随重定向或向浏览器交接票据。其他站点尚缺同等的单次验证方式。
- 离线通过 2,139 项，含选定模块 JVM 1,172 项、服务端 8 项、Android 6 项、鸿蒙 JVM 662 项、桥接 252 项、策略及审批边界 39 项。Android Debug、鸿蒙 ARM64 Kotlin 和独立 ArkTS 编译通过。新增两个原生入口使用独立 ARM64 导出样例验证签名，C++ 桥已编译成目标文件。未重新链接整包，未做设备回归。待实测连续分享、前后台中断、切号、真实站点会话与外部浏览器返回。本轮涉及的 Main、Agent、CommunityPost 均保留部分实现分类。

### 2026-12-20 浏览器、首页和通知恢复复核

- Android 和鸿蒙共用 [BrowserDocument](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserDocument.kt)。同源历史变更只更新操作地址，不据此重新加载或交接登录凭据。切页清除上一页标题，分享过滤占位标题和网关地址。鸿蒙把核验过的链接放进小岱可见草稿，用户手动发送。Android 仍能附带网页上下文，未计作完全对齐。
- 学业进度、体测的首页空结果处理已共用。学业进度首页只取培养方案与成绩，保留认证失效、切号和取消信号。热门站点预热仍需可靠的现有会话判定，未额外发起登录。
- 同类小课表实例按一次翻页的结果刷新，其他卡片不重放操作。动态通知设置保留待授权状态，返回后复核系统权限，登记失败允许重试。
- 本轮离线通过 2,115 项。根工程选定的 JVM 测试 1,162 项、服务端 8 项、鸿蒙 JVM 658 项、桥接 248 项、策略及审批边界 39 项。Android Debug Kotlin、鸿蒙 ARM64 Kotlin 和独立 ArkTS 编译通过。ArkTS 检查复用了前版原生库，未重新链接或打包。例外仍为 3 条。
- HDC 未列出设备。待实测网页历史回调、卡片多实例刷新、权限弹窗与重建恢复。下节的包及校验值属于前次构建。

### 2026-12-20 首页、课表卡片与通知开关

- 首页 17 个数据源的站点、有效期及适用账号规则在两端共用。[首页测试](../core/src/commonTest/kotlin/com/xjtu/toolbox/home/HomeFeedSpecTest.kt)核对目录适用范围和提前刷新条件。[课表卡片](tests/src/jvmTest/kotlin/ScheduleCardsTest.kt)覆盖跨日重置和翻页。[动态通知](../feature/settings/src/commonTest/kotlin/com/xjtu/toolbox/settings/DynamicScheduleControlsTest.kt)覆盖重复请求、取消、迟到回执、拒绝与保存失败。
- 13 个模块选定 JVM 用例 1,118 项、服务端 8 项、鸿蒙独立 JVM 656 项、桥接 244 项及策略检查 39 项通过。Android Debug Kotlin、鸿蒙 ARM64 Kotlin 编译及 HAP 校验通过。本次没有设备运行记录，真实权限弹窗、卡片更新和后台通知时序仍待验证。
- 本地未签名包 `harmony/build/artifacts/arm64-v8a/dzhz-arm64-v8a-unsigned.hap`，180,634,611 字节（172.27 MiB），SHA-256 `a329a063659cff8dc233803ba4d7a156c4c6b3aea8ef92d36a9fb5c88003f3dc`。此前两次链接进程退出码为 137，降低负载后重新链接成功。未扩大例外清单或系统权限。

### 通用平台接口与剩余业务接线

| 范围 | 双端实际调用 | 仍需单独维护的部分 |
| --- | --- | --- |
| 页面登记与跳转 | [共享页面目录](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt)由 Android AppNavHost 和共享 MobileApplication 使用，AppRouter 和 PhoneApp 均调用 openMobileRoute | PhoneApp 和 Android PageEnv 分别向 MobilePages 提供页面内容与数据源。若上游更改页面组装参数，鸿蒙可能仍需调整 |
| 首页 | AppHomeHost 和 PhoneApp 都使用 rememberMobileHome，余额缺失与负值区分、切号后停止统计共用 | 两端的数据提供者、前后台刷新与提醒触发仍需逐项核对 |
| 扫码与图书馆 | [共享扫码页](../core/src/commonMain/kotlin/com/xjtu/toolbox/qrlogin/MobileQrLoginScreen.kt) 过滤失效、重复、不可见回调。[共享导航](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileRouteEntry.kt) 放行后向当前窗口交接座位，地图可见且初始化完成时消费。固定底栏切换、返回和切号使旧请求失效。预约仍需确认 | Android 独立窗口负责向主窗口交接，鸿蒙使用现有相机与会话接口。小岱区域建议仍通过按会话校验的进程内信箱传递 |
| 小岱 | Android [AgentToolRegistry](../data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentTool.kt) 与鸿蒙的 AcademicToolSet 均通过 [AcademicQueries.executeOrNull](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/ReviewedAcademicTools.kt) 分发 23 项工具。两端共用成绩学期、考勤条数、校园卡区间与明细、体测年份、券状态、教材与黄页参数解析。[手机端模块注册](../core/src/commonMain/kotlin/com/xjtu/toolbox/agent/MobileAgentModules.kt)另接校车与学业进度，打开页面复用 agentOpenPage | 两端仍分别提供数据源及登录方式。Android 保留附件和演示账号能力，鸿蒙仅查当前图书馆校区，查询结果发往模型前逐次确认。上游新增工具如需新数据源，仍须分别接线 |
| 平台宿主 | [例外表](tests/policy/shell-exceptions.txt)保留 ArkUI 的 @Entry、@Component 与 Web | 检查脚本只覆盖指定模式，无法证明所有调用点同源。暂缓的执行器和系统受限功能另计 |

### 2026-12-20 分享草稿、下载播放与公告链接

项目 13 个模块 JVM 测试 1,105 项（含定向套件）、服务端 8 项、鸿蒙独立 JVM 654 项、桥接 244 项及策略检查 39 项通过。Android Debug Kotlin 和鸿蒙 ARM64 Kotlin 编译通过。未重打 HAP，未连接设备。真实系统分享、文件移除、回放启动与公告外链仍待验收。

- [共享会话](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentViewModel.kt)在首次发言前也能保留草稿。发送分享材料后点「新对话」可恢复未发文字、图片及上下文。外部提示不能覆盖未发内容。[回归测试](../feature/agent/src/jvmTest/kotlin/com/xjtu/toolbox/agent/AgentSessionLifecycleTest.kt)核对请求内容、切换历史、附件和迟到回调。草稿随会话留在内存，未扩展材料上传范围。
- 显式删除账号数据时，按保留选项处理材料。鸿蒙通过[通用快照锁](client/src/commonMain/kotlin/SnapshotTransaction.kt)清除指定分区，不依赖文件可解析。先清理该分区暂存和损坏副本，操作失败可重试。共享点击与资料保留规则没有移入平台层。
- [共享下载管理器](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/media/DownloadManager.kt)按点击行核对任务、路径、完成状态和文件长度。切换账号或离开页面后不再启动播放器。文件大小变化后只移除失败记录时，清理临时分片并保留正式文件。[回归测试](../feature/lms/src/commonTest/kotlin/com/xjtu/toolbox/media/DownloadManagerTest.kt)覆盖 100 字节变为 99 字节后拒绝播放、仅移除记录且保留原文件。目录说明区分系统另存位置和私有回放目录。
- 公告正文使用通用链接处理器，底部按钮沿用原静态链接策略。[社区后台检查](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/CommunityWatch.kt)和 Android 提醒流程共用账号资格判断。未扩大诊断、网络或系统权限。

### 分享材料与手账海报

- [共享材料库](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentShareStore.kt)负责上限、过期、编辑版本校验和附件清理。鸿蒙传入已有账号锁与临时存储。文字、链接按账号保存在应用私有目录，访客仅在内存中使用。个人资料库的选择与删号清理复用 [AccountPreferences](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/account/AccountPreferences.kt)。未增加联网或自动发送，未开放接收外部图片。
- [分享面板](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentShareSheet.kt)按当前宿主重新绑定，检查过期时间并在恢复时重读。复制或发送后刷新使用时间，连续 7 天未使用后失效。账号失效时不能用旧面板重建已删除的材料。过期清理在面板打开期间或下次访问时执行，没有常驻后台服务。
- 学期和年度手账的海报二维码沿用共享生成器。[打包脚本](tools/package.sh)将本次启动图标提供给 Compose，缺图时仍生成完整二维码。未新增专用桥接命令。系统分享冷启动、真机重开、低存储失败、海报扫码和导出仍待设备验证。

### 社区后台只读检查

- Android 和鸿蒙复用[两个独立开关](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/CommunityWatchPreferenceContent.kt)、[检查周期与收纳规则](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/CommunityWatch.kt)。沿用原设置键，默认均关闭。首次检查只建基线，关闭再开启时不补发历史。旧版游标无法确认账号归属，升级后每组校园账号和 GitHub 身份分别重建基线，首轮可见的未读动态也不会补发。选择删除校园账号及缓存时清理其全部社区游标，阻止清理期间发出的旧请求重建记录。保留其他账号的记录和用户开关。
- 鸿蒙复用系统延迟任务，每 4 小时尝试一次，系统可推迟执行。开关全关或退出账号时撤销登记，安全库暂时锁定时保留登记并跳过查询。独立进程的[只读入口](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/community/BackgroundCommunityReader.kt)从安全库重新核实 GitHub 登录状态，仅向原社区读取动态。任务参数不含账号或令牌，结果仅写入对应的校园账号收纳，无系统通知、模型调用或新增权限。
- [共享用例](../data/src/jvmTest/kotlin/com/xjtu/toolbox/notification/CommunityWatchTest.kt)覆盖独立基线、201 条历史、重复投递、切号、关闭重开、取消和写入失败。[后台会话](tests/src/jvmTest/kotlin/BackgroundCommunityReaderTest.kt)覆盖锁库、替换令牌、过期响应和取消。[调度桥](tests/bridge/deferred-work.test.mjs)验证两类任务独立撤销和空结果不通知。待验证鸿蒙系统实际唤醒、锁屏安全库、重启和返回前台刷新。若两次校验间退出并以完全相同的用户名和令牌重登，独立进程无法识别这次切换。

### 本轮验证范围

- 2026-12-20 小岱形象和体育页共用后，13 个模块选定 JVM 测试 1,113 项、服务端 8 项、桥接 244 项、薄壳和审批边界 39 项通过。覆盖[形象偏好](../feature/agent/src/jvmTest/kotlin/com/xjtu/toolbox/agent/PidaiAppearanceTest.kt)、[轻触回应](../feature/agent/src/commonTest/kotlin/com/xjtu/toolbox/agent/PidaiPokeStateTest.kt)、[体育会话](../data/src/commonTest/kotlin/com/xjtu/toolbox/sports/MobileFitnessPageTest.kt)和[成绩并发回写](../core/src/commonTest/kotlin/com/xjtu/toolbox/sports/FitnessSummaryTest.kt)。Android Debug Kotlin 和鸿蒙 ARM64 Kotlin 编译通过。本次未重打包，HDC 无连接目标，仍待验证形象切换、视线、连续轻触和真实体测成绩刷新。两条路由仍按部分实现统计。

- 2026-12-20 分享收件箱与海报更新后，12 个模块选定 JVM 测试 1,014 项通过，含[材料存储](../feature/agent/src/jvmTest/kotlin/com/xjtu/toolbox/agent/AgentShareStoreTest.kt) 11 项、[手账海报](../data/src/jvmTest/kotlin/com/xjtu/toolbox/termreport/ReportPosterTest.kt) 2 项。另有服务端 8 项、Python 42 项通过。Android Debug Kotlin、鸿蒙 ARM64 Kotlin 编译和未签名 HAP 组装通过。包内海报与启动图标逐字节相同。产物 180,118,387 字节，SHA-256 为 `66ded8c65787d0f9eb20a5756074fb3c53302d8522a610449f24fe2c0454f89d`。本轮没有安装到设备或使用真实账号。

- 2026-12-20 社区后台检查更新后，12 个模块选定 JVM 测试 1,004 项、服务端 8 项、鸿蒙独立 JVM 650 项、桌面账号 9 项、Node 桥接 244 项和薄壳与审批边界 39 项通过。桌面也使用共享检查，已同步验证删号不会清除其他账号的基线。Android Debug Kotlin 与鸿蒙 ARM64 Kotlin 编译通过。HDC 未列出设备，未使用真实账号或验证系统调度。

- 2026-12-20 扫码回归覆盖离线和无账号拒绝、同账号重新登录、不同窗口、地图恢复、固定底栏返回及重复帧。[6 项导航测试](../core/src/commonTest/kotlin/com/xjtu/toolbox/qrlogin/SeatScanNavigationTest.kt)包含在选定模块的 996 项 JVM 测试内。图书馆两项预览用合成座位补跑，输出 7 张图片，未使用校方账号。服务端 8 项、薄壳和审批边界 39 项通过。Android 调试版 Kotlin 与鸿蒙 ARM64 Kotlin 编译通过。仍需在设备验证权限弹窗、取景、独立窗口交接及实际预约确认。
- 2026-12-20 小岱工具、首页余额和思源回放修复后，项目 JVM 回归 931 项通过（11 个模块，含定向套件），鸿蒙独立 JVM 643 项通过。Android Debug Kotlin 和鸿蒙 ARM64 Kotlin 编译通过，薄壳策略 31 项、审批边界 8 项通过。覆盖[模块注册与切号](../core/src/commonTest/kotlin/com/xjtu/toolbox/agent/MobileAgentModulesTest.kt)、[首问跳页与页面替换](../feature/agent/src/jvmTest/kotlin/com/xjtu/toolbox/agent/AgentSessionLifecycleTest.kt)、[首页切号](../core/src/commonTest/kotlin/com/xjtu/toolbox/home/HomeAccountSwitchTest.kt)及[回放跳转](tests/src/jvmTest/kotlin/LmsReplayTransferTest.kt)。本轮未重新打包或上设备。

- 撤回内置插件后的历史快照（官方服务复核之前），按源码核对的 58 条路由中，排除插件相关 5 条，其余 53 条为完整对齐 4 条、等效替代 34 条、部分 14 条、未验 1 条。最后一条为官方服务。设备验收单独统计。
- 首页、日程、小岱、社区、浏览器、思源、教材及通用插件接口变更后，9 个项目模块 JVM 测试 791 项、鸿蒙独立 JVM 套件 612 项、Node 桥接 225 项、薄壳和审批边界测试 39 项通过。Android Debug Kotlin、鸿蒙 ARM64 Kotlin 与 ArkTS 分别编译通过。流解析抽取后另跑共享传输 17 项通过，JVM 合计 1,420 项。以上未验证整包安装或系统投递。

### 小岱只读查询与发送确认

- 2026-12-20 本轮 JVM 回归通过 544 项（小岱 238、设置 51、数据 173、场馆 10、社区 38、共享模型和数据定向 34），另有鸿蒙独立 JVM 640 项通过。其中[工具确认](../feature/agent/src/jvmTest/kotlin/com/xjtu/toolbox/agent/ReviewedAcademicToolsTest.kt)覆盖无确认人、拒绝、同意、确认时切号、拒绝将结果回传模型；[场馆](../feature/campus/src/jvmTest/kotlin/com/xjtu/toolbox/venue/VenueBrowserReturnTest.kt)覆盖翻页返回及迟到回调；[社区](tests/src/jvmTest/kotlin/GithubCommunityTest.kt)覆盖同名重登、旧请求和附件边界。仅使用合成数据，未连接真实服务。
- 2026-12-20 双端工具分发回归通过。[共享分发测试](../feature/agent/src/jvmTest/kotlin/com/xjtu/toolbox/agent/ReviewedAcademicToolsTest.kt)覆盖默认参数、未绑定工具、切号、登录失效和取消。后三种情况均在发起第二次模型请求之前中止。选定模块 JVM 测试 939 项、服务端 ServeAgentToolsTest 8 项、薄壳及审批边界 39 项通过，Android 调试版 Kotlin 和鸿蒙 ARM64 Kotlin 编译通过。未用真实模型、账号或设备验证本次改动。
- 登录后聊天页最多提供 28 项工具。原 23 项加上校车、学业进度、校园地图、第二课堂及前台跳转。校车与学业进度由 [CompositeAgentTools](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/agent/CompositeAgentTools.kt) 组合，发送前与其他工具共用账号检查和逐次预览。学业查询可以静默更新站点票据，使用已绑定账号的课程抵扣，过滤嵌套身份字段，不能提交教务重算。[打开功能页](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentShared.kt)按共享服务目录匹配别名，不接受任意网址。聊天页离开、切换会话或宿主未恢复时拒绝跳转，导航被拦截时不会报告已打开。
- 此前接入 23 项工具。[教师联系信息](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AdvisorContactQuery.kt)只取当前账号缓存中的公开字段。[设置](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentAppSettings.kt)共用六项读取、校验与修改规则，包含深色模式、系统取色、底栏风格、首页常用功能、启动页及网络模式。修改前和向模型回传结果前分两次确认。拒绝回传不会撤销已确认的本机修改。鸿蒙不提供 Android 更新线路设置。
- 此前接入校园卡、教师主页、学辅目录、思源课程与待办、思源活动详情，合计 21 项。学辅只查目录和文件信息。思源允许查询活动说明、提交内容和教师反馈，省略附件链接和正文中的网络地址，不下载文件、不提交作业、不标记已读。查询结果仍需逐次确认后才能发送给当前模型。未使用真实账号或模型验证。
- 图书馆查询保持只读。Android 跨校区查询会修改校方账号的校区，正常结束后尝试切回，中断时保留恢复记录。小岱在鸿蒙仅查询当前校区，未接入临时修改账号的操作。
- 21 项工具接线后，Android Debug Kotlin 与鸿蒙 ARM64 Kotlin 编译通过。JVM 共 488 项通过（小岱 233、设置 51、数据 173、共享模型与数据定向 31）。其中图书馆 5 项覆盖当前校区、未知校区、跨校区拒绝、取消与切号。薄壳策略检查通过。未验证整包和设备行为。
- 十六项工具接线后，Android Debug Kotlin、鸿蒙 ARM64 Kotlin 和 469 项 JVM 测试通过（小岱 219 项、设置 51 项、数据 168 项、共享模型与数据定向 31 项）。[图书馆并发回归](../shared/data/src/jvmTest/kotlin/com/xjtu/toolbox/library/LibraryPortableTest.kt)使用合成会话核验楼层查询顺序和静默读取边界。[考勤测试](../feature/agent/src/commonTest/kotlin/com/xjtu/toolbox/agent/AttendanceAgentQueryTest.kt)覆盖旧数据条数限制与空结果。尚未验证新版 HAP、真实模型或学校服务。

- [考勤](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AttendanceAgentQuery.kt)、[体测](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/FitnessAgentQuery.kt)、[加餐券](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/CouponAgentQuery.kt)及[图书馆](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/LibraryAgentQuery.kt)使用当前账号的静默读取。体测预览不附姓名和学号，查券不提供券码或领取操作。考勤统计包含学期汇总，最近记录受条数上限约束。考勤、通知及加餐券按查询条件隔离旧摘要，空列表覆盖旧内容。
- 图书馆读取本人预约、当前校区楼层和空座，平面图走原公开图片缓存。图书馆页面和小岱共用楼层选择锁。上游 d6bfb218 的 [AgentTool.kt](https://github.com/xjtu-dzhz/dzhz/blob/d6bfb218/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentTool.kt#L1001-L1066) 跨校区时会临时修改 [rplace](https://github.com/xjtu-dzhz/dzhz/blob/d6bfb218/shared/data/src/commonMain/kotlin/com/xjtu/toolbox/library/LibraryApi.kt#L269-L298) 并尝试恢复。鸿蒙小岱只查当前校区，其他校区提示用户去图书馆页切换。未授权自动修改校区，未提交预约、换座、签到或领券。

- 十二项工具接线后，Android Debug Kotlin、鸿蒙 ARM64 Kotlin 和薄壳策略检查通过。JVM 测试报告合计 1,074 项通过，含小岱 198 项、设置 51 项、数据 168 项、共享定向 19 项及鸿蒙 638 项。增量编译曾在 NotificationSource 处失败，重编 data 的 JVM 及 Android 模块后，常规离线命令复跑成功。尚未重新生成 HAP，未接真实账号、模型或设备。

- [空教室](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/RoomAgentQueries.kt)按现有数据源区分课表与实时占用。本阶段只接公开课表，12 月 21 日已补智慧教室实时占用，仍不请求定位。[全校开课](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/SchoolCourseAgentQuery.kt)使用当前账号的静默教务会话，无筛选时不发起请求。[黄页](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/YellowPageAgentQuery.kt)与页面共用来源及缓存。
- [通知查询](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentNoticeQueries.kt)共用来源选择、站内搜索、摘要及卡片。默认按本科或研究生身份和已有档案选择来源，鸿蒙缺档案时暂未从校园卡和一网通办补学院。最新列表按 6 秒限时，未返回的来源会标注。[缓存回归](../feature/agent/src/commonTest/kotlin/com/xjtu/toolbox/agent/AgentNoticeQueriesTest.kt)覆盖全部来源失败时仅复用同账号、同来源和同条数上限的旧列表。关键词搜索不复用列表缓存。搜索关键词会交给所查询站点；发送给模型前仍需预览确认。

- 扩展到八种工具后，Android Debug Kotlin 与鸿蒙 ARM64 Kotlin 均重新编译通过，项目 JVM 回归共 417 项通过（小岱 179 项、设置 51 项、数据 168 项及共享模块定向 19 项）。[工具测试](../feature/agent/src/jvmTest/kotlin/com/xjtu/toolbox/agent/ReviewedAcademicToolsTest.kt)覆盖三种协议先检索再调用教材工具、拒绝上传、没有数据源时不宣告能力。测试使用合成响应，尚未打包验证此次增量。

- 2026-12-20 首批三种查询离线集成通过。Android Debug Kotlin、鸿蒙 ARM64 Kotlin 与 ArkTS 编译成功。项目 JVM 403 项（含共享模型与数据定向测试）、鸿蒙 JVM 637 项、Node 桥接 243 项通过。统计覆盖本轮多模块改动，未以旧 HAP 代替新版设备验收。

- [共享工具](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/ReviewedAcademicTools.kt)从现有工具目录按实际能力提供课表、考试、成绩、校历、教材清单、空教室、全校开课、校园黄页、辅导员及班主任公开联系方式、应用设置、校内通知、考勤、体测、加餐券、图书馆、校园卡、教师主页、学辅目录、思源课程与待办、思源活动详情、校车、学业进度、校园指南、应用指南和计算器。校历使用公开学期信息和作息，教材只读清单，不读书页或批注。两端共用站点限流分组。应用指南按可用工具和共享服务目录生成，避免把 Android 语音发送规则用于其他宿主。仅已提交的登录会话提供数据源。访客、推送标签请求和后台任务不具备这组工具。未开放自动写入、插件执行或额外权限。
- [课表和考试](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/ScheduleAgentQueries.kt)沿用共享格式。课表读账号缓存、自建日程和调课附注，鸿蒙暂未附加系统日历或思源链接。考试按教务默认学期查询，在线空表不回退。普通失败或离线时标明缓存来源，取消或切号不回退。[成绩](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentGrades.kt)复用教务报表、学期筛选、学分加权和舍入规则。
- 每次请求携带工具结果时显示本轮将发送的内容、模型和服务地址。拒绝即中断。工具消息仅在当前轮使用，已批准结果生成的回复留在本地，重开会话、切换服务商时也不随新问题自动发送。小岱首屏从课表页同一份缓存取数，不把摘要加入模型请求。
- [请求验证](../feature/agent/src/jvmTest/kotlin/com/xjtu/toolbox/agent/ReviewedAcademicToolsTest.kt)、[会话回归](../feature/agent/src/jvmTest/kotlin/com/xjtu/toolbox/agent/AgentSessionLifecycleTest.kt)与[传输模拟](tests/src/jvmTest/kotlin/KtorAgentWireTest.kt)使用合成数据。真实模型、校方数据和鸿蒙设备交互仍待验证。
- 同轮修正首页补缓存覆盖课表页较新考试或教材、网页选件取消后交给旧页面的问题。移动端设置共用[系统转场开关](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/SeamlessPreference.kt)。独立 ArkUI 动画仍暂缓。

### 自建待办提醒与通知内容

- 2026-12-20 离线复核。13 个模块的 JVM 用例 1,002 项（含 shared/data 定向 37 项和待办 9 项），鸿蒙独立 JVM 635 项，共 1,637 项通过，不与前轮累加。Node 桥接 241 项、薄壳和审批边界 39 项通过。Android Debug Kotlin、鸿蒙 ARM64 Kotlin 与 ArkTS 编译通过。例外清单未改。这一轮没有生成正式安装包。

- 两端沿用 `SelfTodoRules.reminderAt` 和[同一份文案](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/SelfTodoReminderPlan.kt)。Android 保留执行时读取待办。鸿蒙需提前交给系统，锁屏可能显示标题、重要程度及截止提示。内容或重要程度改变后重新同步。未新增权限。
- [共享调度](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/SelfTodoReminderBatch.kt)按账号、待办和截止时间生成不含明文标识的键。登记和投递分别记账。完成、删除、退出和切号请求撤销，恢复同一账号保留已投递回执。读取失败不把空集合交给系统。鸿蒙[宿主](host/entry/src/main/ets/pages/PluginNotice.ets)仅处理定时登记、通知和撤销，点击目标由共享层提供。
- 在 API 26 空白模拟器上使用[独立探针](tests/device/reminder/README.md)和两个合成账号。两轮即时通知均只投递一次，重复同步和手动清除后未重发。切号清空通知和回执。4 次未来定时登记均返回 [1700002](https://developer.huawei.com/consumer/cn/doc/harmonyos-references/errorcode-reminderagentmanager/)，该环境没有可用登记额度。探针已卸载。未验证正式包、锁屏定时触发、未来提醒撤销或真机。
- 撤销最后一条提醒连续失败时提示仍可能收到旧提醒。拒绝登记后提示限制，在前台且未过截止时间时按共享规则尝试补发。[桥接模拟](tests/bridge/plugin-reminder.test.mjs)覆盖拒绝后补发与去重，[共享测试](../data/src/jvmTest/kotlin/com/xjtu/toolbox/notification/SelfTodoReminderPlanTest.kt)覆盖部分成功、重试、过期回执和账号变化。模拟结果与上述系统探针分开记录。
- 小岱标签请求沿用配置的三种模型协议，仍需主动开启，仅传最多五条通知的标题、来源和分类。校园卡视图模型按账号和代次校验返回值，社区列表和帖子详情按 GitHub 登录代次隔离。浏览器主文档失败时阻止后续跳转，同一地址连续重载的回调顺序仍待设备核对。

### 小岱配置与账号隔离

- 本轮更新后，12 个项目模块 JVM 回归共 942 项（含 shared/data 的 37 项定向用例），鸿蒙 JVM 套件 630 项，合计 1,572 项通过。与上一轮有重叠，不累加。会话测试改用每个用例独立的写盘队列，6 项连续复跑 10 轮通过，产品继续使用原有共用串行队列。Android Debug 和鸿蒙 ARM64 Kotlin 编译、39 项薄壳和审批边界检查通过。

- 已登录账号用 [SecureAgentConfig](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/SecureAgentConfig.kt) 复用共享配置格式。服务地址、模型选项和对应密钥在独立安全库分区一起发布。只改服务商、助手名或思考选项也会保存。语音开关和离线偏好沿用按账号隔离的普通设置。访客、演示账号的模型配置不落盘。
- 共享面板更换服务商或自定义地址时清除内置输入框中的旧密钥，并忽略旧模型列表请求。退出面板前再次检查账号和会话。安全库读取失败时阻止覆盖，写入失败显示提示，不将密钥转存普通文件。未启用校园工具或 MCP。
- 删除账号前严格核对账号表。即使选择保留普通缓存，也按账号清理安全库根记录和两组分片。安全库拒绝清理时保留账号供重试。两次存储操作无法跨分区原子提交，若密钥已清理而之后账号表提交失败，仍保留的账号需要重新填写密钥。
- [配置回归](tests/src/jvmTest/kotlin/SecureAgentConfigTest.kt)、[分片回归](tests/src/jvmTest/kotlin/AssetPartitionTest.kt)及[删号回归](tests/src/jvmTest/kotlin/KtorAccountsTest.kt)覆盖锁库、写入失败、双账号、损坏记录和重试。API 26 空白模拟器上的[独立 Asset 探针](tests/device/asset/probe.c)先验证了 103、114、115 字节别名、1023 字节内容、覆盖和分组删除。随后完成两轮写入、强制停止、重新启动和读回，每轮两个合成账号的两个根记录和四个分片共 3,104 字节逐字节一致，删除一方未影响另一方。仅验证系统原生接口，未验证产品冷启、设备重启或真机。

## 2026-12-20 原生存储与页面回归

- 在 API 26 隔离模拟器中，旧的库级事务写入后用独立读连接查询，提交前读不到新行。两个连接各执行 20 次累加，一轮只保留了 2 次。新版使用同一个原生事务对象执行查询和更新。缺少事务对象的旧接口按数据库文件串行写入，由共享存储层合并事务内尚未提交的变更。新增的 10 个系统符号已核对为弱引用。
- [独立无权限测试包](tests/device/rdb/README.md)回放共享存储生成的合成 SQL，覆盖两批九类数据。原生事务 327 步、强制旧接口 319 步分别通过，各含 9 次重开和 8 次回滚。双线程各加 20 次，两条路径最终均为 40。测试包已卸载。日志、输入和校验清单在本地 `harmony/build/verified/rdb-20261220/validated/`。这次只验证原生绑定与合成数据，仍需旧系统、跨进程竞争、整包升级及真机性能回归。
- 混合写入先暂存文件，再提交数据库，最后替换旧文件。提交失败会保留原文件。提交后进程退出或替换失败仍可能使两个介质版本不同，不能保证跨介质原子提交。
- JVM 回归通过 harmony/tests 606 项、feature/agent 146 项、data 156 项。Android Debug 和鸿蒙 ARM64 Kotlin 编译通过，39 项策略测试通过。本批未重新链接主应用 HAP。切换会话时隔离草稿及迟到回调，团报返回按可见性刷新。实际学校网页提交和模型服务中断仍待验。

## 2026-12-20 插件宿主能力复用

- [插件能力表](PLUGIN_COMPATIBILITY.md#插件与通用平台接口)区分宿主内部接口和第三方作者可以直接使用的 SDK。[共享宿主接口](../core/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginHostBindings.kt)保留私有存储、提醒、应用内静默和生命周期映射。已撤回内置番茄钟，当前没有注册具体代码插件，也没有执行器。双插件隔离测试使用合成数据，另覆盖平台清理失败时仍移除卸载数据、并让旧会话失效。
- 网页插件校验受可见性和安装记录约束。离开时清理隐私浏览器，拒绝旧实例回调。临时返回地址只留在当前账号内存，按同一页面实例和同一安装记录恢复，过滤认证跳转。此机制不恢复表单或滚动位置。
- PluginWeb 从等效替代改为部分实现。WebVPN 地址转换不能证明已完成会话预热。未扩大第三方登录、脚本或工具权限。两次校验间停用、替换、跨页和同源隔离仍需设备回归。
- 离线回归通过 core 120 项、feature/webvpn 18 项、harmony/tests 598 项 JVM 测试，另通过 219 项 Node 桥接测试、39 项策略测试和薄壳检查。Android Debug Kotlin、鸿蒙 ARM64 Kotlin 和 ArkTS 分别编译通过。此批未重新链接主应用 HAP，未做真机验证。
- API 26 CalendarGuest 的无权限独立测试包复用当前 `bindSession` 和 `clearSession`。测试包在断网 ArkWeb 中本地响应同一 HTTPS 来源的两次请求。第一个页面可读回自己写入的 Cookie 和 localStorage，销毁并清理后第二页均读不到。通过 `pushState` 进入 `/detail#one` 再切到 `#two`，系统历史回调均返回新地址。仅用 loadData 时回调返回 data 地址，因此本次用本地拦截响应验证。测试包已卸载，本地证据在 `harmony/build/verified/plugin-probe-20261220/`。真实网页登录、整包导航恢复、停用与升级竞态仍待设备验证。

## 2026-12-20 通用窗口属性

- 共用 [LocalWindowCornerRadiusPx](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/platform/WindowCorners.kt) 提供适用于当前窗口的物理圆角，单位 px，所有 Compose 组件均可读取。两端 [MobileNavDisplay](../core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileNavDisplay.kt) 使用同一属性处理入场、返回和覆盖层。Android 保留原有系统读取及资源回退。
- 本机 MIUIX 的 Skiko 实现返回固定 0.dp。获准使用 [系统窗口适配](host/entry/src/main/ets/pages/WindowCorners.ets) 补齐该值。API 23 起仅在窗口覆盖完整显示屏时取最大有效半径，分屏、系统未提供数据或失败时为 0。随显示屏、窗口和前后台事件更新，后台及销毁解绑，不增加权限。后续 MIUIX 若可直接提供该值，复核分屏和旋转后移除重复绑定。
- 215 项 Node 桥接测试通过，含旧系统、显示屏切换、乱序旋转、无圆角和解绑。薄壳与审批边界检查 39 项通过。折叠屏、真实手势和整包的视觉贴合仍待设备核验。

API 26 访客模拟器使用独立无权限 ArkTS 测试包，直接编译本分支的 WindowCorners.ets。冷启动、前后台切换、强停重开均读到 4 个圆角，桥接值与系统最大值均为 133 px。竖屏 1316×2832、横屏 2832×1316、再回竖屏，稳定后每次都是 133 px。旋转过程中有重新发布，未测逐帧动画。分屏仅有 Node 模拟。测试包已卸载。

本轮窗口、导航和首页变更已通过 Android 调试编译及 ARM64 未签名 HAP 构建与校验。产物位于本地 `harmony/build/verified/window-20261220/`，177,977,629 字节，SHA-256 `3aa21a15a22626ee9c6fe02a87307cbcabf4811ae1d6f2e36d220a85e278311f`。模拟器验证不覆盖该整包。

## 2026-12-20 导航和首页行为复核

本次离线复核通过项目 13 个模块 JVM 测试 1,101 项（含定向套件）、服务端工具测试 8 项、鸿蒙独立 JVM 测试 651 项、桥接测试 244 项、薄壳与审批边界测试 39 项。Android Debug Kotlin 和鸿蒙 ARM64 Kotlin 编译通过。未重打 HAP，未连接设备。

- Android 和鸿蒙共用 [系统通知落点及已读规则](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/inbox/InboxRoutes.kt)。可信单条公告点击只标记对应链接，汇总页不批量标记。鸿蒙在消费一次性引用后复核当前会话，按原账号写入。外部深链和桌面卡片不触发这次写入。[隔离测试](../shared/navigation/src/jvmTest/kotlin/com/xjtu/toolbox/inbox/NotificationLaunchTest.kt)覆盖重复点击、汇总页及其他账号。
- [页面返回](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MainTabState.kt)先尝试退出详情，栈空才选首页。系统返回的历史和退出规则保持独立。鸿蒙首页手账和报告页通过同一个归档接口查询年度及学期记录，首页不再自行判断文件名。
- [刷新策略](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeRefreshPolicy.kt)区分中止整轮、跳过站点和普通失败重试。两端用相同的 5 分钟近期验证窗口决定是否允许提前刷新。鸿蒙记录每个会话登录成功的单调时间，Android 还会在探活通过后更新时间。无额外网络探测。两端在图书馆有待办时采用 2 分钟间隔，否则为 10 分钟，读取间隔失败时沿用默认值。
- [首页刷新状态](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeRefreshState.kt)按账号保存刷新时间戳，共用 Android 既有键名，删除账号数据时清理。旧会话不能回写，重建时没有可展示摘要则忽略旧戳。没有新增个人摘要落盘。冷启动首屏、系统通知实际点击和不同站点的认证续期仍待设备及真实服务验证。

- [证明材料](../data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt)的校方链接在没有可交接的会话时仍交给普通路由作账号与网络检查。学信网、四六级和原生成绩单不借用校方网页凭据。固定到底栏的校内证明、活动团报和场馆订单共用当前可见路由检查，覆盖切页及同路由的详情页。[入口测试](../data/src/jvmTest/kotlin/com/xjtu/toolbox/nav/SchoolBrowserEntryTest.kt) 4 项通过。
- 学期手账借用其他页面时两端均以 `asPage` 进入。[导航测试](../core/src/commonTest/kotlin/com/xjtu/toolbox/main/MobileNavigationTest.kt) 覆盖把校园卡、体育固定到底栏后的返回栈。补齐数据后报告的实际刷新仍待设备验收。
- 两端首页成绩调用 [loadScoreHome](../core/src/commonMain/kotlin/com/xjtu/toolbox/home/MobileHomeAccountStats.kt)。普通查询失败与空成绩均清除旧摘要并按一小时退避。切号和取消中断读取，详情页较新结果优先。核心模块 JVM 115 项通过，其中包含上述导航回归，未重复累加。

## 2026-12-20 站点规则复用复查

- 原来的 Ktor 通用请求入口从 URL 推断业务站点，生产中只剩思源调用。现已删除这个分发分支。思源在当前账号会话上明确调用 `requestLms`，拒绝其他来源。Android 和鸿蒙都通过 [LmsOverview](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsCourseCatalog.kt) 组装课程与待办请求，区分 GET、空正文 POST 和非空 JSON。
- 两端沿用同一份 WebVPN 网关地址、CAS 认证路径、OAuth 入口和移动教务回跳解析。场馆、图书馆、体测和考勤的请求构造或响应判定分别由共享代码提供。场馆回跳按业务地址解析，经 HTTPS 网关发送。读取失效可续登，写请求不自动重发。
- 仍需分别维护 OkHttp 和 Ktor 的会话绑定、重定向限制和 Cookie 容器。页面回调仍有平台差异。普通网页插件继续走原验包流程。DEX 页面和工具均未实现。

## 2026-12-20 全站 WebVPN 分站核对

Android 的 19 个内置站点中，8 个默认跟随网络，11 个仅在打开「校外全部经 WebVPN」后跟随。强制直连时，该开关本身不会要求走网关。两端共用 [跟随条件](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/auth/AccessMode.kt)。鸿蒙账号会话同时记录连接模式和开关，单独改变其中任一项都会令旧账号会话失效。

| 范围 | 当前状态 |
| --- | --- |
| 考勤、快速考勤、评教、智慧社区 | [Ktor 会话](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/auth/CampusSession.kt)共用网关创建、选路和取消逻辑。各站单独限制登录来源、表单及请求方法。考勤两入口共享考勤会话。评教与智慧社区跟随共享实验开关 |
| 教材、智慧教室 | 既有网络切换路径。旧教材保留原有独立访问限制 |
| 教务、移动教务、一网通办、思源、加餐券、电子凭证、校园卡、体育 | 已接共享实验开关。登录和后续业务请求沿用同一账号的站点连接，官方服务目录的网页选路与一网通办原生请求分开核验 |
| 场馆、图书馆、个人信息、研究生评教、研究生管理 | 场馆只经 HTTPS 网关，图书馆固定网关，个人信息直连。后两项未发现对应独立 Ktor 会话，需按实际上游入口核验 |

**共享设置与适配边界。** 移除 PhoneApp 的服务名单及隐藏开关逻辑，沿用共享设置的实验开关和默认值。Android 与 Ktor 读取 LoginType 的默认选路。教务、体育和思源的请求构造与校验分别复用 JwxtEndpoint、FitnessEndpoint 和 LmsPath。Ktor 仍单独绑定站点登录、回跳来源和允许的请求头，尚未与 Android 共用完整会话实现。

同一账号的站点可以复用由网关登录页设置的安全根路径票据，业务 Cookie 继续逐站隔离。学校实际网关是否按该格式签发、能否只认证一次仍待实测。智慧社区真实 OAuth 回跳路径和动态封面地址缺少校方样本，未知来源不放行。未使用真实账号、提交问卷或报名。

- [团报入口](../data/src/jvmTest/kotlin/com/xjtu/toolbox/nav/SchoolBrowserEntryTest.kt)按用户点击的操作分流。普通打开和附件报名不交接凭证。智慧社区会话已走网关时，仅向网关交接活动详情的临时网关票据。活动类型由共享页面判定，单凭链接无法判断团报资格。
- [评教](tests/src/jvmTest/kotlin/QmsGatewayTest.kt)和[智慧社区](tests/src/jvmTest/kotlin/SsGatewayTest.kt)用模拟请求覆盖失效续登和写请求防重发。直连角色初始化遇重定向停止，探活遇重定向返回失效，避免复用过期会话。
- Android 编译通过。共享数据层定向测试 256 项、校方浏览入口 2 项和浏览器目标 3 项测试通过。鸿蒙 JVM 回归 596 项通过，ARM64 Kotlin 编译通过，薄壳和审批边界检查 39 项通过。未签名 ARM64 HAP 已通过包校验和 SHA-256 复核，大小 177,952,575 字节，摘要 `9ab7218f480948ff44b2b6b028bea03688546f48905cd0e25c85fb54344270bb`。未验证校方站点和设备。

## 2026-12-20 场馆订单页登录与回跳

- 两端使用 [BrowserDestination](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserDestination.kt) 判断后续地址。只有相同访问方式的场馆首页加载完成才能继续打开原订单。网关首页、其他站点和认证回调均不触发。首页地址本身不能证明登录成功。
- 鸿蒙从原场馆页点击进入时，经 HTTPS WebVPN 访问登录页和订单页。仅从已登录的独立场馆会话读取网关临时票据，绑定当前账号和单次打开操作。缺少合规票据时保留网页登录，不从普通会话补取。网关到场馆仍为 HTTP。
- 离线 JVM 550 项通过，含 [地址与回跳 3 项](tests/src/jvmTest/kotlin/VenueBrowserTargetTest.kt) 和 [场馆传输 8 项](tests/src/jvmTest/kotlin/VenueTransportTest.kt)。Android 浏览器导航 12 项通过，鸿蒙 ARM64 Kotlin 编译、薄壳检查通过。仅使用合成数据，未发短信、下单或支付。下方目录版 HAP 早于这次改动，未包含本节实现。真实网页登录与回跳仍待验证。

## 2026-12-20 校方登录和目录返回

未签名 ARM64 HAP 位于本地 `harmony/build/verified/directory-20261220/`，177,646,007 字节，SHA-256 为 `16c930590a045e069d9335e508d2b121b64f295f7e65069e27d609489438bb7a`。首次链接时编译进程退出 137，串行重试后原生链接、ArkTS 打包、HAP 校验、解压完整性和哈希均通过。整包尚未安装验收。

- 按 APK 行为，用户点开三项校内证明或团报时，除目标站点已有票据外，只将已核实来源的 TGC 交给签发它的校方统一认证域。网站导航仅在点击校内链接后尝试刷新登录，共用扫码流程的互斥和有效期判断。目录页不接收校园凭据。预热失败时仍可使用目标网关合法会话。切号或网页关闭清理。既有官方服务只交接目标站点自己的合规 Cookie。
- [共享交接](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/account/BrowserSessionHandoff.kt)绑定精确网址、账号和一次消费。[宿主](host/entry/src/main/ets/pages/Index.ets)只写隐私会话。子页加载失败后可返回目录，同源页内跳转更新返回位置，切页和销毁使待处理点击失效。Android 浏览器 12 项单测通过。鸿蒙离线 JVM 546 项、桥接 213 项、日历模拟 17 项通过，Python 82 项通过、1 项跳过。
- **模拟器专项**　API 26 空白 CalendarGuest 运行无权限测试包，使用生产 `bindSession` 和 `clearSession` 原代码、本地 HTML 与合成 Cookie。签发域指定路径可读，业务域、其他路径及普通浏览器均不可读，清理后不可读。自动跳转和点击均为主框架 GET，前者 `isRequestGesture=false`，后者为 `true`。测试包、源码和结果保存在本地 `harmony/build/verified/directory-probe-20261220/`，已卸载并关闭模拟器。未连接校方服务，未验证真实免密、网页提交或整包返回行为。

## 回放恢复、网站导航与场馆认证

2026-12-20。回放恢复阶段的未签名 ARM64 包保存在本地 `harmony/build/verified/recovery-20261220/`，177,545,677 字节，SHA-256 为 `4acec03133a5c1653cc8d084b99d3b68a20bfab0aabf4eb34875aa83374ea90c`。该包通过原生库、HAP、ZIP 和哈希核对，早于以下三处修复。

- 两条历史任务引用同一路径时，删除旧记录不再等待另一条正在下载的任务，也不会删除共用文件。恢复流程及文件串行规则见 H12b。
- [网站导航](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserPreferences.kt)只接受可见目录中用户主动点击的校内 HTTPS 链接，排除重定向、表单提交及已知认证参数。原页面仍按同源限制，交给新的浏览器页面打开，不从目录导入登录凭据。需实测 ArkWeb 手势标识及返回目录。
- [场馆认证](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/auth/VenueOrigins.kt)沿用共享 CAS 短信发送与验证路径，限制请求方法与来源。离线使用合成请求，未发短信或提交订单。

本轮鸿蒙离线套件通过 541 项 JVM、211 项桥接和 17 项日历模拟。Python 检查通过 82 项、跳过 1 项。未计为设备验收。

## 网页下载与首页增量验证

2026-12-19 本地未签名 ARM64 HAP 位于 `harmony/build/verified/web-download-20261219/`，177,293,580 字节，SHA-256 为 `59a23e57f85c1bce20f0b2b19c0fe47d9bf9b39d4a79c7a3b02e5fe85b5b74d4`。原生库、HAP 校验、ZIP 完整性和 SHA-256 核对通过。鸿蒙 JVM 510 项、最终桥接 205 项、日历模拟 17 项通过，Python 82 项通过、1 项跳过。未以设备安装结果计数。

- [共享下载规则](../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserDownload.kt)决定文件名和提示。[ArkWeb 适配](host/entry/src/main/ets/pages/WebDownloads.ets)接收当前普通校内 HTTPS 页面的原始响应，同时只暂存一份，最多 512 MiB。API 24 起复核非空原始网址和来源页，较旧系统缺少这两项信息。无法据此证实每次发起都由用户点击，仍需用户确认系统另存。受控页面、普通静态页和插件不启用。清单指定的公开证明页仅可另存同源 HTTPS 附件。
- [文件交接](client/src/ohosMain/kotlin/WebStage.ohos.kt)检查文件头，已保存的文件归当前账号另存记录。模拟覆盖页面替换、隐藏、异步取消失败后迟到写入及文件校验。仍待实际 ArkWeb 核对一次性附件、下载后选择目录、取消和切号。
- 首页沿用共享分类和卡片顺序，补游客校历日期回退及常用电话明细。共享首页 4 个测试类共 24 项 JVM 回归通过。

## 校园网页与乐跑增量验证

本轮未签名 ARM64 HAP 位于本地 `harmony/build/verified/run-web-20261219/`，177,201,226 字节，SHA-256 为 `33ec0b76495af8c9df4fff26ec5a929e1e599ff0464a0ee0fd4af33b191152f5`。包内原生库、校验清单和 ZIP 完整性通过。鸿蒙 JVM 505 项、桥接 195 项、日历模拟 17 项通过。Python 常规检查通过 82 项。默认跳过的 MIUIX 生成与源码漂移测试已单独运行通过。薄壳例外仍为三项。模拟器仅验证隔离测试包，未对该 HAP 做全量设备验证。

- **2026-12-19 历史决定，已由当前常规包接线取代**　当时暂停鸿蒙实时乐跑并等待 Android [PR #1088](https://github.com/xjtu-dzhz/dzhz/pull/1088)。该 PR 已合入 dev `2f85cd6cd0`，等待条件现已解除。当前常规包状态见上方增量复核和[逐项审计](OFFLINE_ROUTE_AUDIT.md)，不再是“仅前台/默认关闭”的试验构建。
- [乐跑 #1065](https://github.com/xjtu-dzhz/dzhz/issues/1065) 的旧验证快照只接了前台定位。路由变化不证明开跑，因而当时未启动后台任务。后续共享信号与常规包映射已接入，当前是否允许后台租期由共享检测器和权限/租期检查共同决定。该旧模拟器记录中的本地网页在熄屏和切桌面期间均未收到定位回调；学校页面真实开跑、暂停、结束信号以及轨迹连续性仍未验证。
- API 26 空白模拟器的独立离线页测试中，系统允许定位，ArkWeb 收到授权。前台无有效定位，返回位置不可用和超时。后台计时器触发 13 次，成功定位回调 0 次。无法由此判断有定位源的设备能否在锁屏后继续记里程。测试没有读取坐标或提交跑步记录。
- 同一模拟器的本地 HTML 使用生产 [WebFiles](host/entry/src/main/ets/pages/WebFiles.ets) 通过系统选择器返回一份 9 字节合成文件，另一次取消触发网页取消事件。未测试真实上传。切号、替换页面、子框架和迟到回调由桥接模拟覆盖。
- 当时三项校内证明和团报仅按目标站点尝试交接，后续统一认证适配见上方 12 月 20 日记录。未把用户 ID 当作认证凭据。首页摘要、计时与校方入口三组定向 JVM 测试共 10 项通过。Android Debug Kotlin 编译及共享体育入口的 3 项 JVM 用例通过。Android 受控页面限制分享、外部打开及下载，防止转发带有登录参数的页面地址。

## Android 对齐复核与证据分级

[逐条审计](OFFLINE_ROUTE_AUDIT.md)基于 Android 源码和工作区。58 条路由有 4 条主要实现对齐、34 条使用平台替代、18 条部分实现、2 条未实现、单列未验 0 条。平台替代仍需核对是否独立维护了业务规则。此计数不代表整包验收通过。

### 去除插件后的差异范围

原清单扣除 Plugin、Plugins、PluginWeb、PluginTools、PluginDetail 五条后，53 条中有 4 条主要实现对齐、34 条平台替代、15 条部分对齐。教材阅读器的已列缺口仅是批注和伴读，按用户决定等通用插件方案确定后再做。扣除这两项后，另有 14 条路由存在非插件差异。

| 分组 | 路由 | 剩余内容 |
| --- | --- | --- |
| 校园网页 | SsActivity、Certificates、Venue、Browser | 站点会话、自动 WebVPN、附件交接、提交返回及支付回跳 |
| 首页、日程与后台 | Main、Schedule、Agent、Lms | 首页呈现与转场、系统日历安全删除、对话后台续跑、旧系统后台传输与恢复验收 |
| 设置和更新 | Settings、NoticeDetail | 全站网络策略、版本更新及安装、系统转场 |
| 实测或暂缓 | Community、CommunityPost、Fitness | 独立系统转场暂缓，实时乐跑锁屏待实测。社区真实账号交互仍待验 |
| 官方服务 | OfficialServices | 已接校方会话预热及离线搜索索引，需刷新后才可打开服务，真实站点免登、退出清理和跳转待验 |

按当前审计分组，前 10 条还有实现或验证工作，后 3 条主要等暂缓方案或上游改动。路由外另有 4 组部分实现、3 组未实现或暂缓、1 组待验（排除插件触发）。这 13 条是受影响的路由数量。多个页面共用网页和转场能力。桌面快捷方式、卡片、调试设置、后台任务等非路由能力另见[专项清单](OFFLINE_ROUTE_AUDIT.md#非路由入口与平台边界)，与路由有交叉。平台替代未经全量验收。

### 平台专项验证

| 事项 | 目前证据 | 下一步及边界 |
| --- | --- | --- |
| 日历主页及返回 | 502 项 JVM、180 项桥接、17 项日历模拟通过，Android 调试编译及无签名 ARM64 HAP 校验通过。日历包 176,619,248 字节，SHA-256 为 `5407309239f28cd9f2a606a230daa31b704b390a0c746a2adfba2484f7ce8589` | 空白模拟器仅验证隔离测试包，集成包仍待验。应用不会删除系统事件 |
| 课程实况与后台切换 | 模拟器专项可发布、更新和到期收起 | 正式应用权益、锁屏和后台准点切换仍待核实。倒计时到期不等于可在后台及时启动下一堂 |
| 桌面、联机及输入 | 七种卡片、BLE、离线识别分别见下方专项。星闪只在隔离宿主验证 | 待逐种安装、旋转、安全区、输入法、返回手势、长录音和中断。双机收发、一次扫码协商和 BLE 回退单列 |
| 下载与本机状态 | 锁屏运行授权、续传与 9 类 RDB 路径已有离线检查 | 旧系统没有同等后台时段保证。待设备锁屏、重开、切号、真实 RDB 并发及旧数据检查 |
| 系统入口 | 长按固定四项。深链、分享、扫码、相册及文件桥有合成检查 | 待冷启动接收、授权撤回和系统面板回执。无动态重排证据 |
| 认证与网页 | 官方服务按目标交接，三项校内证明、团报和网站导航的校内点击复用校方统一认证。普通网页不复用。乐跑接入共享起跑信号与通用定位租期 | H5 开跑/暂停/结束字段及锁屏里程仍待真实页面验收。网页插件独立认证、教材批注和伴读仍有缺口 |

### H17d 权限核对

2026-12-19，API 26.0.1 空白 CalendarGuest 使用独立 ArkTS 测试包。仅声明 `GET_DONOTDISTURB_STATE` 和 `ACCESS_NOTIFICATION_POLICY`，应用自身的两次 `checkAccessTokenSync` 都返回 0，`canIUse('SystemCapability.Applications.IntelligentScene')` 返回 true。[智能情景接口](https://developer.huawei.com/consumer/en/doc/harmonyos-references/js-apis-intelligentscene/)的 `isDoNotDisturbEnabled` 与 `isNotifyAllowedInDoNotDisturb` 均报 35200001（内部错误）。铃声模式查询返回 2。没有改音量、铃声或全局勿扰。探针已卸载，正式清单未增加这两项权限。

本机公开 SDK 中，前一权限供状态查询，后一权限出现在音量和铃声设置上。未找到普通应用可写全局勿扰且可靠恢复的接口。模拟器未复现卓易通的授权页面，无法确认其影响兼容环境还是系统。不能把 [Android 通知策略访问](https://developer.android.google.cn/reference/kotlin/android/app/NotificationManager?hl=en) 等同于鸿蒙全局写入能力。

### 智慧教室与项目故事 · 2026-12-19

最终增量已通过 ARM64 Kotlin 编译、530 项鸿蒙 JVM 测试、205 项桥接模拟和 17 项日历模拟。Python 检查通过 82 项，跳过 1 项。未新增薄壳例外，未重新打包或做设备验证。

- 智慧教室、考勤复用校方网络判断和受限 CAS 跳转处理。手动模式不探测。自动模式校内直连、校外经 WebVPN，校方无明确结论时智慧教室保持原网关路径。两条通道的 Cookie 和令牌各自隔离，重用有效令牌，传输失败后下次查询再判断。不会将网关票据带到直连请求。
- [课表来源](tests/src/jvmTest/kotlin/ScheduleSourcesTest.kt)及[来源校验](tests/src/jvmTest/kotlin/ClassroomOriginsTest.kt)覆盖网络模式、连续两次合计 40 个周请求、切网、令牌失效、MFA 路径及带新票据的根路径跳转。首轮定向 JVM 回归共 32 项通过，包含考勤和教材。复核后补测令牌到期与切网同时发生，自动模式在重新认证前重新判断网络。真实登录、短信验证和校外网络仍待验。
- 设置 → 关于复用[项目故事](../data/src/reportMain/kotlin/com/xjtu/toolbox/termreport/ProjectStoryPage.kt)。鸿蒙沿用学期手账的安装日期和公开请求，未增加权限。在线、缓存和内置数据均校验页面使用的日期。异常或旧响应不覆盖更新的有效缓存。Android 和共享故事数据测试共 7 项通过。待验设置页实机显示、离线回退及外链返回。

### 首页与网络模式 · 2026-12-19
本轮 ARM64 Kotlin 编译通过。鸿蒙 JVM 525 项、桥接模拟 205 项、日历模拟 17 项均通过。Python 检查通过 82 项，跳过 1 项。未重新打包或进行设备测试。

- 首页渠道徽标、版本文案、开关和点击提示共用。Android 另传本地调试标志。徽标 2 项、共享浏览器选站 3 项和 Android 浏览器导航 12 项定向测试通过。
- 考勤、快速考勤和门户课表沿用账号连接模式。强制直连或 WebVPN 时跳过探测，自动模式依据校方结果选路，无法判定时尝试直连。网关会话按账号隔离。切换模式重新建立会话。共享的全站 WebVPN 实验开关默认关闭。
- [来源和跳转测试](tests/src/jvmTest/kotlin/AttendanceOriginsTest.kt) 8 项及[选路与续登测试](tests/src/jvmTest/kotlin/AttendanceNetworkModeTest.kt) 6 项通过。自动模式在传输失败后丢弃对应的旧会话，下次查询重判网络，不重发失败请求。均为离线数据。待验校外真实登录、研究生跳转、门户换票和切号后的网页状态。没有扩大浏览器 Cookie 交接范围。

### 定时提醒与浏览器边界

**集成记录**　2026-12-19，未签名 ARM64 HAP 为 177,040,601 字节，SHA-256 为 `f90be9af1a0c0499c1cc45202928854d26248c4d10b2545f659929e9118421e9`。解包确认本轮提醒新增权限仅为 `PUBLISH_AGENT_REMINDER`。隔离构建排除四份无关本地变更（BrowserScreen、SportsWebStorageTest、AppChangelog、StateComponents）。已核对 3,061 个输入路径。Android 调试编译、鸿蒙打包校验、505 项鸿蒙 JVM 测试、7 项共享插件 JVM 测试、184 项桥接测试和 17 项日历模拟通过。策略测试 41 项通过，默认跳过 1 项。集成包未做完整设备回归。

- 独立 API 26.0.1 模拟器测试包已获通知授权。系统待处理列表为空，单个 90 秒提醒登记仍报 1700002。使用 [PluginNotice.ets](host/entry/src/main/ets/pages/PluginNotice.ets) 测试两次提交同一截止时间后，有效代理登记 0 条。到点提交完成事件后，普通通知 1 条，撤销后 0 条。未能回读系统登记的 groupId、标题和正文。该结果不证明锁屏准点、进程被终止后的送达或真实系统登记撤销。
- 随后补上登记编号、撤销状态、队列内重试及恢复核对。[离线测试](tests/bridge/plugin-reminder.test.mjs)模拟系统列表失败及冷启动后撤销。停用、卸载、专注过期不应保留静默。系统拒绝登记时，应用挂起期间提醒可能延迟至恢复。
- [浏览器交接](../shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/account/BrowserSessionHandoff.kt)将一次性消费、目标核对及会话失效处理从 PhoneBrowser 抽出。按入口区分官方服务、三项校方证明和团体报名、网站导航主动点击、场馆订单。不会自动给体育或插件传递 Cookie。其他端仍未统一这一实现，不能算成双端完全同源。

#### H17d 补测 · 系统界面与普通应用回读

2026-12-19，CalendarGuest API 26.0.1 冷启动，独立测试包 `org.dzhz.test.dndcheck26`，沿用上文两项权限。下列开关由测试人员通过模拟器系统设置操作，应用仅调用公开查询和铃声接口。

1. 初始两项查询均报 35200001。测试包调用已弃用的 `AudioManager.setRingerMode`，模式回读正常 2 → 静音 0 → 正常 2。此项仅证明模拟器铃声模式可改，未验证实际音频。
2. 设置 → Focus → Do not disturb 中点 Turn on，系统按钮变为 Turn off，状态栏显示勿扰。回到测试包，查询为 `isDoNotDisturbEnabled=true`、`isNotifyAllowedInDoNotDisturb=false`，铃声仍为 2。
3. 点 Turn off 后按钮回到 Turn on。22:02:27、22:02:56、重启测试进程后及 22:03:43 仍读到 true/false。重启进程时重复铃声 2 → 0 → 2，两个布尔值未变。第二轮开关后系统页再次显示 Turn on，22:05:04 仍读到 true/false。已恢复界面开关和铃声，卸载测试包并关闭模拟器。

该镜像上无法可靠判断关闭状态，原因未定。正式应用勿据此推断用户意图或改写全局铃声。真机复测需同时记录系统界面、两项查询和其他应用实际通知表现。未验证卓易通的权限来源，未发现普通应用可直接开关系统勿扰的公开接口。

## 薄壳适配原则

业务逻辑、数据规则、页面和导航尽量共用。涉及系统能力时，优先保障用户体验、可靠性和运行效率，在通用接口下充分利用鸿蒙原生实现。评审时同时考虑长期维护成本，壳代码行数和例外数量只用于定位需要复查的改动。

按系统能力设计可复用的映射，避免按页面或站点增设专用命令。已批准的能力可在相同权限、数据用途和生命周期范围内供多个共享组件调用，无需逐个页面重复确认。新能力的提案应说明可复用接口、必要性、替代方案和维护成本。

发现功能缺口或性能瓶颈时，先在相同条件下对比方案，分别记录模拟结果和真机证据。需要更换平台实现时，保留共享业务逻辑。例如下载队列和重试规则由共享层管理，鸿蒙可为任务存储和后台传输提供原生适配。新增权限和暂缓项仍按各自范围单独决策。

## 本轮离线集成

[58 条路由与非路由入口核对](OFFLINE_ROUTE_AUDIT.md)以 Android 源码为基线。未找到可追溯至该提交的 APK。已做部分隔离模拟器专项验证，整包逐路由设备验收仍待进行。

- 两端复用首页插件目录、收纳转场、成绩报表、考勤和新成绩增量规则。校园卡首页和详情共用账号缓存。首页不触发交互式验证，教务学期读取失败时使用本地缓存。
- 官方服务仅在主动点击时向隐私浏览器单向提供匹配签发主机和路径的安全会话。带有效期、分区或来源不明的 Cookie 均跳过。禁止反向读取和跨账号复用。无可用会话时保留网页登录。
- MIUIX 兼容处理按来源和摘要校验。28 个文件受保护，24 个文件只对指定导入使用别名。共享归档已纳入编译。导出预览只在内存中读取限定外观偏好与公开学期代码。设置页已接入标准 ZIP 的外观设置合并，未开放完整导入导出。
- 鸿蒙 JVM 501 项、共享首页和插件等定向 JVM 39 项、独立星闪协商 6 项通过。Android 调试 Kotlin 编译通过。默认跳过的 MIUIX 生成及源码漂移检查已单独运行。网络夹具通过回环测试，独立测试包以回环地址构建，仅验证构建链，设备实测须按规程重建。
- 真机仍需核对手势和草稿、交互式登录和切号、系统日历、锁屏下载及恢复、RDB 并发和性能、语音中断、课程实况窗权益、桌面卡片与双机星闪。正式联机仍用 BLE。长按菜单沿用四个默认入口，不支持自定义顺序。

### 2026-12-19 · API 26 空白模拟器专项验证

独立 ArkTS 测试包直接编译本分支的 `ScheduleNotice.ets` 和 `Calendar.ets`。只用了合成课程和应用自建日历，未联网、未登录。以下结果来自系统接口回读，不覆盖正式应用标识的权益、锁屏外观或 ARM64 整包运行。

- 课程提醒补齐实况窗启动字段。取消同 ID 通知会连带撤掉刚创建的实况窗，现改为启动前处理。普通通知切换至 SCHEDULE，再从「距开始」更新为「距结束」，活动条目一直为 1。主动撤销后为 0。另设 18 秒倒计时，23 秒后回读为 0。
- CalendarKit 拒绝显式传入 undefined 过滤器。改用无参查询自建日历，再按 ID 读取明细。指定读取重复规则时，单次事件返回仅含频率 -1 的对象。新增、更新、拒绝过期快照及拒绝每日重复事件通过。
- 只在隔离测试包模拟确认后发生编辑。仍用原 ID 调用删除，修改后的合成日程也被删除，回读 0 条。正式应用继续关闭系统日历删除，不影响应用内自建日程。
- 桥接 177 项、日历 17 项通过。修正后的未签名 ARM64 HAP 已校验，176,581,489 字节，SHA-256 为 `3f1c4512af004e16a7d180dfe1b62a78e56de7025cad832ce596f87fc2f27a9b`。

**系统日历手动删除复测。** API 26 空白模拟器上，`openEventEditPage(id)` 带出目标字段，但页面标题为「New event」，没有删除按钮，返回后两条合成日程都保留。从系统日历主界面选择日期、打开目标详情，取消删除后两条均保留，确认后测试应用按原标识回读，目标为空，对照日程 ID 和内容未变。测试包未调用删除接口。已验证用户手动操作和回读，尚未验证从应用直达可删除的详情页，该轮测试时正式包尚无入口。

完成系统日历首次引导后重启同一台 API 26 模拟器，换用新的测试日历和两条合成事件复测。按 ID 276 调用 [openEventEditPage](https://developer.huawei.com/consumer/en/doc/harmonyos-references/js-apis-calendarmanager/) 后显示目标标题和时间，页面仍为「New event」，日历栏为「My calendar」，没有删除按钮。取消返回后 ID 276 和 277 的字段均未变化。该接口不能作为此环境的删除确认入口。

**系统日历主页与自动回读。** API 26 隔离测试包通过 `startAbility` 打开[华为日历主页](https://developer.huawei.com/consumer/cn/doc/content/themes-engine-next-base-intentcommand-0000002471235064/)，没有传入日程内容。主页未定位到目标日期。返回时由测试页的 `onPageShow` 触发一次查询。直接返回后两条记录不变。手动修改事件 278 的标题后回读到新标题和原 ID。随后在系统日历中确认删除该项，回读该标识为空，事件 279 不变。模拟切换会话代数时旧请求被拦截，未使用真实账号。系统设置撤销仅读取本应用日程的权限后，测试进程停止。换用只读启动的测试包复查，得到「日历权限未授予」而非空结果。17 项日历模拟检查通过。

共享同步预览已提供「去系统日历处理」，显示日期、时间、标题和所属日历。平台只负责打开主页和回传前台事件。返回时核对账号、会话、学期、原日历及事件，区分未变、更改、未找到和无法核实。仅凭标识未找到不能推断用户已删除，事件可能已移动或丢失标识。保留本地日程与同步记录，不自动重建或覆盖。撤权、切号、查询失败或进程中断时不提交旧结果。点击后须在 10 秒内且在日程开始前启动，跨后台周期的请求失效。只有实际离开再返回前台才核对。模拟器结果来自独立测试包，集成包的完整交互仍待设备验证。

## 距离薄壳还有哪些工作

1. **根页面和导航。** Android 与鸿蒙共用[页面登记表](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt)、[主界面外壳](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileMainShell.kt)和路由打开策略。56 个登记项包括两个受限插件入口，另有首页和付款码浮层。[PhoneApp.kt](client/src/ohosMain/kotlin/PhoneApp.kt) 仍负责会话、数据源和页面回调，需继续核对其中的业务差异。两端单窗口共用 [MobileNavDisplay](../core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileNavDisplay.kt)，设备转场待验。
2. **数据和状态。** [Campus.kt](client/src/commonMain/kotlin/Campus.kt) 只保留通用传输、登录过期异常及思源传输转接。教务课表与教材报表已移到共享层。思源待办的请求、解析和截止历史已共用。仍需消除其他站点的重复请求和缓存规则。
3. **界面和构建。** [底栏布局](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/MobileGlassNavigation.kt)与[顶栏渐变](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/MobileTopBarTint.kt)已共用。摘要已复用共享 Markdown 解析。社区正文与小岱回复使用共享渲染组件。JVM、Wasm 和鸿蒙共用 Skiko 页面采样入口，只有鸿蒙启用该图层。Android 保留原生材质，图片加载仍有平台实现。头像统一由共享组件绘制，授权选项只控制资源，缺图沿用 Android 的圆底。逐条区分必要系统适配与重复界面，检查 [构建选源](client/build.gradle.kts) 和 [MIUIX 兼容处理](miuix.gradle.kts)。不扩大例外表。
4. **验收。** 功能和架构收敛后，按[设备验收说明](README.md#arm64-手机验收)核对包、提交与 ABI。只在鸿蒙运行设备测试。分开记录访客、登录、离线、权限拒绝、进程恢复和切号结果。真实提交、领取、支付不由自动化代办。

**网络选型。** 鸿蒙仍用 Ktor Curl。本轮仅在隔离环境验证了 `shared:http`。JVM 对照原版通过 29/33 项，修补后通过 33/33 项，其中 14 项涉及重定向。原 Okio 依赖没有匹配的鸿蒙构件，改用 kotlinx-io 的试验版通过 ARM64 链接。另两项检查确认，默认跟跳在跨端口时可能重发 POST，关闭跟跳可避免重发，试验适配器还会缓冲整个响应。接入前需保留现有逐跳校验，并验证流式读取、取消和账号隔离。

## 近期进展与证据

| 提交 | 改动 | 仍需检查 |
| --- | --- | --- |
| `010b1fca5` | H08b 仅开放思源回放任务表。共享队列减少写入，鸿蒙使用系统 RDB | 迁移、回滚和重启恢复已用 SQLite 验证，鸿蒙系统运行与性能待验 |
| `44a0c7db6` | 两端共用 56 个页面登记项，首页和付款码单独处理。移除 PhoneApp 例外，加强检查器 | 页面实测、手势取消、切号销毁和草稿隔离待验 |
| [f9e712ee8](https://github.com/JimmyWang0417/dzhz/commit/f9e712ee8ed1f827ad854fe9944fa45d8f16de18) | 两端共用教材阅读器，本地 PDF 跳过在线会话。扫码页和图书馆扫码共用账号检查，切号时重建确认页 | 已测本地与在线教材门禁，静态检查扫码入口。待验相机释放、锁库、切号和座位跳转 |
| [bf1868f87](https://github.com/JimmyWang0417/dzhz/commit/bf1868f87e5690f0142872f9a6d5be7eec024aca) | 两端共用小岱独立页顶栏与全屏覆盖层。会话侧栏和设置由页面外层承载，返回按钮沿用原有面板规则 | 已测标题按钮清理与页面隔离，待验侧栏覆盖、键盘和返回手势 |
| [05cf9ac3a](https://github.com/JimmyWang0417/dzhz/commit/05cf9ac3a6e05728521578c17b94b81b05d53291) | 独立页、固定到底栏的子页共用登录判断和缓存放行规则。固定页安全区处理取自 Android，付款码和普通页面绑定同一套会话接口 | 已测同号重建会话、切换站点、免登录入口不读账号或网络。待验底栏留白、验证码及付款码弹窗 |
| [ca0483894](https://github.com/JimmyWang0417/dzhz/commit/ca048389455ed6ba7a353a81a55bd9b5ed18c88d) | 共用 Skiko 页面取样源，移除一条玻璃例外，补查 ArkUI 页面构建部分 | JVM 已测壁纸切换、图层复用及退出释放，待验鸿蒙渲染 |
| [3f6d4bc68](https://github.com/JimmyWang0417/dzhz/commit/3f6d4bc6817bf413fbc53779ed882e4e13b6b9d5) | 共用日程标题、滚动与编辑器布局，统一账号管理入口的可用性判断 | 待验日程滚动、系统日历和账号切换 |
| [4532d2b0d](https://github.com/JimmyWang0417/dzhz/commit/4532d2b0d2c3c8c940f2c8ad5a599a01d267ed3f) | 日程、手账和在修课程共用课表来源规则。鸿蒙只注入 WebVPN 编解码能力，由数据层分隔教材、场馆和智慧教室会话 | 已测历史学期回退、取消、切号、门户换票和按周查询，待校方实测 |
| [23b64cde4](https://github.com/JimmyWang0417/dzhz/commit/23b64cde4bb1d2e3fc9ac79c3818bd0175a8f438) | 个人页共用登录提交、等待和错误状态 | 已测连续提交、取消、失败和重试，待验输入法与真实校方认证 |
| [64f114985](https://github.com/JimmyWang0417/dzhz/commit/64f114985a5af2ae8b32e041ca4642faa948ddc4) | 插件管理和详情共用分发，教材两入口共用初始页签与阅读器跳转 | 未增加插件执行能力，待验页面恢复 |
| [73e84d05a](https://github.com/JimmyWang0417/dzhz/commit/73e84d05a39194df6e2cf7f476cbbcfdbcf99dd2) | 两端共用玻璃底栏组合、选择和配件位置，移除一条例外 | 待验手势、图层与视觉效果 |
| [cdec3a063](https://github.com/JimmyWang0417/dzhz/commit/cdec3a0631d6a9c7cdef26406db0c8c793925ca5) | 7 次提交统一底栏取样生命周期、思源入口、登录门禁、浏览器偏好和视口、图书馆分发、体育和手账的学籍回退。删除 2 条玻璃例外 | 待验转场采样、思源认证回跳、切号与网页隔离。鸿蒙仍缺 Android 的思源网页会话预热 |
| [4668d5f2d](https://github.com/JimmyWang0417/dzhz/commit/4668d5f2da9cc105e299b899acb96da6200080d8) | 官方服务按需复用校方 HTTPS 校园网判断，失败时保留手选 | 已测超时、取消、异常和校内外响应，待设备切网与回跳验证 |
| [878c1f162](https://github.com/JimmyWang0417/dzhz/commit/878c1f162d60545b155e1bc74a52518c5c95bd18) | 玻璃底栏按共享顺序采样可见正文。两页重叠时不再回退到整个窗口 | 已测顺序、去重和释放，待比对拖动和返回动画 |
| [706623c48](https://github.com/JimmyWang0417/dzhz/commit/706623c4820f0c1901775f33d2b08da76861d4cc) | 图书馆和空教室共用首次提示判定，保留旧版已读状态 | 已测旧键、独立标记、演示及恢复 |
| [f94fec753](https://github.com/JimmyWang0417/dzhz/commit/f94fec7531fe11a4d8bb8892bf40e365274e1c28) | 资源授权只影响素材。三个 Skiko 目标共用头像，缺图和 Android 共用圆底 | 不含头像的 ARM64 编译通过，含头像的包按源文件校验 |
| [2fde04626](https://github.com/JimmyWang0417/dzhz/commit/2fde04626a3f02897a826f5729946ababb4c257c) | 合并触感语义分发和拨号、分享的调用与结果处理 | 拨号失败不自动复制。待测静音、取消及无可用应用 |
| [5602f3201](https://github.com/JimmyWang0417/dzhz/commit/5602f320168943b5a03e21e0ff25d6932ab9aa84) | 共用文本和图片选择的生命周期、回调及保存结果 | 已测取消、空文本、迟到结果、重组后回调及保存提示 |
| [3c7df02a9](https://github.com/JimmyWang0417/dzhz/commit/3c7df02a9354a0ee9b154d8f10df6c25639f5b5f) | 共用系统栏、窗口宽度和常亮请求生命周期，鸿蒙只接窗口能力 | 已测手机旋转、双持有者、切窗与销毁，待核对设备前后台 |
| [eac402fbd](https://github.com/JimmyWang0417/dzhz/commit/eac402fbd1556b10c4824bda351dcae48088b7e3) | 共用社区、帖子和反馈分发。反馈页不初始化 GitHub 登录 | 只在用户勾选时提供诊断字段，待验拒权和回跳 |
| [b1f33e3a7](https://github.com/JimmyWang0417/dzhz/commit/b1f33e3a7db14dc9719ca88672f6ebaaa6524c8a) | 共用访客设置和账号设置选择规则，切换模式时释放旧页面 | 已测访客、登录及演示判定，鸿蒙未补齐演示入口 |
| [7696014f3](https://github.com/JimmyWang0417/dzhz/commit/7696014f3a07c10b4010be9bb067e5697bbc9220) | 系统通知显式传递目标应用、模块与入口名称，避免 ArkTS 隐式类型转换 | 设备待验通知回跳 |
| [d8620042d](https://github.com/JimmyWang0417/dzhz/commit/d8620042dc17404988fd53b503ec922a0eb968c3) | 打包时为 Hvigor 分配独立目录，避免项目路径中的空格被当成 CMake 参数分隔符 | 仅交付 ARM64 手机未签名包 |
| [2c6353274](https://github.com/JimmyWang0417/dzhz/commit/2c6353274b0132dcfde0a17ca693f76edb499ffb) | 直接编译 MIUIX 同版圆角组件源码包，删除按行截取 Gradle 的命令和检查器里的特例。7 份编译输入与原始实现一致 | 其余 MIUIX 兼容改动见[依赖说明](DEPENDENCIES.md) |
| [620c0ec86](https://github.com/JimmyWang0417/dzhz/commit/620c0ec868054a1a32b37846a4711c64579b487c) | 拨号盘返回打开结果，失败提示由共享代码处理。鸿蒙宿主不再自行弹提示 | 无电话应用、取消和退后台 |
| [57e16a50f](https://github.com/JimmyWang0417/dzhz/commit/57e16a50fdd091339d9de3b7e2d09540b340e3b9) | 鸿蒙、桌面和 Web 共用 Skia 原图解码、尺寸读取、缓存预算和背景图编码 | 鸿蒙保留原像素上限。设备待验大图和选图取消 |
| [c2d849b66](https://github.com/JimmyWang0417/dzhz/commit/c2d849b663584e8a67b5273d9a90e87dc4bbc3f8) | 设置共用 77 个版本的更新条目，桌面不再复制 Kotlin 源码，发布检查改读共享数据 | 不涉及鸿蒙签名、安装和商店发布 |
| [1f589157e](https://github.com/JimmyWang0417/dzhz/commit/1f589157ec92f3117ec070557ad8dedce5d218ad) | 共用底栏目标解析、访客教材页、书架筛选和 PDF 导入结果处理。详情页保留原参数 | 返回时的高亮、导入取消和文件授权 |
| [710d85b3c](https://github.com/JimmyWang0417/dzhz/commit/710d85b3c81f196aeca769c02a3a14f22d67ef39) | 玻璃底栏共用明暗两套材质参数，去掉鸿蒙单独设置的模糊、折射和饱和度 | 设备对照边缘、阴影和拖动融合 |
| [cd1911ebf](https://github.com/JimmyWang0417/dzhz/commit/cd1911ebfaa37670ba530bdac7183eeb4fd734f7) | 布局文件与日历导入共用读取通道，文件名和分享正文取自共享层 | 文件选择器和取消 |
| [f2d5c4192](https://github.com/JimmyWang0417/dzhz/commit/f2d5c4192451ec4f1bf02b99d53f55f57bcd4cf7) | 按对象身份隔离可重入锁，文件事务按文件串行 | 跨进程竞争和中断 |
| [60733d6eb](https://github.com/JimmyWang0417/dzhz/commit/60733d6eb373243ea7079346cc6e74eafc129b4e) | 首页课表、速览与生命周期共用，删除独立 PhoneHome 和对应例外，19 → 18 | 切号、后台恢复和日历权限变化 |
| [e216c3c13](https://github.com/JimmyWang0417/dzhz/commit/e216c3c1304bb9e7e40b6b71dbf4ac5f259b0f5e) | 直接编译上游社区正文、小岱 Markdown、公式及高亮，合并液体背景入口。撤销三条例外，22 → 19。 | 20 份字体已校验。图片重试、缩放、公式和动效待上机 |
| [1298bf52f](https://github.com/JimmyWang0417/dzhz/commit/1298bf52f4169ba6e41cde135abc6cfc7dbd0273) | 智能卡片共用本地考勤时间、消费、座位与通知提示规则。未新增后台考勤访问。 | 仍需核对设备刷新和切号 |
| [e36d82dd4](https://github.com/JimmyWang0417/dzhz/commit/e36d82dd44f1f4806ac839300d8f23cf5da728c5) | 社区列表和收纳公告使用上游 Markdown 摘要，保留各自的图片说明选项。 | 正文富文本仍待接通 |
| [4a31ecb62](https://github.com/JimmyWang0417/dzhz/commit/4a31ecb62c205d1aa045ba52a3756ce589b40b28) | 账号和页面使用 Lifecycle 的 rememberViewModelStoreOwner，删除鸿蒙自建 PageOwner 和对应例外 | 已验证组合内重排、移除、换号和同账号换会话，设备恢复待验 |
| [3475153f9](https://github.com/JimmyWang0417/dzhz/commit/3475153f9069e6ebd46b89eddee0b841d02d74c2) | 共享目录决定长按菜单的默认入口、标题和顺序。打包时生成系统声明，校验 HAP 内的实际内容 | 鸿蒙长按菜单不支持按用户顺序重排，设备点击待验 |
| [2ad334a2f](https://github.com/JimmyWang0417/dzhz/commit/2ad334a2f3d0d39499c5d6cb5fc96a6d3633c86d) | 手机首页共用学期、自建课程、系统日历合并与去重。共享窗口决定日历查询范围 | 待验切号和日历撤权 |
| [c6b8f1cf7](https://github.com/JimmyWang0417/dzhz/commit/c6b8f1cf7458e637d270e49645455794a6300b54) | 共享层生成通知任务。鸿蒙按编号批量登记、取消，按任务结果刷新卡片。未增加后台账号访问 | 待验系统延迟、进程重建和取消 |
| [6f268f51d](https://github.com/JimmyWang0417/dzhz/commit/6f268f51d1c84ee739698e237cdcd9ad17035092) | 首页复用饭点、空堂提示与显示优先级。系统日历只参与下一项 | 校园卡快照仅在当前会话可用。自动勿扰仍暂缓 |
| [907de1cf3](https://github.com/JimmyWang0417/dzhz/commit/907de1cf3632b47b403a3ff13f117163a9cb0288) | 智能卡片复用前台考勤查询结果，按账号和本研身份隔离当天有效刷卡。删号时仅清理归属明确的旧缓存 | 后台主动查询未启用，待验跨日与切号 |
| [d10b16338](https://github.com/JimmyWang0417/dzhz/commit/d10b163386639396ec5d12d401e562f3f686d245) | 智能卡片读取共享调课摘要，按账号区分含标点的编号。旧的歧义缓存不用于新账号的变更比较 | 特殊编号首次读取需重建基线，待验切号和删号 |
| [539d7e93d](https://github.com/JimmyWang0417/dzhz/commit/539d7e93dcf7ee84b828166f56645505117f439d) | 桌面课表共用日历开关、查询时间范围和自建日程去重。系统卡片不申请权限 | 待验系统延迟刷新、撤权、移除和多实例翻页 |
| [cc754d728](https://github.com/JimmyWang0417/dzhz/commit/cc754d728e3fa66e293a86b4e0471fa860594687) | 共用考场显示开关，默认关闭。旧系统按卡片编号和类型刷新。智能卡片复用原仲裁和布局规则。可翻页卡片共用选择与排序，复用日程、待办、余额模板 | 待验桌面操作、切号、尺寸与系统调度。智能卡片的座位操作和主动查询尚未接入 |
| [97331bbfc](https://github.com/JimmyWang0417/dzhz/commit/97331bbfc164a66f82b7a8d90591f644a58bd66a) | 日程卡片共用选日、周次、考试、节假日和自建日程规则 | 待接系统日历叠加和考场显示设置，待验桌面翻页、跨天、切号及列表滚动 |
| [3b81616fe](https://github.com/JimmyWang0417/dzhz/commit/3b81616fe7ad9215ecd08c1c7b9c354e86fd825b) | 校园卡和待办复用金额、日期、课程颜色和跳转规则。系统按已添加的卡片读取本地快照 | 待验添加、移除、切号、锁库、跨天和定时刷新 |
| [e08d201d5](https://github.com/JimmyWang0417/dzhz/commit/e08d201d56f7f2daf233d095a1af1f32962c49ac) | 教务通知卡片复用所选栏目、跨天日期、标题和跳转。个人档案与好友匹配共用路由分发 | 待验桌面添加、尺寸、跨天、移除及切号后扫码回执 |
| [eaa7ee616](https://github.com/JimmyWang0417/dzhz/commit/eaa7ee616471663a37102e946bf9e4f5a87498ca) | Gradle、CI、下载和安装校验统一为 ARM64 手机。逐个检查所有原生库的目录和 ELF 头 | 本地打包通过，云工作流和设备待验 |
| [333b1e765](https://github.com/JimmyWang0417/dzhz/commit/333b1e76547071821350e678d667b862532b17f6) | 校园卡与收纳纳入共享分发，校园卡跟随实时玻璃风格。思源首页共用最新学期筛选、活动排序和截止刷新，移除收纳页的独立待办请求与页面例外 | 待验首页到活动详情、课表截止联动、校园卡切换样式。鸿蒙收纳仍有补读首批思源消息的独立逻辑 |
| [05a7d3233](https://github.com/JimmyWang0417/dzhz/commit/05a7d3233bf2b32cbc62772e9124ab319c185b80) | 考勤、评教和第二课堂共用页面、跳转和数据源缺失时的返回规则。宿主提供会话、缓存与定位 | 待验切换账号、定位取消和评教结果回写 |
| [618385ebf](https://github.com/JimmyWang0417/dzhz/commit/618385ebf9bd358c8e8a544ff11395d410977e84) | 手账两端共用默认开启的音乐开关、选曲、播放地址校验和前后台暂停。鸿蒙复用系统播放器 | 待验真实歌曲可用性、系统中断和前后台切换，报告网页仍离线 |
| [66f84da42](https://github.com/JimmyWang0417/dzhz/commit/66f84da4280a0fc6beb1b3302fbd8223c934cc9f) | 学期与年度手账共用导出顺序、长页分段、进度和复位。鸿蒙只取本机报告组件的图片，交给系统相册和分享面板 | 待验打码后成图、长页交界、系统取消、切号和接收方读图。未调用整屏截图 |
| [a689f2c11](https://github.com/JimmyWang0417/dzhz/commit/a689f2c1137f8b60b050cfb8fcff3f6dcfe443a3) | 首页公告、重要公告弹窗、投票和收纳同步共用同一控制器。离线且缓存缺失时保留收纳记录，异常响应不会当成有效空列表 | 待验证冷启动弹窗顺序、离线恢复、外链及切号。测试未实际投票 |
| [dccf48e65](https://github.com/JimmyWang0417/dzhz/commit/dccf48e65b156b869a1e0425f8e8f9f4a50a3a80) | 成绩、成绩单、学业进度、加餐券、快速考勤流水和场馆预订由共享校园路由分发。成绩单入口、加餐券摘要回写和场馆回跳由同一处决定 | 原生来源、保存和 WebVPN 转换由各端提供。成绩报表仍缺，新版需验证返回与切号 |
| [212bcfa7c](https://github.com/JimmyWang0417/dzhz/commit/212bcfa7c384871740219494df42c9b068b74d42) | 教务通知接入系统延迟任务，后台只取公开来源，按账号交接最近一批通知 | 登记四小时周期，实际时机由系统决定。设备上仍须验证停止、冷启动、切号和权限撤回 |
| [7f6aaf726](https://github.com/JimmyWang0417/dzhz/commit/7f6aaf726a8c811ac3c0544a6a912b94041413ab) | H08a 通用文件锁、锁内重读与跨进程提交。沿用共享通知刷新和去重规则 | Linux 13 个并发写进程、持锁进程退出和锁失败用例通过。没有在联网期间持锁。跨文件中断恢复待鸿蒙验证 |
| [3913b3585](https://github.com/JimmyWang0417/dzhz/commit/3913b3585aaa0331bce1bc7822cc2f1dd609ab48) | 共用教务通知来源、关键词和摘要，接入前台刷新后的普通通知、问小岱草稿和可选标签 | 只在用户开启并配好模型时发送标题、来源和分类。设备授权、系统通知点击待验，当时尚未接入后台检查 |
| [a6551cf78](https://github.com/JimmyWang0417/dzhz/commit/a6551cf786c995e9f99ddc14b42cdd46eb175bd4) | 课表壁纸经相册确认后只读打开本次保存的图片，保留独立的存相册操作 | 查看器支持的操作因设备而异。仍由用户完成设置，图片不会自动更新 |
| [a2569768f](https://github.com/JimmyWang0417/dzhz/commit/a2569768f2ee63ff4b136bb1b19b5525d6f8a228) | 首页与收纳共用通知来源、首次基线、增量去重、摘要和缓存时限 | 校内通知推送、来源设置和后台调度待接入 |
| [14b4938db](https://github.com/JimmyWang0417/dzhz/commit/14b4938db166cfed5e19f3bc4353d33040535f79) | 删除共享蓝牙大厅遗留的 Android 专属导入，恢复通用 JVM 编译 | 真实双机联机仍待验 |
| [d43d91011](https://github.com/JimmyWang0417/dzhz/commit/d43d91011437d5f9d4288933a5ed9b500e76ce01) | 学院通知共用列表、日期、翻页、学校站内搜索与标题回退 | 需验证真实站点和无法直接访问的来源 |
| [d70f25e23](https://github.com/JimmyWang0417/dzhz/commit/d70f25e233e3bed3564def0e599b20ff213e89e7) | 图书馆共用座位操作、座位图缓存和收纳页预约刷新 | 待验实际选座、扫码和缓存失效 |
| [828888b8d](https://github.com/JimmyWang0417/dzhz/commit/828888b8d15d27293bf8d7f882b00f5d2b1c5df8) | 思源正文配图按来源分流，校外图使用无凭据的公开客户端 | 验证真实课程图源、过期链接和图片尺寸 |
| [d34af2ac5](https://github.com/JimmyWang0417/dzhz/commit/d34af2ac577173cfb8ba8e2170fd6bb0e95fc23b) | 两端共用课程列表、响应错误处理和缺失用户 ID 的回退规则 | 待核对不同版本学堂首页 |
| [b61fe6b67](https://github.com/JimmyWang0417/dzhz/commit/b61fe6b67cb3875bf152620e8a17297b89870eb6) | 同一 BLE 连接重复回调只订阅一次，用两组随机服务与特征验证连接隔离 | 尚未双机实测 |
| [128cd822b](https://github.com/JimmyWang0417/dzhz/commit/128cd822b42f6ca64b86f7d6d6b8c31429d1a056) | 共用思源公告、消息、讨论区和用户信息解析，接入公告已读与全部已读 | 仅验证合成回执，未标记用户真实消息 |
| [41df90f2b](https://github.com/JimmyWang0417/dzhz/commit/41df90f2beaa86e86da4e8b0d3a7f02f1e5b7e78) | 共用思源活动详情、个人和小组作业提交历史、批改附件、回放查询 | 待验课程实际数据、账号变化和网络中断 |
| [649f71a79](https://github.com/JimmyWang0417/dzhz/commit/649f71a79a7564b31e784b32b06443ee60f4addd) | 两端共用教务课表、调课、考试、学分查询与教材报表，移除鸿蒙独立教务地址 | 真实学期、报表回交路径与跨账号恢复待设备验收 |
| [433198f6f](https://github.com/JimmyWang0417/dzhz/commit/433198f6f95cdcba7aa5efb719a18f3b1b4cee41) | 校园卡共用查询、分页、解析和快照裁剪，删去重复资料请求及域名例外 | 鸿蒙仍仅保留账号会话内快照，续登和区间查询待设备验证 |
| [2307cea81](https://github.com/JimmyWang0417/dzhz/commit/2307cea81e4dca90f00b9359ad10050f36cd25a4) | 顶栏共用渐变、淡出高度和参考模糊半径 | 鸿蒙使用等半径模糊，仍需对照渐进模糊效果 |
| [1c67bc845](https://github.com/JimmyWang0417/dzhz/commit/1c67bc845020987a170186626f94d44ba040da38) | 共用玻璃底栏尺寸、附件布局、间距、触摸取消判断和两层底色 | 采样、按压和融球仍有平台差异，需验手势条和横屏 |
| [1e56e0fbc](https://github.com/JimmyWang0417/dzhz/commit/1e56e0fbc404cb4eb42cf8452f29558840da5c8b) | H11c 课表壁纸共用编辑器与绘制，鸿蒙接系统相册确认 | 手势、分屏分辨率、真实相册回执待验，直接设置桌面和锁屏未接 |
| [98d856ef0](https://github.com/JimmyWang0417/dzhz/commit/98d856ef0081bbef67a586e7751e8d67e1131dd5) | 课程、自建日程与收纳共用课名和配色，切号后旧回调不能写入新账号 | 选色、重启、切号、保留和删除缓存 |
| [379d04c7a](https://github.com/JimmyWang0417/dzhz/commit/379d04c7a0db3fd84435faf6ecaa0fea91a8d601) | 分离单个蓝牙连接关闭与前台权限失效，避免旧连接关闭阻断下一次连接 | 双机连续开房和加入 |
| [9d89fa914](https://github.com/JimmyWang0417/dzhz/commit/9d89fa914e7a7657edf591567d7929cdf48b0a0d) | H19b 两端映射同一 BLE 接口，共用大厅、扫码、分片、握手与时限 | 双机互通、离页释放、权限变化和断线后恢复 |
| [e609fd4f0](https://github.com/JimmyWang0417/dzhz/commit/e609fd4f07cdf37ed1e752fa5afdb5a0c65e3888) | 匹配页保存和日程叠加共用账号绑定的好友课表，删号清缓存时一并清理 | 跨学期显示、重启与切号 |
| [54693eb59](https://github.com/JimmyWang0417/dzhz/commit/54693eb59b9c66382d35f2678911a9c08ede6483) | 日程与收纳接入共享思源待办解析、截止历史和账号校验，例外减少 1 条 | 切号、删除缓存、离线恢复 |
| [37300cc19](https://github.com/JimmyWang0417/dzhz/commit/37300cc19051194e32331ce7940ed9a2c21c8ff2) | 全校课程、校历、证明材料、提示和 WebVPN 转换器改由共享入口分发 | 登录门禁、链接策略和返回栈 |
| [a6a5e739c](https://github.com/JimmyWang0417/dzhz/commit/a6a5e739c059282092a1fdd6f880dd5507d08ece) | ArkUI 提供系统品牌色，默认、系统、自选和首页背景取色由共享主题处理 | 系统换色、前后台恢复及读取失败时的实际配色 |
| [a4c713c5](https://github.com/JimmyWang0417/dzhz/commit/a4c713c509cb94d42e960bf89266e540d23bd085) | 共用节假日主源、跨年回退、离线缓存，课程详情接入教室座位数 | 断网及跨年显示 |
| [f7652805](https://github.com/JimmyWang0417/dzhz/commit/f76528057242a59d46a60ec3b558604efb20dedd) | 共用课程考勤、思源关联及设置项规则 | 学期变更、静默认证、切号和课程详情回跳 |
| [0a11a556](https://github.com/JimmyWang0417/dzhz/commit/0a11a556a7e2be8c88c99b83803dbdabe9696b46) | 注册表异常时停止清理插件包 | 存储写入中断和恢复 |

[鸿蒙离线测试](tools/test.sh)合计 702 项通过（JVM 453、Python 79、Node 170）。此前另有 83 项定向 JVM 测试通过，覆盖共享数据、设计系统、核心层、设置和教材。智慧教室通过模拟 WebVPN 连续读取两次，40 次周查询复用一次换票。鸿蒙 ARM64 和 Android 入口编译通过。手机交付目标为 `arm64-v8a`，未签名 HAP 已通过包校验，设备类型只有 `phone`，4 个原生库均为 AArch64。尚未进行设备回归或独立复审。

课程配色和好友课表对纯字母数字账号沿用原键。旧版会把含符号的不同账号映射到同一键，无法确认归属时不自动读取或清除旧键。受影响的用户可能需要重新选色或保存好友课表。

### H18a 桌面卡片

上游 [Manifest](../app/src/main/AndroidManifest.xml) 注册了 7 个入口，均已获准迁移。已核对 ARM64 手机包的 7 份系统扩展声明、配置文件和默认尺寸，尚无设备验收结果。桌面入口单独统计，不计入 58 个页面路由。

| 入口 | 代码进度 | 设备待验 |
| --- | --- | --- |
| [教务通知](host/entry/src/main/ets/forms/NoticeCard.ets) | 已打包。[共享规则](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/notification/NoticeCard.kt)使用现有刷新结果，最多 10 条。系统卡片不接收原文网址，点击时由本地缓存解析引用。 | 添加、尺寸、午夜更新、移除、过期引用。API 20 起由系统列出已添加卡片。旧系统只登记卡片编号和类型，登记失败时返回空内容。待验升级后首次更新和移除。 |
| [日程 2×2](host/entry/src/main/ets/forms/ScheduleCard.ets) | 已打包。按[共享规则](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/widget/ScheduleCards.kt)选择日期，保留自建日程和考试。[考场显示设置](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/MobileDataPrivacySection.kt)默认关闭。日历叠加需在应用内单独开启，仅读取本账号应用日历和获准勾选的日历 | 翻页、选日、跨周 |
| [日程 4×2](host/entry/src/main/ets/forms/TwoDayCard.ets) | 已打包。固定展示今天和明天，不受小卡翻页影响。与小卡共用系统日历和考试隐私设置 | 今天、明天、调课和考试 |
| [校园卡](host/entry/src/main/ets/forms/BalanceCard.ets) | 已打包。仅缓存余额、当日消费汇总及更新时间，历史区间查询保留当日汇总 | 余额、今日分餐消费、切号和跨天 |
| [待办](host/entry/src/main/ets/forms/TodoCard.ets) | 已打包。复用[待办规则](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/widget/LauncherCards.kt)，系统定时刷新最短 5 分钟，失效行回收纳箱 | 课程颜色、到期变化、点行跳转 |
| [智能卡片](host/entry/src/main/ets/forms/SmartCard.ets) | 已打包。两端共用[内容优先级和布局](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/widget/smart/SmartArbiter.kt)。鸿蒙读取本地快照，提供应用内跳转。已接入[调课差异提示](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleDiff.kt)。考勤页刷新后可显示当天有效刷卡。座位快捷操作与后台主动考勤查询未接入 | 课程、考勤、饭点与图书馆场景切换 |
| [可翻页卡片](host/entry/src/main/ets/forms/StackCard.ets) | 已打包。复用日程、余额和待办模板。[选项与排序](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/widget/StackWidgetCard.kt)共用，鸿蒙用卡内编辑与翻页按钮。日程页沿用双日卡设置 | 选择内容、日程、校园卡和待办切换 |

### 蓝牙适配边界

- [通用接口](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/BleGatt.kt)由调用者指定服务、写入和通知特征 UUID。它提供单个前台连接的广播、按服务发现、订阅、二进制收发与释放，不提供通用后台扫描。只允许用户主动创建或扫码加入时请求附近设备权限。
- [Android](../app/src/main/java/com/xjtu/toolbox/game/net/AndroidBleGatt.kt) 和 [鸿蒙](host/entry/src/main/ets/pages/BleGatt.ets)分别映射系统 GATT。[共享大厅](../core/src/commonMain/kotlin/com/xjtu/toolbox/game/net/MobileOnlineLobby.kt)调用现有二维码和相机接口。[共享控制器](../feature/game/src/commonMain/kotlin/com/xjtu/toolbox/game/net/MobileBleLobbyHost.kt)决定协议特征、口令、分片、180 秒开房等待、15 秒连接和 8 秒握手。其他功能不能凭接口存在自行申请权限。
- [接口测试](tests/bridge/ble.test.mjs)用随机 UUID 和任意字节验证过滤、收发与过期回调。[握手测试](../feature/game/src/jvmTest/kotlin/com/xjtu/toolbox/game/net/MobileBleLobbyTest.kt)使用内存连接。最终用两台鸿蒙设备交换房主角色，检查拒权、取消、断线重开、退后台停止、返回前台不自动扫描。鸿蒙目前按 20 字节发送，吞吐量待实测。

## 58 条路由逐项核对

每行的路由名链接到本次核对的处理位置。左列编号沿用源码声明顺序。最后一列同时标出已知差异与待测场景，待测不表示已发现故障。

| 序号 | 路由与源码 | 当前处理 | 缺口、限制或待验场景 |
| ---: | --- | --- | --- |
| 1 | [Main](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileApplication.kt#L172) | 首页、常用功能、卡片及摘要 | 多项摘要及普通网页插件目录已共享，冷启动可预览已有缓存，成绩与考勤仍需刷新。待验同账号排序与刷新 |
| 2 | [Schedule](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L75) | 课表、考试、调课、自建课程、考勤关联 | 共享教务、考勤门户和智慧教室的选择与回退。待验校外换票、切换来源、跨学期和断网。配色、好友课表、思源截止、相册和系统查看器待验，壁纸由用户手动设置 |
| 3 | [Agent](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L76) | 小岱会话、图片、语音与分享草稿 | 验证侧栏遮挡、语音中断、草稿恢复、工具范围及切号 |
| 4 | [Zyxf](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L77) | 学辅目录、检索、分块另存和历史 | 验证取消、打开失败与重下 |
| 5 | [PaymentCode](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePaymentOverlay.kt#L19) | 付款码弹层和加餐券选择 | 验证隐私保护、窗口亮度及退后台恢复 |
| 6 | [EmptyRoom](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L82) | 公开课表、智慧教室实时占用、本科教务直查 | 实时状态只限当前，账号查询缓存仅限本次会话 |
| 7 | [Notification](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L83) | 多来源通知、检索、翻页和详情 | 站内搜索和列表已共用，待核对各学院真实页面和需要验证的来源 |
| 8 | [Attendance](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L78) | 学期、按课统计、打卡流水 | 校外 WebVPN、缓存及课表角标待验 |
| 9 | [Judge](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L80) | 评教列表、问卷、提交和撤回 | 仅合成验证，未操作真实问卷 |
| 10 | [SsActivity](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L81) | 活动报名、取消和现场签到签退 | 前台单次定位。附件选择和团报会话已接，学校提交及返回刷新未验 |
| 11 | [TermReport](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L129) | 学期与年度手账、打码、单页分享及多页存图和分享 | 默认开启背景音乐，播放、打码与导出待设备验证 |
| 12 | [JwappScore](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L79) | 成绩查询、分项和精确分 | 已接共享成绩报表，待真实教务响应验证 |
| 13 | [Library](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L92) | 图书馆选座、扫码、预约及签到 | 验证会话恢复、拒权、座位状态和收纳更新 |
| 14 | [CampusCard](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L93) | 校园卡余额、流水、加餐券与餐报分享 | 原卡页展示充值流水和挂失状态，核对区间查询与首页统计隔离 |
| 15 | [Coupon](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L94) | 加餐券筛选、领取和首页摘要 | 未真实领取，临期提醒和跨进程恢复待验 |
| 16 | [Transcript](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L95) | 成绩单申请、短信验证和 PDF 另存 | 同源 PDF 限 32 MiB，未提交真实申请 |
| 17 | [Certificates](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L89) | 证明目录与成绩单入口 | 校内证明已接目标会话，直连无匹配票据时仍需登录 |
| 18 | [StudentInfo](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L96) | 个人档案与验证后限时展示 | 验证取消、迟到回调和后台隐藏 |
| 19 | [Venue](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L97) | 场馆、时段、订单与校方验证 | 独立 HTTPS WebVPN 会话，网关到原站仍为 HTTP |
| 20 | [DownloadManager](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L102) | 下载记录、回放队列、暂停与恢复 | 验证重启续传、文件授权失效与切号 |
| 21 | [Lms](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L103) | 思源课程、活动、附件、回放和消息 | 验证双路音频、校园流、过期签名恢复及用户触发的已读操作 |
| 22 | [Jiaocai](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L104) | 教材服务、检索与分类 | 验证独立校方认证和超星回跳 |
| 23 | [Jiaocai1](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L105) | 教材书架、全文入口与阅读进度 | 验证默认页签、离线文件和重启恢复 |
| 24 | [Jiaocai1Reader](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L106) | 共享阅读器与 PDFKit 按页阅读 | 插件批注与伴读依赖未定的执行方案 |
| 25 | [SchoolCourse](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L87) | 全校课程、学期和院系筛选、分页 | 真实教务权限和空结果待验 |
| 26 | [SchoolCalendar](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L88) | 校历、原图预览和另存 | 验证跨年、原图保存和取消 |
| 27 | [YellowPage](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L85) | 校园黄页、部门和号码预填 | 验证拨号盘与无处理应用时的反馈 |
| 28 | [DegreeProgress](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L98) | 培养方案、在修课程和学业进度 | 仅用户主动重算，权限失败待验 |
| 29 | [CampusBus](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L84) | 校车班次、站点和余量查询 | 上游学生无需预约，待验班次与余量刷新 |
| 30 | [Fitness](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L107) | 校园体育课程、体测、乐跑成绩与历史 | 常规包已将共享开跑检测映射到通用定位租期。开跑前不申请，检测到可信开跑后申请，结束/暂停或会话失效即释放。学校 H5 信号语义、锁屏/切应用时网页收位和实际里程连续性待验 |
| 31 | [Iclassface](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L99) | 快速考勤流水查询 | 只查询，核对日期及校外访问 |
| 32 | [Browser](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L113) | 应用内网页、历史返回和外跳 | 已接选件、普通页关窗和校内 HTTPS 文件另存，下载待设备验证。已按图书馆、场馆和考勤会话选路，未覆盖全站 |
| 33 | [Plugin](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L112) | 未实现 · DEX 插件页面 | 仅保留限制提示，没有执行器或具体代码插件注册 |
| 34 | [Plugins](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L108) | 插件列表、市场与本地导入 | 核对升级、损坏清单、重启和卸载 |
| 35 | [PluginWeb](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L110) | 普通网页插件启动前复验 | 独立认证包不支持，WebVPN 可能要求重新登录 |
| 36 | [PluginTools](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L111) | 未实现 · DEX 插件工具 | 不执行，不增加脚本注入或桥接权限 |
| 37 | [PluginDetail](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L109) | 插件详情、签名和安装确认 | 验证换签、降级、写入中断及恢复 |
| 38 | [Settings](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L115) | 访客和登录设置分流、主题、底栏、默认页面与共享更新日志 | 已共用课表源选项。网络模式、后台提醒与应用升级仍有差异 |
| 39 | [Tips](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L90) | 小贴士、常见问题与路由跳转 | 核对链接、已读和返回 |
| 40 | [Inbox](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L100) | 收纳、消息和待办 | 思源待办与首页共用截止采集，共享收纳源按需补读，待验证切号和已读回写 |
| 41 | [QrScan](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L116) | 扫码与登录确认入口 | 验证相机拒权、取消、锁库、切号和释放 |
| 42 | [Community](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L118) | 社区列表与独立 GitHub 登录 | 真实授权和锁库恢复待验 |
| 43 | [Feedback](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L119) | 反馈中心与诊断预览 | 仅勾选附带诊断才提供机型和系统版本 |
| 44 | [CommunityPost](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L120) | 社区帖子与回复 | 匿名图片受域名与重定向限制，富文本待设备验证 |
| 45 | [NoticeDetail](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L117) | 项目公告详情与编号查找 | 两端共用公告缓存和详情，待核对外链和无效编号 |
| 46 | [Faculty](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L86) | 教师检索、筛选、主页和照片 | 非规范主页与外站图片可能无法加载 |
| 47 | [Accounts](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L130) | 账号管理、添加、切换、退出及删除 | 核对锁库回滚、MFA、删除范围与隔离 |
| 48 | [WebVpnConverter](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L91) | WebVPN 地址转换与申请跳转 | 验证网关拒绝和返回行为 |
| 49 | [OfficialServices](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L114) | 官方服务目录、检索和详情 | 已接按需 HTTPS 判定，未知时手选直连或 WebVPN。已接限定范围的一次性会话交接，切网与设备回跳待验 |
| 50 | [Games](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L121) | 游戏大厅、最近玩过和战绩 | 核对统计恢复、排行榜及返回 |
| 51 | [Game2048](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L122) | GPA 2048 本地玩法 | 核对存档与音效 |
| 52 | [GameMerge](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L123) | 合成西交大原包内页面 | 核对离线隔离、暂停、重开和销毁 |
| 53 | [GameBlocks](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L124) | 方块本地玩法 | 验证手势、切后台与恢复 |
| 54 | [GameHop](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L125) | 跳一跳及地标图片 | 验证贴图、音效与中断 |
| 55 | [GameGomoku](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L126) | 五子棋本地玩法与前台 BLE 联机 | 双机实测待验 |
| 56 | [GameGo](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L127) | 围棋本地玩法与前台 BLE 联机 | 双机实测待验 |
| 57 | [GameXiangqi](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L128) | 象棋本地玩法与前台 BLE 联机 | 双机实测待验 |
| 58 | [Match](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt#L101) | 匹配交友、分享码、本地对比与保存好友课表 | 验证相机、相册取消和账号隔离 |

## 不单独计入路由的入口

| 场景 | 当前进度 | 还要验证 |
| --- | --- | --- |
| 首启和账号恢复 | 共用协议版本与首次账号引导，安全库不可用时提供重试 | 首启中断、升级、锁库与解锁恢复 |
| 我的 | 共用登录表单、短信验证、头像裁剪、退出确认 | 进度、失败重试、头像更新及切换账号后的资料一致性 |
| 首页搜索 | 原地展开，支持别名、拼音与首字母匹配 | 键盘、返回、搜索结果跳转和原滚动位置 |
| 首页卡片与常用功能 | 共用部分统计、问候和布局规则，按当前账号读取缓存 | 分类统计和插件入口仍有差异，需要核对默认卡片与顺序 |
| 底栏与窗口 | 有共享底栏规则、窗口短边判断与系统栏适配 | 横屏、键盘、安全区、玻璃采样与动效开销 |
| 系统分享与深链 | 文字和链接进入材料面板，提示词仅填草稿 | 冷启动、重复投递、切号、取消和返回 |
| 日历 | 默认只读本应用创建的日程。选择其他日历后才申请扩大读取范围 | 权限拒绝、重复事件、跨学期隔离。应用不执行删除，用户可前往系统日历手动处理 |
| 通知与快捷方式 | 普通通知与 APK 默认四项长按菜单 | 后台准点切换尚缺，长按菜单不能按用户顺序重排 |
| 文件和媒体 | 接入用户选图、另存、预览、系统分享和回放队列 | 空间不足、中断、授权失效、音频焦点与跨账号清理 |

## 当前适配范围与验收

原 57 个 H 类子项初始记录为 48 项批准、8 项暂缓、1 项拒绝。后续变更逐项记录，A–F 原题缺失，不推定授权。下表以本次代码为准，历史提交只描述当时的范围。

### H08b 思源回放任务表

首批[回放任务存储](client/src/commonMain/kotlin/ReplayTaskStore.kt)切换到[系统 RDB](client/src/ohosMain/kotlin/ReplayRdb.ohos.kt)。设置、轻量缓存、凭据和另存文件历史不迁移。[共享下载管理器](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/media/DownloadManager.kt)按 ID 查询任务，下载期间有进度时约每秒写入一次，实时速度保留在内存。暂停、完成和失败立即提交。存储异常由共享页提示，重试未提交的完成状态不会再次下载。

- **依据**　此前 Linux/Btrfs 上用 Python 模拟 1000 条任务、更新一条进度 100 次，五轮累计耗时中位数为 JSON 整表 386.92 ms、SQLite 单行 32.18 ms。每十次合并后分别为 36.51 和 4.80 ms。只对比存储策略，不能用来预测鸿蒙耗时。
- **迁移与回滚**　按账号分库，首次打开时同一事务校验并导入旧任务、提交版本。损坏、账号切换或提交失败时回滚。原 JSON 仅为迁移前备份，成功后不再更新，降回旧版看不到新进度。已导入账号即便删空任务也不再导入。
- **验证**　[JVM 用 SQLite 执行适配器 SQL](tests/src/jvmTest/kotlin/ReplayTaskStoreTest.kt)，覆盖原 JSON 格式、重复导入、坏行回滚、账号切换、千行单条更新、失败重试和重新开库后恢复到上次提交的进度。[共享队列测试](../feature/lms/src/commonTest/kotlin/com/xjtu/toolbox/media/DownloadManagerTest.kt)覆盖密集进度、暂停与完成写入失败。ARM64 未签名包通过校验，已确认链接系统 libnative_rdb_ndk.z.so。最终与 H12b 联验鸿蒙 RDB 首开、磁盘满、杀进程、锁屏切网、签名过期、切号及同条件耗时，尚无真机结论。

### H08b 两批存储去重清单

[原生事务模拟器回归](#2026-12-20-原生存储与页面回归)已覆盖两批合成输入，表中设备验收仍指主应用在真机上的结果。

共 9 类，回放任务 1 类沿用原接入，其余 8 类已有分行或按键布局。下表区分布局与业务调用方式。全部待 ARM64 真机验收。Android 保留现有后端。共享层定义[记录边界与还原规则](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/CollectionRows.kt)，鸿蒙[按记录比较并在事务内更新](client/src/commonMain/kotlin/RowDocuments.kt)，复用[原生 RDB](client/src/ohosMain/kotlin/ReplayRdb.ohos.kt)。设置用 KV，凭据用安全库，大文件、会话正文和附件留在文件系统。

| 批次 | 数据 | 接入状态及待验重点 |
|---|---|---|
| 一，优先 | 收纳消息及通知历史 | 已接入。按消息 ID 标已读、清除和撤销清除，按待办 ID 标已看、忽略和撤销忽略、设置重要程度及删除。消息投递的去重与保留期裁剪、按分类替换待办和界面快照仍批量处理。待验并发推送、通知、卡片和前台状态 |
| 一，优先 | 自建待办 | 已接入。按 ID 查询、完成、修改截止和颜色、删除及恢复，新建追加单行。发布到收纳时仍遍历未完成待办，宿主提醒钩子仍接收变更前后的完整快照。待验后台读取、前台编辑、重启和换号 |
| 一，优先 | 思源作业及考试截止历史 | 已接入。按课程、活动和考试标记定点查询，兼容旧记录省略或写入空值的默认字段。同步保存仍在一次事务内批量合并、去重和裁剪过期记录，列表仍按快照读取。待验截止变更、重复拉取和账号隔离 |
| 一 | 思源回放下载任务 | 沿用 010b1fca5 的按 ID 更新，未重复迁移。核对锁屏与进程终止后的最近进度 |
| 一 | 自建日程 | 共享业务通过 `custom_courses` 按 ID 修改、删除，批量保存用同一事务。JVM SQLite 覆盖未知字段保留和归属冲突回滚。待验访客、账号和导入课表分离 |
| 一 | 教材书架 | 应用级 `jiaocai1_shelf` 按书号查找、增删和更新阅读进度，列表仍按最近阅读排序。已有布局核对及 ARM64 编译证据。待验书目顺序、书签、升级和旧书目归属 |
| 二 | AI 会话索引 | 索引按会话 ID 更新，正文和图片仍走文件。JVM SQLite 覆盖单条改名、标题锁定、保留未知字段和删除。待验排序、切号与文件引用 |
| 二 | 系统日历同步映射 | 本机映射按键存储。核对 UID 和旧映射，未改变系统日历授权 |
| 二 | 思源课程及活动缓存 | 按快照批量写入并保留时间戳。新写入的活动及大纲快照保留离线列表字段，去除回放、下载与直播流地址。JVM SQLite 覆盖时间戳、空结果和地址过滤。待验过期刷新、离线恢复及旧快照 |

**升级及失败恢复**　主应用、桌面卡片和延迟任务使用同一数据库目录。首次读取旧数据时在事务内导入并回读校验，失败回滚，删除后保留已处理标记防止旧记录复活。旧文件是升级前备份，降级不会同步新增记录。旧账号后缀存在歧义时不自动认领，仍需核对归属。重复 ID 保留原始记录，业务去重由共享层决定。部分调用仍序列化整个集合并比较差异，后续按真机测量决定是否需要直接按 ID 读写。

**验收方法**　用相同数据量和读写序列分别跑旧 KV 与新 RDB，记录首开迁移、单条更新、写入次数、耗时分位数和内存。并发启动界面、卡片和后台任务，在提交前后终止进程并重启，核对无重复、无丢失、无串号。SQLite 合成覆盖双连接、单条变更、空表、损坏回滚、重试和重开，尚无设备性能结论。

[共享业务契约](tests/src/jvmTest/kotlin/CollectionBusinessContractTest.kt)中，自建日程、AI 索引及思源活动快照的 4 项 JVM 契约用例通过。[通用布局与事务契约](tests/src/jvmTest/kotlin/ReplayTaskStoreTest.kt)中，布局 3 项通过，URI 有序行用例现归入独立实验。鸿蒙 ARM64 Kotlin 编译通过，证据范围为编译及离线契约。

#### H08b 另五类评估

- **教务导入课表**　原始与优化课表按学期保存，继续走快照。JVM 契约覆盖同课程号的不同课格、顺序、整批替换及学期隔离。Btrfs 合成对照中，原始与优化分两次写 KV 时，SQLite 批写在 WAL 下中位耗时较低，DELETE 下较高。两种模式下 KV 整批读取均较快。
- **考试安排缓存**　继续按学期保存快照。JVM 契约覆盖同课程多场考试、顺序及空快照与过期未命中的区别。合成对照中，WAL 下批写略快，两个模式下整批读取均较慢。
- **文件另存历史**　生产继续使用 KV 并保留最新 100 条。[按 URI 索引、定点更新、批删和裁剪](tests/src/jvmTest/kotlin/OrderedHistoryExperimentTest.kt)仅在独立 JVM SQLite 实验中。独立实验 4 项通过，覆盖有序读写、旧条目导入、提交失败回滚、重开、清理后防止重新导入及日志模式复核。
- **公告订阅及跟踪**　订阅设置和刷新记录仍走现有 KV，刷新以整批处理。JVM 契约覆盖超出默认 300 条的当前页、已见去重及未命中推送词仍记为已见。两个日志模式下，合成刷新与读取的中位耗时均以 KV 较低。
- **校园体育待核对操作**　继续保存单条持久化待核对状态。[独立契约](../core/src/commonTest/kotlin/com/xjtu/toolbox/sports/SportsWriteReconciliationTest.kt)通过 4 项，覆盖双页面防重、损坏恢复、不可读时阻止办理、确认失败后重开仍能核对。合成对照中 SQLite 读取均较慢，写入结果随日志模式变化。

[五类可复跑的合成对照](tests/storage/five_collection_comparison.py)在 Btrfs 上用同样的合成数据和操作对比 KV 原子快照与 SQLite，分别运行 `DELETE + FULL`、`WAL + FULL`。以 100 条历史起步，以下为 KV → SQLite 操作中位耗时。

- `DELETE + FULL` 下，URI 查询 300 → 47 µs，登记 2.11 → 3.10 ms，批删两条 2.08 → 3.09 ms，整表读取 270 → 660 µs。
- `WAL + FULL` 下，URI 查询 321 → 30 µs，登记 2.20 → 0.91 ms，批删两条 2.20 → 0.78 ms，整表读取 289 → 664 µs。

[日志模式离线复核](tests/src/jvmTest/kotlin/OrderedHistoryExperimentTest.kt)在临时 SQLite 文件上模拟 DELETE → WAL → DELETE。重开后无赋值的 `PRAGMA journal_mode` 能区分实际模式，探测期间表结构和样本数据保持一致。这个结果也说明按每次打开时的模式选后端会随环境变化。现用 [HarmonyOS RDB 桥接](client/src/nativeInterop/cinterop/replayRdb.def)及本地 SDK 头文件未提供可依赖的日志模式查询与跨版本稳定契约。生产保留单一 KV 路径，系统日志模式未调整。

[五类离线契约](tests/src/jvmTest/kotlin/FiveCollectionContractsTest.kt)保留业务验证。本次定向 Gradle JVM 回归通过 33 项，覆盖独立实验、业务契约、行事务、KV 历史及高频集合回归。性能数值来自主机合成负载，真实分布、读写比例、内存、鸿蒙 RDB 实际日志模式及设备端首开、切号和异常恢复仍待测。

#### H08b Android Room ↔ HarmonyOS RDB 对齐

- **共享行布局**　[CollectionRows.kt](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/CollectionRows.kt) 的 `layout()` 已与 Android 侧全部 Room 后端集合及 `agent_shares`（`materials`）对齐，覆盖 `library_log`、`feedback`/`feedback_demo`、`lms_submit_log`、`major_history`、`lms_downloads`、`download_history_*`（`exported_file_history`）、`friend_timetables`（`list*`）、`attendance_records_ug/pg`、`lms_due`（`lms_due_items` 与 `lms_due_items_v2`）以及 `agent_shares`（`materials`），并统一业务主键标识（`sbh`、`att`、`uri`、`at`、`card`、`qa`）。
- **鸿蒙归档边界**　[ArchiveBackends.ohos.kt](client/src/ohosMain/kotlin/ArchiveBackends.ohos.kt) 中 `PhoneArchiveStores.readStore` 与 `PhoneArchiveImportTarget.isBlockedStore` 仅拦截 `Carrier.ROOM_ROWS` 与鸿蒙内部行命名空间（`isInternalRowNamespace`：`mobile_schedule_*`、`agent_index_*`、`calendar_sync_*`、`download_history_*`），标量 `PLAIN_KV` 存储保持与 Android `RecordPreferences` 一致的可读可写行为。
- **Android 编解码对齐**　[RecordCodec.kt](../app/src/main/java/com/xjtu/toolbox/data/RecordCodec.kt) 在 `split`/`join` 中新增 `calendar_sync_[A-Za-z0-9_=-]+`（标量 `"str"` 组）和 `agent_shares`（`materials`），并在 `scoped` 与 `friendList` 中支持 `v2_[A-Za-z0-9_=-]+` 后缀。
- **设计取舍**　`calendar_sync_*` 迁入 Room，以 O(1) SQLite WAL 单行写入替代 O(N²) SharedPreferences `.commit()` 全量 XML 重写；`agent_shares`（`materials`）同步迁入 Room 与 RDB。思源快照（`lms_courses`、`lms_outline_*`、`lms_activity_*`）有意保留为 Android 按键 `DataCache` 文件（0 ms 直接文件 I/O，避免 SQLite 64KB CursorWindow 分块开销，保留 `clearIfPackageChanged`/`AndroidFileBackend` 语义）；启动期小标量偏好与加密凭据继续留在 KV/安全库。
- **离线验证**　`RecordCodecTest`、`RecordArchiveTest`（`:app:testDebugUnitTest` 共 991 项，984 通过、0 失败、7 跳过）、`CollectionLayoutTest`（4/4）、`CollectionRdbTest`（8/8）、`ArchiveImportContractTest`（4/4）通过。真机性能仍未实测。

### 九项实施状态

| 优先级 | 项目 | 当前证据与剩余工作 |
|---|---|---|
| P1 | 一镜到底 | 两端共用 NavDisplay、expandFromOrigin 与起点记录。两端共用系统转场设置，未提供金标联盟协议时沿用 Compose。两端读共享窗口属性，鸿蒙 API 23 起按当前屏幕返回圆角。待验进入、返回、手势取消、快速切页、切号及草稿保留 |
| P1 | H18c 课程实况窗 | [共享课程计划](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/notification/DynamicSchedulePlan.kt)在开课边界保留前台重算，同时让课程通知活到所选课程结束；开课前计时胶囊使用系统 `capsuleCountdownPreset`，计时到零切为“课程进行中 / 距结束”。该字段属于 `LiveView.timer`，不是 `TimerCapsule`；按本机 SDK 类型修正后 ArkTS 全包编译通过。应用前台或恢复时，共享计划把倒计时更新为距下课；公开接口未提供可靠的后台阶段准点回调，后台第二阶段因此只显示预设文案，不假称持续倒计时。实况窗剩余生命周期超过现有 8 小时映射上限时回退普通通知。2026-12-21 `node --test harmony/tests/bridge/schedule-notice.test.mjs` 通过 21 项，`DynamicSchedulePlanTest` 定向 JVM 测试通过；ARM64 未签名 HAP 打包与校验通过，184,270,985 字节，SHA-256 `248cdfc0af279a371259d201d7f5a44714e640f06de1557ceeb1ae72401d3b74`。历史 API 26 隔离包验证过系统接受、更新和撤销 SCHEDULE 类型通知，但不是正式应用权益证明，也不证明锁屏外观、后台准点或正式包投递。当前代码会先查询 `isLiveViewEnabled()`，该调用仅表示运行时状态开关，不代表应用有 SCHEDULE 权益；失败保留普通通知。正式应用权益、锁屏显示、进程挂起后的阶段切换和后台到期仍待系统/正式应用验证 |
| P2 | H08b | 见上表。未全量迁库 |
| P2 | H12b 后台传输 | 用户主动开始或继续的思源回放下载已接 `dataTransfer`，从 API 21 起尝试上报实际进度。下载仍由 Ktor 共享队列执行，签名链接仅留内存。ARM64 未签名 HAP 与离线回归通过，锁屏、切网和进程终止后的设备行为待验。详见 [H12b 验证](#h12b-回放后台传输与断点续传)  [API 26 模拟器验证](tests/device/transfer/README.md)已覆盖任务登记、熄屏采样、桌面通知进度和退出清理。真实文件传输待验。 |
| P2 | H16c 单条日历移除 | [共享规则](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/schedule/SystemCalendarSync.kt)覆盖当前账号、未来单次、自建凭据、确认后复核、手改及旧记录保护。[方案](../docs/superpowers/specs/2026-12-19-h16c-calendar-design.md)要求条件删除。本机 API 26 `deleteEvent` 只接受事件 ID，`getEvents` 的过滤条件只用于读取，未提供可用于条件删除的版本戳或原子比较。即使再读回核对后按 ID 删除，也存在用户修改后被误删的竞态；模拟器不能补足系统 API 契约。应用内直接删除及删除凭据签发保持关闭，已接入系统日历主页跳转和返回核对。新日历按账号别名和短标识区分，写入前复核预览目标。禁止批量或空课表清理。恢复删除需系统提供 compare-and-delete 或明确等效原子性能力 |
| P2 | H19d 语音 | [离线识别](host/entry/src/main/ets/pages/OfflineSpeech.ets)默认中文本地识别，无需 Key。按账号记住显式选择的 DeepSeek 和关闭状态，不自动上传。须在 115 秒上限前松手，长录音均分为每段最多 55 秒，结果进草稿。待验离线模型覆盖、分段准确率、延迟及中断。未加实时预览 |
| P3 | H19e 星闪 | Wave 1 已正式接入公开 **`@kit.NearLinkKit`**（`@since 5.0.1(13)`，兼容 `compatibleSdkVersion: 5.0.5(17)`）：[NearLink.ets](host/entry/src/main/ets/pages/NearLink.ets) 与 [NearLink.ohos.kt](client/src/ohosMain/kotlin/NearLink.ohos.kt) 复用 `manufacturerId = 0xFFFF`、`includeDeviceName: false`、事件码 `70..72`、`ohos.permission.ACCESS_NEARLINK`（`when: "inuse"`）及 `MobileOnlineLobby` BLE 透明回退；`nearlink.test.mjs` 6/6、`test_nearlink_is_a_foreground_transport_only` 与 Hvigor ARM64 全包编译均通过。待双机真机射频与跨版本兼容实测 |
| P3 | H17d 应用内静默 / AutoDnd A+ | Wave 1 已完成 **AutoDnd 方案 A+**：在应用内上课前后 3 分钟、在馆 90 分钟/23:00 静默（`AutoQuietPolicy`）基础上，于 `BulletinQuietPreference` 接入「系统情景模式（全局免打扰）」跳转入口（[ScheduleNotice.ets](host/entry/src/main/ets/pages/ScheduleNotice.ets) `openSceneSettings` 按 `intelligent_scene_entry` → `volume_settings` → 设置主页回退，零新增敏感权限，不调用弃用 `setRingerMode`）。`schedule-notice.test.mjs` 22/22 通过；待真机跳转回跳验收 |
| P3 | H05b 网络对照 | [规程与工具](tests/device/http/PROTOCOL.md)已有 Curl 和 NetworkKit 探针、配对和分析。设备样本 0。独立 ARM64 测试包已构建，需在同设备配对采样。生产继续使用 Ktor Curl |

### H12b 回放后台传输与断点续传

- **已批边界**　`EntryAbility` 仅新增 `ohos.permission.KEEP_BACKGROUND_RUNNING` 与后台模式 `dataTransfer`，限用户主动开始或继续的思源回放下载。Ktor 负责实际传输，签名链接仅留内存，系统只接收临时任务标识与进度。隔离托管探针仍只用合成地址。暂停、取消、完成或失败后移出进度，最后一项退出或切号时释放系统任务。停止遇到临时失败最多尝试三次。
- **锁屏和版本**　[平台适配](host/entry/src/main/ets/pages/BackgroundTransfer.ets)从 API 21 起尝试申请长时任务。API 21 至 26.0.0 仅更新能核实归属的系统任务通知，API 26.0.1 起使用专用进度接口。只统计已经开始传输的任务，排队项不参与百分比。总大小未知时显示实际字节数，获得总大小后即使字节数没变也会刷新。旧版本或系统拒绝时仍可前台下载及手动续传。华为说明首次进度更新超过 10 分钟时系统会取消该类长时任务。 [华为长时任务指南](https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/continuous-task/)
- **续传条件**　手动继续时重新取签，下载途中遇到 401 或 403 时自动换签一次。只有 `206` 的范围和 `ETag` 或 `Last-Modified` 与本地部分文件一致才拼接，缺少或不匹配时从零重取。收到 `416` 时，长度相同但缺少匹配校验值也不能标记完成。进程重开后，下载中和排队中的任务恢复为暂停，用户可手动继续。同批重复请求复用任务，同路径写入在进程内串行。已知长度不符时不直接复用成品。清理失败保留取消记录，重启时只重试当前账号私有目录内已标记的任务。
- **队列恢复回归**　最新离线套件通过 538 项 JVM、210 项桥接、17 项日历模拟。Python 检查 82 项通过、1 项跳过。覆盖重复排队、暂停后快速恢复、跨会话分片清理、清理失败重试、成品截断与 416 重取。尚未据此确认系统锁屏调度。
- **离线证据**　隔离快照通过 466 项 JVM、175 项桥接及合成探针、39 项策略测试。回放测试覆盖断网、换签、Range 校验、文件逐字节比对、模拟进程重开、取消及切号。桥接测试覆盖后台进度合并、排队项排除、总大小更新、切号释放和停止重试。ARM64 Kotlin 链接、ArkTS 打包及未签名 HAP 校验通过，包内核对了新增权限、后台模式和 Kotlin 库。该 H12b 样包 SHA-256 为 `ea1e6b8636e4076314338918eba4bf8e771d427be0ea9c6132203b3066213a2e`。锁屏继续传输、切网重连、系统取消及真实签名过期仍待真机验收。 [回放 JVM 用例](tests/src/jvmTest/kotlin/LmsReplayTransferTest.kt) · [后台传输桥接用例](tests/bridge/background-transfer.test.mjs) · [宿主桥接用例](tests/bridge/bridge.test.mjs)

### 当前验证与交付

- **Wave 1 交付（基于 `633eecd9`）**：
  - **`H19e` 星闪**：新增 [NearLink.ets](host/entry/src/main/ets/pages/NearLink.ets)、[NearLink.ohos.kt](client/src/ohosMain/kotlin/NearLink.ohos.kt)、[nearlink.test.mjs](tests/bridge/nearlink.test.mjs)；`module.json5` 申请 `ohos.permission.ACCESS_NEARLINK`（`when: "inuse"`）；`MobileOnlineLobby` 接入可选 `nearLink` 并保持 BLE 透明回退；`test_approval_boundaries.py` 新增 `H19e` 独立边界规则与测试。
  - **`AutoDnd` 方案 A+**：[DynamicSchedulePreferenceContent.kt](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/DynamicSchedulePreferenceContent.kt) 新增 `openSceneSettings` 入口；[ScheduleNotice.ets](host/entry/src/main/ets/pages/ScheduleNotice.ets) 实现 `intelligent_scene_entry` → `volume_settings` → 设置主页回退链并经 `Index.ets`/`PhoneApp.kt` 接通。
  - **`#1 Main`**：`PrivateScheduleStorage.storesCacheKey` 落盘 `home_stats_snapshot`、`home_stat_*`、`score_all_terms`；`CampusSession.WARMABLE_SITES` 扩至全部 15 个 `LoginType`（补 8 站三态只读探测）、支持 `renewOnMiss = true` 非交互静默续签、`warmUp` 与 `keepAliveWebVpn`。
  - **`#32 Browser` / `#38 Settings` / `#49 OfficialServices`**：`CasKtorBindings.SCHOOL_COOKIE_HOSTS`（16 域）与 `BrowserLoginScope.SCHOOL_WHITELIST` / `forSchoolHost` / `Index.ets` `isValidSchoolCookie`（保持 CAS `TGC` host-only + `Secure` 与 `incognitoMode: true`），工具栏「用 WebVPN 打开」接通交接；`ArchiveBackends.ohos.kt` 导出 `score_report` 规范记录（`storePath`）；`KtorDirectory` 对齐 `offlineIndex = null`、按账号缓存原始 `superapp_services` JSON 与有界磁盘图标缓存，`PhoneApp.kt` 顶栏新增 SuperApp 18 齿齿轮快捷入口（引用共享 `SUPERAPP_HOME_URL`）。
- **测试与编译回归（Wave 1）**：
  - `harmony/tests` `jvmTest`：**119 套件、785/785 通过、0 失败、0 错误、0 跳过**（含新增 `CampusWarmupTest`、`MainCachePersistenceTest`、`SchoolWhitelistBrowserCookiesTest`）；
  - Node 全部 `.test.mjs`：**387/387 通过、0 失败**（含 `nearlink.test.mjs` 6/6、`schedule-notice.test.mjs` 22/22、`bridge.test.mjs` 校内白名单 Cookie）；注：本机 Node 22 不支持 `--test-isolation=none`，直接执行 `node --test $(find harmony/tests -name '*.test.mjs' | sort)`；
  - Python `check_shell.py` 退出 0（`shell-exceptions.txt` 维持 3 条不变）、`harmony/tests/policy` **47 项（46 通过 / 1 跳过）**、Python 回归 **42/42 通过**。
- **Wave 1 默认 ARM64 未签名 HAP**（Debug K/N + Release Hvigor，含 `@kit.NearLinkKit` 编译通过）：**71,585,438 字节（68.27 MiB，相对未压缩基线 191,015,804 B / 182.17 MiB −62.52%）**，SHA-256 `d5d989f749c95b848c4936ec5ea0a0b0533c3070cdaf185bcd36d8ede0370a59`，`build_id` `045ceaa2a934b406dbfc8705f6293e511f784512`，`.rodata` `935f31534dae92286a49fee873de0ee73356bac378e18cc3f3cedc16090ce25d`，`.text` `567f9a4dae60c8d3d595059582e2be62276e3e80e6c9b781c7c41a69c5c5f9e0`，`verify.py` 通过（`HAP validation passed arm64-v8a`）。
- **历史基线 `2f35ea5d` 默认 ARM64 HAP**：71,480,262 字节（68.17 MiB），SHA-256 `b048aaa60d8b8e34545cb93145d0b364daa7ae01da405eb57961c35243ace39b`，`build_id` `a23d9bd9817668d036debf92005786cd5b31d5a9`。
- **历史上一版默认优化 ARM64 HAP**（提交 `c30e19cf` 体积优化基线）：71,363,275 字节（68.06 MiB），SHA-256 `5ca30bdc2b3546db4176c5060422a657a88843e60747b622cadc4a7de74d2c07`，`build_id` `4d2bed06a360cae10fa7fb94496bac9afb17b3e6`。
- **`x86_64` 模拟器 HAP**（上一版 `c30e19cf` 验证）：69,591,985 字节（66.37 MiB），SHA-256 `0ebcafda9b8317fe68bdfb7792dd8e4486f9aaaccf4f40f1b52f8ef7377a3198`，`build_id` `3c7179b16baf95116229a428dd6f215d1b42f960`，`verify.py` 通过（已删除 `harmony/build/artifacts/x86_64`）。
- **58 条路由状态细分与暂不做声明**（Wave 1 更新后合计 58 条）：**完整对齐 4** · **等效替代 34** · **已接待验 7**（`#1`/`#10`/`#17`/`#19`/`#42`/`#44`/`#49`） · **系统受限 6**（`#2`/`#21`/`#30`/`#32`/`#38`/`#45`） · **核心已接（扩展暂缓） 1**（`#3`） · **插件暂缓 4**（`#24`/`#34`/`#35`/`#37`） · **未实现（插件排除） 2**（`#33`/`#36`），详见[离线路由审计](OFFLINE_ROUTE_AUDIT.md#58-条路由)与[暂不做项与原因声明](OFFLINE_ROUTE_AUDIT.md#暂不做项与原因声明)。
- **设备验证限制**：当前 VM 缺少 `/dev/kvm`，未启动模拟器，也未执行鸿蒙真机安装或运行检查；`compressNativeLibs: true` 与 `buildMode=release`（未启用混淆）、真实校内/GitHub 服务、`H19e` 星闪双机射频、`AutoDnd` A+ 系统情景模式跳转与 `AgentGenerationService` 后台保活仍待后续实机验收。

### 历史验证记录

- ARM64 未签名调试包共 176,580,003 字节（168.40 MiB）。相比 issue1084 包增加 1,110,335 字节，其中 libkn.so 增加 1,098,816 字节。包校验、压缩包完整性及 SHA-256 均通过。摘要为 `a08be07d2ecb5325eb28593559d9b2b086d3abd20219bc0467473088caea7926`。
- 对照了 3,049 个源码、测试和构建输入路径。隔离构建排除本次任务前已有的 BrowserScreen.kt、SportsWebStorageTest.kt、AppChangelog.kt、StateComponents.kt 工作树改动。设备实验与应用包分开。
- 桥接 177 项、日历模拟 16 项、Python 回归 41 项、策略 40 项通过，另有 1 项 MIUIX 生成与漂移测试单独通过。上述数字来自多次定向和整体验证。未操作设备或真实账号。
- 单独的 Release 链接试验未产出可核验文件。首次遇到 Java 堆不足，增大堆的试验中断。暂不重复高内存试验，不改变默认构建配置。

- 隔离工作区构建 ARM64 未签名 HAP，包校验及 SHA-256 复核通过。摘要 `74698f63473277d98917d88877dae1f44c219bd694de750a1289cd94f1baba2a`。生产源码与提交核对仅差文件末尾空行。未签名、未上架。
- 鸿蒙离线套件通过 460 项 JVM、38 项策略、41 项 Python、162 项桥接和 14 项日历检查。Android 调试 Kotlin 编译通过。另跑共享模型 525、语音 8、移动端核心 34、转场 20 项测试，覆盖有重叠。
- 设备探针 SDK 类型检查、9 项 Node 模拟、HTTP 分析 2 项、内存及本机回环冒烟通过。Curl 探针独立 ARM64 编译通过。hdc 未发现目标，未进行设备验收。上述测试不能说明系统权限、渲染、双机或性能已通过。
- 全局自动勿扰、[跨端插件执行器](PLUGIN_COMPATIBILITY.md)、签名上架、独立 ArkUI 转场及全量 RDB 继续暂缓。薄壳例外仍为 3 条。

[审批边界测试](tests/policy/test_approval_boundaries.py)检查部分已知系统接口和配置，并用反例验证拦截。该检查不涵盖所有 Kotlin、原生调用与依赖，仍需人工核对。更多操作限制见[功能矩阵](FEATURES.md)。

## 功能完善与验收后的待办

- [x] **ARM64 HAP 首轮体积优化（Debug K/N + Release Hvigor）已完成**。
  - **已应用改动**：
    - [module.json5](host/entry/src/main/module.json5)：启用 `"compressNativeLibs": true`。
    - [CMakeLists.txt](host/entry/src/main/cpp/CMakeLists.txt)：增加 `-Os -ffunction-sections -fdata-sections` 与 `-Wl,--gc-sections`。
    - [build.gradle.kts](client/build.gradle.kts)：配置 `NativeBuildType.DEBUG` + `RELEASE`，并添加 `linkerOpts("--icf=safe", "--build-id")`。
    - [package.sh](tools/package.sh)：支持 `DZHZ_BUILD_TYPE`、`DZHZ_HVIGOR_MODE`、release 下 `debugSymbol.strip: true` 与 `arkOptions.obfuscation.ruleOptions.enable: false`。
  - **基线 → 默认优化后对比**（历史基线 `3b59d86cb` Debug HAP 曾为 167.03 MiB / `libkn.so` 163.02 MiB）：

    | 项目 | ARM64 Debug 基线（`ZIP_STORED`，94 项全未压缩） | 默认优化后 ARM64（Debug K/N + Release Hvigor） | 变化 |
    |---|---:|---:|---:|
    | 总包大小 | 191,015,804 B（182.17 MiB） | 71,363,275 B（68.06 MiB） | −119,652,529 B（−114.11 MiB / −62.64%） |
    | SHA-256 | `68c332fa1d8e751bde42f241deaca183b12e4d9b0e2d3ec0c4a1387ef56b52fb` | `5ca30bdc2b3546db4176c5060422a657a88843e60747b622cadc4a7de74d2c07` | — |
    | `build_id` | `a807e5f20b9461f41e9d20540c2f18a5cf9d0bac` | `4d2bed06a360cae10fa7fb94496bac9afb17b3e6` | — |
    | `libkn.so` | 186,530,296 B | DEFLATE 68,481,819 B（原始 186,530,264 B） | 压缩后大幅缩减 |
    | `libc++_shared.so` | 1,262,504 B | DEFLATE 445,031 B | — |
    | `libentry.so` | 93,880 B | DEFLATE 31,253 B（原始 73,288 B） | — |
    | `libskikobridge.so` | 77,744 B | DEFLATE 33,497 B | — |
    | `ets/modules.abc` | 1,057,808 B | 787,432 B | — |
    | `ets/widgets.abc` | 132,388 B | 73,816 B | — |
    | `ets/sourceMaps.map` | 350,671 B | 已移除 | −350,671 B |

    注：中间验证构建（`DZHZ_BUILD_TYPE=debug DZHZ_HVIGOR_MODE=release`）体积为 71,363,278 B，SHA-256 `87fb15abe212da787125bdd283c7e9a32252c4d4fbb4405bea37f59cfa52d3b2`。Wave 1 默认 ARM64 HAP 为 `71,585,438 B（68.27 MiB）`。
  - **ARM64 Release K/N 三方案压测实测（15 GiB RAM + 8 GiB Swap VM）与默认策略**：

    | 方案 | 关键参数 / 环境 | 耗时 | 峰值内存 | 结果与结论 |
    |---|---|---:|---:|---|
    | 全量 Release | 默认 `-Xmx3g`（`konanc` 子进程默认上限） | 5m 54s | ~14 GiB 宿主 | `exit 137` / OOM 于 `BuildDFGPhase`（`ModuleDFGBuilder.build`），未进入 `clang++ -O3` |
    | 方案 1（Release Binary Cache） | `enableReleaseBinaryCache=true` + `smallBinary=true` + `codesizeOpt=true` + `-Xbackend-threads=1` | 10m 59s | ~14 GiB 宿主 | 工具链不支持：CPF `2.4.21-0.1.0` 缺失 `ohos_arm64-optSTATIC-system` 缓存且 `ComposePlugin` 强制 `cacheKind=none`；`exit 137` / OOM 于 `ModuleDFGBuilder.build` |
    | 方案 2（裁切 7 个 IR Phase + ThinLTO） | `gradle.projectsEvaluated` 禁用 `BuildDFG` 等 7 个 Phase + `smallBinary=true` + `codesizeOpt=true` + `enableThinLTO=true` + `thinLtoJobs=2` + `-Pkotlin.native.jvmArgs=-Xmx10g` + `-Dorg.gradle.jvmargs=-Xmx2g` + `LD_LIBRARY_PATH`（`libc++.so.1`） | 18m 41s（终止） | **14,190.2 MiB RSS + 8,002.8 MiB Swap（约 22.2 GiB）** | 确认 `BuildDFG` 运行 0 次；完成 `ThinLTO serial preparation and splitting`（168.5s）与 `ThinLtoPreLink`（312.1s），进入 `ld.lld`（`7.1 GiB` RSS）时 `konanc` JVM 仍驻留（`5.0 GiB` RSS + ~`5 GiB` Swap）导致 swap 耗尽 |

    结论：16 GiB 构建机/CI 无法安全承载 Release LTO 或 ThinLTO 链接，默认继续维持 `DZHZ_BUILD_TYPE=debug`（保留 `DZHZ_BUILD_TYPE=release` 供 32+ GiB 构建机显式选用）；`DZHZ_HVIGOR_MODE` 在 `arm64-v8a` 默认 `release`、在 `x86_64` 默认 `debug`。
- [ ] **继续推进 ARM64 Release HAP 目标（≤ 50 / 35 / 25 MiB）与真机验证**：待具备 32+ GiB 内存构建机后完成 Release LTO/ThinLTO 链接，分析依赖体积，并在真机上验收 `compressNativeLibs: true` 与 `buildMode=release`（未开启混淆）的安装、冷启动与运行性能。
