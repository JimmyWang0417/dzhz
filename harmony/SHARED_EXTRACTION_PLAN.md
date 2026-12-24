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

- [ ] **加密与插件校验契约**（iOS 直连和插件最优先需要）：
  - `CasCrypto.kt`（`casRsaPkcs1` / `casSha256` / `casMd5` / `casAesCbc128`）
  - `PluginCrypto.kt`（`verifyPluginEcdsa` / `pluginStreamSha256`）
  - `PluginArchive.kt`、`BoundedZip.kt`、`SelectedZip.kt`
- [ ] **下载、离线任务与分行存储规则**：
  - `RowDocuments.kt`（14 KB，分行文档结构与迁移规则）
  - `ReplayTaskStore.kt`（7.9 KB，思源回放任务状态/合并/重试）
  - `AssetChunks.kt` / `AssetPartition.kt`（9.2 KB，分片下载管理）
  - `SnapshotTransaction.kt`（事务快照）
- [ ] **会话隔离与冷启动规则**：
  - `PhoneSession.kt`（`LaunchSession`、`LmsIdentity`、session 存储命名与过期清理）
  - `IdentityMonitors.kt`、`LauncherRegistry.kt`、`StackForm.kt`、`Campus.kt`、`CommunityImages.kt`、`MarkdownPicturesBinding.kt`

---

### 2. 次优（纯非 UI 逻辑）：`harmony/client/src/ohosMain/kotlin/` 里的无 UI 编排与适配器

不涉及页面排版和视觉，可放心与 Android `:app` 对齐收口：

#### P0 — 小岱 Agent 10 个工具适配器与文件桥接（纯数据委托，不碰 UI）
- [ ] 10 个纯委托式工具适配器统一收进 `:feature:agent` / `:core`：
  - `ScheduleAgent.ohos.kt`、`AgentActivities.ohos.kt`、`AgentAttendance.ohos.kt`、`CouponAgent.ohos.kt`、`TextbookAgent.ohos.kt`、`FacultyAgent.ohos.kt`、`SchoolCourseAgent.ohos.kt`、`FitnessAgent.ohos.kt`、`AgentGrades.ohos.kt`、`ZyxfAgent.ohos.kt`
- [ ] `PhoneAgent.kt`（9.3 KB）、`AgentFiles.ohos.kt`（7.7 KB）：仅收数据与工具注入，UI 侧随上游。

#### P1 — 通知、后台轮询与提醒规则（纯后台逻辑）
- [ ] `NoticeDelivery.kt`（13.0 KB）：站内通知订阅、拉取、去重与派发逻辑。
- [ ] `LibraryReminders.ohos.kt`（6.2 KB）、`CampusReminders.ohos.kt`（3.9 KB）、`ScheduleNotice.ohos.kt`（3.7 KB）、`LocalReminders.ohos.kt`（1.9 KB）、`ReminderSession.ohos.kt`（0.4 KB）：与 Android `*WatchWorker.kt` 共享检测/去重规则。
- [ ] `PhoneInbox.kt`（3.6 KB）：消息中心状态同步。

#### P1 — 离线教材、回放下载、插件宿主与归档（纯数据/文件状态机）
- [ ] `ArchiveBackends.ohos.kt`（15.0 KB）：归档打包/校验/导入导出流程（仅底层文件 I/O 留平台）。
- [ ] `LocalTextbooks.ohos.kt`（8.9 KB）、`OnlineTextbooks.ohos.kt`（1.4 KB）：教材缓存索引与离线读取。
- [ ] `ReplayDownloads.ohos.kt`（8.7 KB）、`AssetStore.ohos.kt`（6.1 KB）、`LmsFiles.ohos.kt`（4.2 KB）、`StagedExport.ohos.kt`（3.8 KB）、`TranscriptSave.ohos.kt`（2.8 KB）、`BackgroundTransfer.ohos.kt`（1.5 KB）。
- [ ] `PluginHost.ohos.kt`（8.3 KB）、`PluginFiles.ohos.kt`（2.7 KB）：插件安装、解压与状态管理。

#### P2 — 各业务页数据源装配（Host / Source）
- [ ] `PhoneSourcesLms.kt`（9.7 KB）、`Schedule.kt`（7.3 KB）、`PhoneCalendar.kt`（6.8 KB）、`Study.kt`（4.9 KB）、`Sports.ohos.kt`（4.8 KB）、`PhoneSources.kt`（4.5 KB）、`CalendarImages.ohos.kt`（4.3 KB）、`CampusHostsLibrary.kt`（4.3 KB）、`KtorDirectory.kt`（4.2 KB）、`HomeSources.ohos.kt`（3.8 KB）、`Match.ohos.kt`（1.7 KB）、`PhoneUpdates.ohos.kt`（1.0 KB）、`MorePages.kt`（2.1 KB）、`PhoneAccounts.kt`（1.9 KB）。

