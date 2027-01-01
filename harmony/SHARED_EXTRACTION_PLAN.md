# 鸿蒙分支共享层收口与拆 PR 待办清单

本文记录 `feat/harmonyos` 分支中：
1. **已抽到共享层、待拆 PR 合入上游 `dev`** 的模块；
2. **仍留在 `harmony/` 但可复用到共享层**的代码（优先处理，避免后续 Android / iOS / HarmonyOS 三端重复维护）。

> 说明：
> - 液体头图、玻璃底栏与页面采样层已通过上游 PR #1162 合入 `dev`；本清单以此为基线整理。
> - **核心策略（无痛删副本，最终 `harmony/` 只留纯平台能力）**：
>   - **非 UI 逻辑先拆 PR 合入 `dev`**：优先把加密、网络协议、数据层、存储、提醒、Agent 工具适配器等与 UI 无关的代码抽进 `:shared:*` 并提 PR；合入后直接删掉 `harmony/` 里的本地副本，Android / iOS / 鸿蒙三端共用。
>   - **UI 与主壳随上游演进自然退场**：上游 `dev` 正在持续重构界面 UI（如 #1155 底栏、#1163 主题与首页头部），且 #1172 已明确新功能一律写在公共层；因此**涉及 UI / 外壳 / 页面装配的部分不提前重写或自造抽象**，等上游在公共层稳定后合一次 `dev`，直接删掉 `harmony/` 对应的旧胶水、只留薄绑定。

---

## 一、优先处理：仍在 `harmony/` 但应抽入共享层的部分

### 1. 最高优：已是纯 `commonMain`、完全不碰 UI（位于 `harmony/client/src/commonMain/kotlin/`）

零平台依赖、零 UI 耦合，最不容易和上游 UI 重构撞车，可直接迁入 `:shared:*`：

- [x] **加密与插件校验契约（已抽入共享层）**：
  - `CasCrypto.kt` → `shared/data/src/commonMain/kotlin/com/xjtu/toolbox/auth/CasCrypto.kt`（`CasCrypto.ohos.kt` 的 `aesCfb128` 别名已移除，调用方统一改用 `webVpnAesCfb128`）
  - `PluginCrypto.kt` → `shared/data/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginCrypto.kt`
  - `BoundedZip.kt`、`SelectedZip.kt` → `shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/{BoundedZip.kt,SelectedZip.kt}`
- [ ] **插件归档（保持排除/不改动）**：
  - `PluginArchive.kt`（仍留在 `harmony/client/src/commonMain/kotlin/`，插件工作本轮排除）
- [x] **分行存储与事务契约（已抽入共享层）**：
  - `RowDocuments.kt`、`SnapshotTransaction.kt`、`ReplayDatabase.kt`（自 `ReplayTaskStore.kt` 拆出 `ReplayRow` / `ReplayDatabase`）→ `shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/{RowDocuments.kt,SnapshotTransaction.kt,ReplayDatabase.kt}`
- [ ] **下载与离线任务规则（仍在 `harmony/client/src/commonMain/kotlin/`）**：
  - `ReplayTaskStore.kt`（7.9 KB，因使用 `Dispatchers.IO` 暂留 `harmony/client/src/commonMain/kotlin/`，仅复用共享 `ReplayRow` / `ReplayDatabase`）
  - `AssetChunks.kt` / `AssetPartition.kt`（9.2 KB，分片下载管理）
- [x] **身份监控契约（已抽入共享层）**：
  - `IdentityMonitors.kt` → `shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/IdentityMonitors.kt`
- [ ] **会话隔离与冷启动规则（仍在 `harmony/client/src/commonMain/kotlin/`）**：
  - `PhoneSession.kt`（`LaunchSession`、`LmsIdentity`、session 存储命名与过期清理）
  - `LauncherRegistry.kt`、`StackForm.kt`、`Campus.kt`
- [x] **社区/Markdown 图片 `commonMain`/`ohosMain` 解耦**：
  - `CommunityImages.kt`、`MarkdownPicturesBinding.kt` 已改为 `expect` 声明，具体调用迁至 `ohosMain/CommunityImages.ohos.kt`（`actual`），使 `shared/data/src/ktorMain` 干净留在 `ohosMain`（仅薄绑定保留）。

---

### 2. 次优（纯非 UI 逻辑）：`harmony/client/src/ohosMain/kotlin/` 里的无 UI 编排与适配器

不涉及页面排版和视觉，可放心与 Android `:app` 对齐收口：

