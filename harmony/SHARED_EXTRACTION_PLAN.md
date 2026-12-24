# 鸿蒙分支共享层收口与拆 PR 待办清单

本文记录 `feat/harmonyos` 分支中：
1. **已抽到共享层、待拆 PR 合入上游 `dev`** 的模块；
2. **仍留在 `harmony/` 但可复用到共享层**的代码（优先处理，避免后续 Android / iOS / HarmonyOS 三端重复维护）。

> 说明：液体头图、玻璃底栏与页面采样层已通过上游 PR #1162 合入 `dev`；本清单以此为基线整理。

---

## 一、优先处理：仍在 `harmony/` 但应抽入共享层的部分

### 1. 已是纯 `commonMain`、零平台依赖（位于 `harmony/client/src/commonMain/kotlin/`）

可直接迁入 `:shared:*`，供 Android / iOS / 鸿蒙三端共用：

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

### 2. 仍在 `harmony/client/src/ohosMain/kotlin/` 的可共享宿主/编排层

所有业务页 UI 本体已复用共享 `*Screen` / `Mobile*Page`，重复点主要集中在与 Android `:app` 高度对称的宿主装配、会话编排和工具适配层（按推荐优先级排序）：

#### P0 — 主壳装配与设置宿主
- [ ] `PhoneApp.kt`（100.7 KB）：拆出 `MobilePages` 22 个页面槽位的共享装配、`phoneSession` 公共编排、`PhoneSettings`（通知/数据隐私/更新/项目故事/小岱设置宿主）、乐跑 `liveRunScreen` 窗口装配、浏览器渲染槽 `renderBrowser`、LMS 通知已读确认。
- [ ] `MorePages.kt`（2.1 KB）、`PhoneAccounts.kt`（1.9 KB）：公共 `HttpClient`、`publicHomeFeeds`、`FacultyImages` 缓存。

#### P0 — 小岱 Agent 宿主与 10 个工具适配器
- [ ] `PhoneAgent.kt`（9.3 KB）、`AgentFiles.ohos.kt`（7.7 KB）：与 Android `AndroidAgentHost.kt` 对齐收口。
- [ ] 10 个纯委托式工具适配器统一收进 `:feature:agent` / `:core`：
  - `ScheduleAgent.ohos.kt`、`AgentActivities.ohos.kt`、`AgentAttendance.ohos.kt`、`CouponAgent.ohos.kt`、`TextbookAgent.ohos.kt`、`FacultyAgent.ohos.kt`、`SchoolCourseAgent.ohos.kt`、`FitnessAgent.ohos.kt`、`AgentGrades.ohos.kt`、`ZyxfAgent.ohos.kt`

#### P1 — 浏览器与网页会话状态机
- [ ] `PhoneBrowser.kt`（20.0 KB）、`WebStage.ohos.kt`（2.2 KB）：校内 URL 状态、WebVPN 转换、认证跳转过滤、下载命名与结果回调、插件网页会话、乐跑防误退状态机（与 Android `BrowserScreen.kt` 共享核心状态逻辑，两端仅留 WebView / ArkWeb 绑定）。

#### P1 — 通知、后台轮询与提醒编排
- [ ] `NoticeDelivery.kt`（13.0 KB）：站内通知订阅、拉取、去重与派发编排。
- [ ] `LibraryReminders.ohos.kt`（6.2 KB）、`CampusReminders.ohos.kt`（3.9 KB）、`ScheduleNotice.ohos.kt`（3.7 KB）、`LocalReminders.ohos.kt`（1.9 KB）、`ReminderSession.ohos.kt`（0.4 KB）：与 Android `*WatchWorker.kt` 共享检测/去重规则。
- [ ] `PhoneInbox.kt`（3.6 KB）：消息中心状态同步。

#### P2 — 各业务页 Host / Source 装配层
- [ ] `PhoneSourcesLms.kt`（9.7 KB）：思源学堂数据源、SSO 预热与前台缓存。
- [ ] `Schedule.kt`（7.3 KB）、`PhoneCalendar.kt`（6.8 KB）：课表宿主、自定义课程与系统日历同步编排（对应 Android `AppScheduleHost.kt` / `AndroidCalendarSync.kt`）。
- [ ] `Study.kt`（4.9 KB）、`Sports.ohos.kt`（4.8 KB）、`PhoneSources.kt`（4.5 KB）、`CalendarImages.ohos.kt`（4.3 KB）、`CampusHostsLibrary.kt`（4.3 KB）、`KtorDirectory.kt`（4.2 KB）、`HomeSources.ohos.kt`（3.8 KB）、`Match.ohos.kt`（1.7 KB）、`PhoneUpdates.ohos.kt`（1.0 KB）。