#### 暂缓（涉及 UI / 壳层，等上游 UI 稳定后再对齐，不提前重写）
- [ ] `PhoneApp.kt`（100.7 KB）：涉及主壳、`PhoneSettings`、页面槽位和乐跑/浏览器内嵌壳，**跟随上游 `dev` 的 UI 演进再薄化，不提前重写**。
- [ ] `PhoneBrowser.kt`（20.0 KB）、`WebStage.ohos.kt`（2.2 KB）：仅抽 URL / Cookie / 认证跳转等纯规则，不重做浏览器壳 UI。

---

## 二、已抽到共享层、可按批向上游 `dev` 拆 PR 的部分

1. [ ] **PR 1（极低冲突，纯网络/工具，无 UI）**：`:shared:network` 公共协议与工具（`CasQrLogin`、`SchoolCalendarImages`、`SeatQrLink`、`KtorDownloadChunks`、`MarketIndex`、`PluginCatalog`、`PluginSettings`、`DeepSeekSpeechRequest`、`YellowPageApi` 及 3 个单测）
2. [ ] **PR 2（低冲突，纯数据层，iOS 优先）**：`:shared:data` + `:shared:model` 认证/会话（CAS / MFA / WebVPN）与校园业务数据层（课表/学堂/考勤/图书馆/空教室/体育等，建议按域拆 2–3 个 PR）
3. [ ] **PR 3（极低冲突，纯平台能力）**：`:shared:designsystem` 的 Skiko 非 UI 基础设施（`SkiaImage` / `SkiaHeroEncoder` / `SkikoHeroPicker` / `SkikoWindow` / `WindowCorners` / `PlatformSystemBars.skiko.kt` / `SkikoFiles` / `SkikoHandoff` / `Haptics.skiko.kt` / Markdown 解析拆分与单测；**不碰主题与首页视觉组件**）
4. [ ] **PR 4（中低冲突）**：`:shared:navigation` 路由门禁（`MobileRoutePolicy`）与智能小组件仲裁（`widget/smart/*`），需对齐最新 `dev` 的 `AppRoute` / `BottomBarTabs`
5. [ ] **PR 5 / 6（放最后，随上游 UI 走）**：`:core` 手机外壳与 `feature/*` 页面改动——上游正在重构 UI，先合最新 `dev`、以尊重上游 UI 为前提再决定是否拆。

---

## 三、明确保留在 `harmony/` 的纯平台实现（不拆共享）

- **ArkUI / 原生能力 / C-interop**：`Index.ets`、`Host.kt`、`Platform.kt`、`CasCrypto.ohos.kt`、`PluginCrypto.ohos.kt`、`BleGatt.ohos.kt`、`CameraPreview.ohos.kt`、`Location.ohos.kt`、`SpeechCapture.ohos.kt`、`VideoPlayer.ohos.kt`、`ReportViewer.ohos.kt`、`ReportEnvironment.ohos.kt`、`GameAudio.ohos.kt`、`GameSurface.ohos.kt`、`ReplayRdb.ohos.kt`、`DeferredWork.ohos.kt`、`WindowBrightness.ohos.kt`、`SensitiveContent.ohos.kt`、`FeedbackDevice.ohos.kt`、`DefaultNetwork.ohos.kt`、`Engine.kt`、`NativeLock.ohos.kt`、`CasClock.ohos.kt`、`CacheDirectory.ohos.kt`、`PublicAudio.ohos.kt`
- **鸿蒙桌面卡片**：`SmartForm.ohos.kt`、`ScheduleForms.ohos.kt`、`LauncherForms.ohos.kt`
- **薄 `actual` 桥接**：`PhotoPicker.ohos.kt`、`ProfileAvatar.ohos.kt`、`ImageDecode.ohos.kt`、`SharePng.ohos.kt`、`ZipCodec.ohos.kt`、`ZipText.ohos.kt`、`TextFile.ohos.kt`、`Dialer.ohos.kt`、`Share.ohos.kt`、`HeroImageApi.ohos.kt`、`LiquidBackground.ohos.kt`、`CouiGlassBarSeam.ohos.kt`、`Miuix.ohos.kt`