#### P0 — 小岱 Agent 工具适配器与文件桥接（纯数据委托，不碰 UI）
- [x] **公共工具契约与鸿蒙薄接线（已完成收口，待随 PR 拆分合入）**：
  - `CommunityPostAgentTools.kt` 已由 `app/` 迁至 `data/src/commonMain/kotlin/com/xjtu/toolbox/agent/CommunityPostAgentTools.kt`，并纳入 `harmony/client/build.gradle.kts` 的 `portableSources`。
  - `feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/LmsAgentQueries.kt` 新增 `saveAttachment`（配套 `LmsAgentQueriesTest.kt`）。
  - `feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/ReviewedAcademicTools.kt` 已对齐 `preference`、`todo` 写、`add_schedule_event`、`read_current_page`、`save_file`、`activity` 写，以及 `honoredCapabilities`、`allowsPostProposal`、`executeTodoAdd`、`executeConfirmedActivity`（配套 `ReviewedAcademicToolsTest.kt`）。
  - `core/src/commonMain/kotlin/com/xjtu/toolbox/agent/MobileAgentModules.kt` 已接入 `venue` 与 `mobileAddScheduleEvent`（配套 `MobileAgentModulesTest.kt`）；`core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileApplication.kt` 已按生命周期激活/停用 `PidaiPageHost`。
  - 鸿蒙侧 `ZyxfAgent.ohos.kt`（`canSave = true`）、`PhoneAgent.kt`、`PhoneAccounts.kt` 已收敛为薄接线；`AgentActivities.ohos.kt` 已删除并迁入 `shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/agent/KtorAgentActivities.kt`（配套 `harmony/tests/src/jvmTest/kotlin/AgentSharedContractsTest.kt`、`KtorAdaptersTest.kt`）。
- [x] **Agent Ktor 适配器（已抽入 `shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/agent/`）**：
  - `KtorAgentTitleGen.kt`（`PhoneAgent.generateTitle` 委托）、`KtorAgentGrades.kt`（`AgentGrades.ohos.kt` 已删除）、`KtorAgentActivities.kt`（`AgentActivities.ohos.kt` 已删除，并修复 `writeAgentActivity` 使用 `interactive = true`）。
- [x] 其余原委托式适配器已全部迁入 `data/src/ktorMain/kotlin/com/xjtu/toolbox/agent/KtorAgentQueries.kt`（Batch E 已删除原 8 个 `*Agent*.ohos.kt` 文件）：
  - `ScheduleAgent.ohos.kt`、`AgentAttendance.ohos.kt`、`CouponAgent.ohos.kt`、`TextbookAgent.ohos.kt`、`FacultyAgent.ohos.kt`、`SchoolCourseAgent.ohos.kt`、`FitnessAgent.ohos.kt`、`ZyxfAgent.ohos.kt`
- [ ] `AgentFiles.ohos.kt`（7.7 KB）：仅收数据与工具注入，UI 侧随上游。

#### P1 — 通知、后台轮询与提醒规则（纯后台逻辑）
- [x] `ReminderSession.ohos.kt` 已删除并合入 `shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/auth/ReminderSession.kt`（默认 `CampusWebVpnCodec(::webVpnAesCfb128)` 并提供 `withReminderSession`）。
- [ ] `NoticeDelivery.kt`（13.0 KB）：站内通知订阅、拉取、去重与派发逻辑。
- [ ] `LibraryReminders.ohos.kt`（6.2 KB）、`CampusReminders.ohos.kt`（3.9 KB）、`ScheduleNotice.ohos.kt`（3.7 KB）、`LocalReminders.ohos.kt`（1.9 KB）：与 Android `*WatchWorker.kt` 共享检测/去重规则。
- [ ] `PhoneInbox.kt`（3.6 KB）：消息中心状态同步。

#### P1 — 离线教材、回放下载、插件宿主与归档（纯数据/文件状态机）
- [x] **设置页全量非凭据归档导入编排**：核心流程已抽至 `feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/SharedArchiveImport.kt`（配套 `SharedArchiveImportTest.kt`）与 `MobileArchivePreference.kt`（`FullArchiveImportPreference`）；`ArchiveBackends.ohos.kt` 仅保留平台薄映射与 `isInternalRowNamespace` 过滤（配套 `ArchiveImportContractTest.kt`）。
- [ ] `LocalTextbooks.ohos.kt`（8.9 KB）、`OnlineTextbooks.ohos.kt`（1.4 KB）：教材缓存索引与离线读取。
- [ ] `ReplayDownloads.ohos.kt`（8.7 KB）、`AssetStore.ohos.kt`（6.1 KB）、`LmsFiles.ohos.kt`（4.2 KB）、`StagedExport.ohos.kt`（3.8 KB）、`TranscriptSave.ohos.kt`（2.8 KB）、`BackgroundTransfer.ohos.kt`（1.5 KB）。
- [ ] `PluginHost.ohos.kt`（8.3 KB）、`PluginFiles.ohos.kt`（2.7 KB）：插件安装、解压与状态管理（**本轮排除/不改动**）。