#### P2 — 离线教材、回放下载、插件宿主与归档
- [ ] `ArchiveBackends.ohos.kt`（15.0 KB）：归档打包/校验/导入导出流程（仅底层文件 I/O 留平台）。
- [ ] `LocalTextbooks.ohos.kt`（8.9 KB）、`OnlineTextbooks.ohos.kt`（1.4 KB）：教材缓存索引与离线读取。
- [ ] `ReplayDownloads.ohos.kt`（8.7 KB）、`AssetStore.ohos.kt`（6.1 KB）、`LmsFiles.ohos.kt`（4.2 KB）、`StagedExport.ohos.kt`（3.8 KB）、`TranscriptSave.ohos.kt`（2.8 KB）、`BackgroundTransfer.ohos.kt`（1.5 KB）。
- [ ] `PluginHost.ohos.kt`（8.3 KB）、`PluginFiles.ohos.kt`（2.7 KB）：插件安装、解压与状态管理。

---

## 二、已抽到共享层、可按批向上游 `dev` 拆 PR 的部分

1. [ ] **PR 1（极低冲突）**：`:shared:designsystem` Skiko 公共基础设施（`SkiaImage` / `SkiaHeroEncoder` / `SkikoHeroPicker` / `SkikoWindow` / `WindowCorners` / `PlatformSystemBars.skiko.kt` / `SkikoFiles` / `SkikoHandoff` / `Haptics.skiko.kt` / `MobileSearchInput` / Markdown 拆分与单测）
2. [ ] **PR 2（极低冲突）**：`:shared:network` 公共协议与工具（`CasQrLogin`、`SchoolCalendarImages`、`SeatQrLink`、`KtorDownloadChunks`、`MarketIndex`、`PluginCatalog`、`PluginSettings`、`DeepSeekSpeechRequest`、`YellowPageApi` 及 3 个单测）
3. [ ] **PR 3（低冲突，iOS 优先）**：`:shared:data` + `:shared:model` 认证/会话（CAS / MFA / WebVPN）与校园业务数据层（课表/学堂/考勤/图书馆/空教室/体育等，建议按域拆 2–3 个 PR）
4. [ ] **PR 4（中低冲突）**：`:shared:navigation` 路由门禁（`MobileRoutePolicy`）与智能小组件仲裁（`widget/smart/*`），需对齐最新 `dev` 的 `AppRoute` / `BottomBarTabs`
5. [ ] **PR 5（中冲突）**：`:core` 手机公共外壳（`MobileApplication` / `MobileMainShell` / `MobilePageCatalog` / `MobileRouteEntry` / `sports` 定位租约），需先对齐 `dev` 的 #1155 / #1163
6. [ ] **PR 6（放最后）**：`feature/*` 各业务页共享收口（`agent` / `home` / `settings` / `lms` / `schedule` 等）

---

## 三、明确保留在 `harmony/` 的纯平台实现（不拆共享）

- **ArkUI / 原生能力 / C-interop**：`Index.ets`、`Host.kt`、`Platform.kt`、`CasCrypto.ohos.kt`、`PluginCrypto.ohos.kt`、`BleGatt.ohos.kt`、`CameraPreview.ohos.kt`、`Location.ohos.kt`、`SpeechCapture.ohos.kt`、`VideoPlayer.ohos.kt`、`ReportViewer.ohos.kt`、`ReportEnvironment.ohos.kt`、`GameAudio.ohos.kt`、`GameSurface.ohos.kt`、`ReplayRdb.ohos.kt`、`DeferredWork.ohos.kt`、`WindowBrightness.ohos.kt`、`SensitiveContent.ohos.kt`、`FeedbackDevice.ohos.kt`、`DefaultNetwork.ohos.kt`、`Engine.kt`、`NativeLock.ohos.kt`、`CasClock.ohos.kt`、`CacheDirectory.ohos.kt`、`PublicAudio.ohos.kt`
- **鸿蒙桌面卡片**：`SmartForm.ohos.kt`、`ScheduleForms.ohos.kt`、`LauncherForms.ohos.kt`
- **薄 `actual` 桥接**：`PhotoPicker.ohos.kt`、`ProfileAvatar.ohos.kt`、`ImageDecode.ohos.kt`、`SharePng.ohos.kt`、`ZipCodec.ohos.kt`、`ZipText.ohos.kt`、`TextFile.ohos.kt`、`Dialer.ohos.kt`、`Share.ohos.kt`、`HeroImageApi.ohos.kt`、`LiquidBackground.ohos.kt`、`CouiGlassBarSeam.ohos.kt`、`Miuix.ohos.kt`