#### P2 — 各业务页数据源装配（Host / Source）
- [x] `Sports.ohos.kt` 的 `HarmonySports` / `phoneFitnessSource` 已委托至 `shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/account/KtorSports.kt`（含 `ktorFitnessSource`）；Batch E 已将其余部分收敛为仅保留 `RunWindow`。
- [x] Batch E 已删除并迁移以下文件：
  - `PhoneSourcesLms.kt` → `shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/KtorLmsIdentity.kt` + `shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/lms/KtorLmsSource.kt`
  - `PhoneSources.kt` → `shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/card/KtorCampusCard.kt` + `shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/auth/PublicRequest.kt`（`ktorCampusPublicClient`）+ `data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/KtorPublicFeeds.kt`
  - `KtorDirectory.kt`、`CampusHostsLibrary.kt`、`Schedule.kt`、`HomeSources.ohos.kt`、`Match.ohos.kt` → `data/src/ktorMain/kotlin/com/xjtu/toolbox/{officialservices/KtorDirectory.kt,library/KtorLibraryHost.kt,schedule/KtorScheduleHost.kt,home/KtorHomeSources.kt,social/KtorMatchHost.kt}`（另有 `sports/KtorSportsWriteStore.kt`）
  - `MorePages.kt` → `data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/{KtorMobileHomeWiring.kt,KtorCampusPagesWiring.kt,KtorWebPluginPage.kt}`
- [ ] 仍保留在 `harmony/client/src/ohosMain/kotlin/` 的平台适配：`PhoneCalendar.kt`（6.8 KB）、`Study.kt`（4.9 KB）、`CalendarImages.ohos.kt`（4.3 KB）、`PhoneUpdates.ohos.kt`（1.0 KB）。

#### 主壳拆分与暂缓项
- [x] **`PhoneApp.kt` 已删除（Batch E）**：
  - 纯 Compose 移动端助手 → `core/src/commonMain/kotlin/com/xjtu/toolbox/{main/MobileEmbeddedBrowser.kt,sports/MobileSportsRunScreen.kt,main/MobileAuthExpiry.kt,main/MobileAgentScreen.kt}`
  - 平台无关 Ktor 移动壳与接线 → `data/src/ktorMain/kotlin/com/xjtu/toolbox/mobile/{KtorMobilePlatform.kt,KtorMobileSettings.kt,KtorMobileAcademicTools.kt,KtorMobileHomeWiring.kt,KtorWebPluginPage.kt,KtorCampusPagesWiring.kt,KtorMobileSession.kt}`
  - 鸿蒙端仅保留零 `@Composable` 的薄能力绑定 `harmony/client/src/ohosMain/kotlin/HarmonyMobilePlatform.kt`，由 `Host.kt` 调用 `ktorMobileSession`。
- [ ] `PhoneBrowser.kt`（20.0 KB）、`WebStage.ohos.kt`（2.2 KB）：**UI 壳明确暂缓**；仅已完成 URL / Cookie / 跳转拦截等纯规则与边界对齐（见下文）。

---

## 二、已抽到共享层、可按批向上游 `dev` 拆 PR 的部分

1. [ ] **PR 1（极低冲突，纯网络/工具，无 UI）**：`:shared:network` 公共协议与工具（`CasQrLogin`、`SchoolCalendarImages`、`SeatQrLink`、`KtorDownloadChunks`、`MarketIndex`、`PluginCatalog`、`PluginSettings`、`DeepSeekSpeechRequest`、`YellowPageApi`、`SchoolLinksRules` 及单测）
2. [ ] **PR 2（低冲突，纯数据层，iOS 优先）**：`:shared:data` + `:shared:model` 认证/会话（CAS / MFA / WebVPN）与校园业务数据层（课表/学堂/考勤/图书馆/空教室/体育等，建议按域拆 2–3 个 PR）
3. [ ] **PR 3（极低冲突，纯平台能力）**：`:shared:designsystem` 的 Skiko 非 UI 基础设施（`SkiaImage` / `SkiaHeroEncoder` / `SkikoHeroPicker` / `SkikoWindow` / `WindowCorners` / `PlatformSystemBars.skiko.kt` / `SkikoFiles` / `SkikoHandoff` / `Haptics.skiko.kt` / Markdown 解析拆分与单测；**不碰主题与首页视觉组件**）
4. [ ] **PR 4（中低冲突）**：`:shared:navigation` 路由门禁（`MobileRoutePolicy`）与智能小组件仲裁（`widget/smart/*`），需对齐最新 `dev` 的 `AppRoute` / `BottomBarTabs`
5. [ ] **PR 5 / 6（放最后，随上游 UI 走）**：`:core` 手机外壳与 `feature/*` 页面改动——上游正在重构 UI，先合最新 `dev`、以尊重上游 UI 为前提再决定是否拆。

### 本轮已在当前工作树完成的收口与对齐（非插件、非 UI 壳）

- [x] **设置全量非凭据归档导入**：`feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/SharedArchiveImport.kt` + `SharedArchiveImportTest.kt`、`MobileArchivePreference.kt`（`FullArchiveImportPreference`）、`ArchiveBackends.ohos.kt` 薄映射 + `ArchiveImportContractTest.kt`。
- [x] **Agent 共享工具与鸿蒙薄接线**：`CommunityPostAgentTools.kt`（移至 `data/src/commonMain/kotlin/com/xjtu/toolbox/agent/` 并加入 `portableSources`）、`LmsAgentQueries.saveAttachment`（+ `LmsAgentQueriesTest.kt`）、`ReviewedAcademicTools.kt`（`preference` / `todo` 写 / `add_schedule_event` / `read_current_page` / `save_file` / `activity` 写 / `honoredCapabilities` / `allowsPostProposal` / `executeTodoAdd` / `executeConfirmedActivity`，+ `ReviewedAcademicToolsTest.kt`）、`MobileAgentModules.kt`（`venue` / `mobileAddScheduleEvent`，+ `MobileAgentModulesTest.kt`）、`core/.../MobileApplication.kt`（生命周期激活 `PidaiPageHost`）、`PhoneAgent.kt`、`PhoneAccounts.kt` + `AgentSharedContractsTest.kt`（原 `AgentActivities.ohos.kt`、`AgentGrades.ohos.kt` 及 Batch E 的 8 个 `*Agent*.ohos.kt` 均已删除）。
- [x] **思源浏览器会话交接与扫码边界**：`BrowserSessionHandoff.kt`（`BrowserLoginScope.LMS_WEB`）+ `CampusSession.lmsBrowserCookies`、`SchoolLinksRules.kt`（+ `SchoolLinksRulesTest.kt`）、`PhoneBrowser.kt`（`silent` 静默拦截提示）与 `KtorDirectory.kt`（`browserCarriesCampusSession` / `BrowserLoginScope`）、`SessionManager.qrTransport` 移至 `app/src/main/java/com/xjtu/toolbox/qrlogin/AppCasQrTransport.kt` + `LmsBrowserCookiesTest.kt`。
- [x] **Android Room ↔ Harmony RDB 对齐**：`shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/CollectionRows.kt`、`ArchiveBackends.ohos.kt`（`isInternalRowNamespace`）、`app/src/main/java/com/xjtu/toolbox/data/RecordCodec.kt`（`calendar_sync_*`、`agent_shares`、`v2_*`）+ `RecordCodecTest.kt`、`RecordArchiveTest.kt`、`ReplayTaskStoreTest.kt`。
- [x] **社区图片 `commonMain`/`ohosMain` 解耦与协程导入修正**：`CommunityImages.kt` / `MarkdownPicturesBinding.kt`（`expect`）+ `CommunityImages.ohos.kt`（`actual`），`shared/data/src/ktorMain` 保持在 `ohosMain`；`BundledText.ohos.kt` 补齐 `import kotlinx.coroutines.IO`。
- [x] **场馆闭馆提示异常共享恢复**：`shared/data/src/commonMain/kotlin/com/xjtu/toolbox/venue/VenueApiCore.kt` 已恢复 `isClosedNotice` 判断与默认 `VenueClosedNoticeException`（`closedError`），`shared/data/src/jvmAndAndroidMain/kotlin/com/xjtu/toolbox/venue/VenueApi.kt` 保留 `VenueClosedException` 并委托传入。
- [x] **纯 `commonMain` 与 `ktorMain` 抽离收口（含构建脚本清理）**：
  - `shared/data/src/commonMain/kotlin/com/xjtu/toolbox/auth/CasCrypto.kt`（已移除 `CasCrypto.ohos.kt` 的 `aesCfb128` 别名，调用方统一改用 `webVpnAesCfb128`）、`shared/data/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginCrypto.kt`（`PluginArchive.kt` 仍按插件排除未动）。
  - `shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/{BoundedZip.kt,SelectedZip.kt,IdentityMonitors.kt,RowDocuments.kt,SnapshotTransaction.kt,ReplayDatabase.kt}`（`ReplayTaskStore.kt` 因使用 `Dispatchers.IO` 暂留 `harmony/client/src/commonMain/kotlin/` 并复用 `ReplayRow` / `ReplayDatabase`）。
  - `shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/agent/{KtorAgentTitleGen.kt,KtorAgentGrades.kt,KtorAgentActivities.kt}`（`AgentGrades.ohos.kt` 与 `AgentActivities.ohos.kt` 已删除；修复 `writeAgentActivity` 使用 `interactive = true`；`PhoneAgent.generateTitle` 委托 `KtorAgentTitleGen`）。
  - `shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/account/KtorSports.kt`（`Sports.ohos.kt` 委托 `KtorSports` / `ktorFitnessSource`，Batch E 已将 `Sports.ohos.kt` 精简为仅保留 `RunWindow`）。
  - `shared/data/src/ktorMain/kotlin/com/xjtu/toolbox/auth/ReminderSession.kt`（合入已删除的 `ReminderSession.ohos.kt`，默认 `CampusWebVpnCodec(::webVpnAesCfb128)` 并新增 `withReminderSession`）；配套新增 `harmony/tests/src/jvmTest/kotlin/KtorAdaptersTest.kt`。
  - 退役 `harmony/cas-sources.txt`：`harmony/client/build.gradle.kts` 与 `harmony/tests/build.gradle.kts` 改为直接引入 `shared/data/src/commonMain/kotlin` 全量目录，`harmony/tests/build.gradle.kts` 移除已抽离文件及过期 `**/archive/ArchivePaths.kt`。
- [x] **Wave 1–2 接线与缺陷修复（RDB / 归档 / Agent / 浏览器 / 日历 / 会话 / 首页 / SmartCard / 提醒）**：
  - **RDB 与归档**：`CollectionRows.kt` 放宽单段后缀匹配并修复空 `sbh` 键值判断，新增 `rowKeys` / `lastRow` / `prepend` / `appendBounded`；`Host.kt` 接入 `LibraryLogRowBackend` 与 `FeedbackStore.prependTicket`；`ReplayRdb.ohos.kt` 对齐 `FileStore(path, retainCorrupt)`；`ArchiveRegistry.kt` 补齐 `library_log` / `major_history` / `lms_submit_log` / `lms_due`；`ArchiveBackends.ohos.kt` 改为 `store.withFreshSnapshot` 逐键读取；`AppSkins.reload()` 与 `LmsSubmitLog.clearAccount` 补齐接线（`PhoneAccounts.kt` 同步清理 `LibraryLog` 与 `LmsSubmitLog`）。
  - **Agent**：`AgentViewModel.kt` 补齐可见 MCP 工具按配置/账号缓存与回合归属校验；`AgentWelcomeFacts.kt` 接入 `ChatterFactsLoader.of`；`ReviewedAcademicTools.kt` / `RoomAgentQueries.kt` 透传 `hasRoomLocation` / `here`；`PhoneAgent.kt` 接入 `Dispatchers.IO`、`greetingName`、`generateTitle` 与公网 HTTPS `PhoneAgentImages`（+ `AgentSessionLifecycleTest.kt` / `ReviewedAcademicToolsTest.kt` / `AgentSharedContractsTest.kt`）。
  - **浏览器与日历**：`PhoneBrowser.kt` 与 `Index.ets` 对齐 `APP_UA` 自定义 UA、`httpsSubdomain` 裸域边界、`silent` 非手势外链拦截与手势来源判断；`WebFiles.ets` 补充 `image/*` / `video/*` / `audio/*` / `text/*` 通配符扩展名映射；`PhoneCalendar.kt` / `CalendarRead.ets` 补齐 `openAppSettings()` / `calendarReadSettings`（+ `bridge.test.mjs`）。
  - **会话 / 首页 / SmartCard / 提醒**：`CampusSession.kt` 补齐资料/考勤等会话调用（+ `CampusSessionTest.kt`）；`MobileDashboard.kt` 新增 `previewLoaded`、`MobileHomeAccountStats.kt` 使用 `formatFixed(n, 1)`、`MobileApplication.kt` 接入 `PageWallpaperHost` 与 `AppSkins.current`；`HomeSources.ohos.kt`（Batch E 已迁入 `data/src/ktorMain/kotlin/com/xjtu/toolbox/home/KtorHomeSources.kt`）接入 `LibraryPages.parseCards` / `LibraryLog` / 座位卡片登记计划；`SmartForm.ohos.kt`、`LauncherForms.ohos.kt`、`LauncherUpdates.ets` 补齐 `SmartCard` 餐时与课程/待办边界刷新及 `FormCalendar` 传入（+ `launcher-updates.test.mjs`）；`CampusReminderWork.kt` / `CampusReminders.ohos.kt` / `LibraryReminders.ohos.kt` 接入 `quietUntil`（`AutoQuietPolicy.combineBulletinDeadlines` + `PluginQuietRequests.focusUntilMs`）、`TermReportGrades.recordGraded` 与卡片更新触发；`LmsDueStore.kt` 优先读取 `lms_due_items_v2`，回退读取旧键，写入时保留截止来源并同步收纳。
- [x] **Batch E 结构瘦身（删除 `PhoneApp.kt` + 16 个非平台文件）**：
  - 删除 `harmony/client/src/ohosMain/kotlin/` 下 17 个非平台业务/UI/Ktor 编排文件：`PhoneApp.kt`、`MorePages.kt`、`PhoneSourcesLms.kt`、`PhoneSources.kt`、`KtorDirectory.kt`、`CampusHostsLibrary.kt`、`Schedule.kt`、`HomeSources.ohos.kt`、`Match.ohos.kt` 及 8 个 `*Agent*.ohos.kt`。
  - 纯 Compose 助手迁入 `core/src/commonMain/kotlin/`（保持 WasmJs 安全）；Ktor LMS/校园卡/公开客户端迁入 `shared/data/`；平台无关 Ktor 移动壳与宿主/Agent 编排迁入 `data/src/ktorMain/kotlin/`；鸿蒙端仅保留零 `@Composable` 的 `HarmonyMobilePlatform.kt`，并配套 `KtorLmsAndCardTest.kt`。
- 范围保持：`PhoneBrowser.kt` UI 壳继续暂缓；所有插件相关改造继续忽略/未改动。

---

## 三、明确保留在 `harmony/` 的纯平台实现（不拆共享）

- **ArkUI / 原生能力 / C-interop**：`Index.ets`、`Host.kt`、`HarmonyMobilePlatform.kt`、`Platform.kt`、`CasCrypto.ohos.kt`、`PluginCrypto.ohos.kt`、`BleGatt.ohos.kt`、`CameraPreview.ohos.kt`、`Location.ohos.kt`、`SpeechCapture.ohos.kt`、`VideoPlayer.ohos.kt`、`ReportViewer.ohos.kt`、`ReportEnvironment.ohos.kt`、`GameAudio.ohos.kt`、`GameSurface.ohos.kt`、`ReplayRdb.ohos.kt`、`DeferredWork.ohos.kt`、`WindowBrightness.ohos.kt`、`SensitiveContent.ohos.kt`、`FeedbackDevice.ohos.kt`、`DefaultNetwork.ohos.kt`、`Engine.kt`、`NativeLock.ohos.kt`、`CasClock.ohos.kt`、`CacheDirectory.ohos.kt`、`PublicAudio.ohos.kt`
- **鸿蒙桌面卡片**：`SmartForm.ohos.kt`、`ScheduleForms.ohos.kt`、`LauncherForms.ohos.kt`
- **薄 `actual` 桥接**：`PhotoPicker.ohos.kt`、`ProfileAvatar.ohos.kt`、`ImageDecode.ohos.kt`、`SharePng.ohos.kt`、`ZipCodec.ohos.kt`、`ZipText.ohos.kt`、`TextFile.ohos.kt`、`Dialer.ohos.kt`、`Share.ohos.kt`、`HeroImageApi.ohos.kt`、`LiquidBackground.ohos.kt`、`CouiGlassBarSeam.ohos.kt`、`Miuix.ohos.kt`、`CommunityImages.ohos.kt`、`BundledText.ohos.kt`（含 `import kotlinx.coroutines.IO`）
