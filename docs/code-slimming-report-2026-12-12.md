# 代码精简审阅报告（2026-12-12）

只读审阅，未改代码、未跑构建；路径相对仓库根。「已核实」= 全仓 rg（排除 build/、.claude/）。
主会话抽查：D1（`CampusCardApi` 两张旧关键词表零引用）、D2（`DesktopAccountSection` 零调用）属实。

## 1. 总览（按收益排序）

| # | 做什么 | 文件数 | 估计删减 | 风险 |
|---|---|---|---|---|
| 1 | 删 `CampusCardApi` companion 里两张没人用的旧版食堂关键词表 | 1 | ~34 行 | 低 |
| 2 | 删没人调用的 `DesktopAccountSection` | 1 | ~38 行 | 低 |
| 3 | 删 `SeatPlanFullscreenContent` 外壳和 `SeatPlanUiState.fullscreen`，桌面截图预览直接调 `SeatPlanLandscapeWorkspace` | 2 | ~45 行 | 低 |
| 4 | 5 份私有定点小数格式化改用 `util.formatFixed`；两份相同的 `formatYuan(fen)` 合一 | 7 | ~60 行 | 低 |
| 5 | 补日期文案小工具（分钟数→HH:mm、周几、M月d日），收掉约 35 处手写；EmptyRoom 的两份 `hhmm` 换 `campusClockText` | ~25 | ~60 行 | 低 |
| 6 | 删没人用的 `rememberStableTopPadding` / `followTopBar` 及 3 段相关警告注释 | 3 | ~25 行 | 低 |
| 7 | 删和 `util/JsonExt.kt` 同义的私有 JSON 取值副本 | ~12 | ~40 行 | 低 |
| 8 | 一批零散死代码（见 D5） | ~12 | ~110 行 | 低 |
| 9 | 过期注释：指向已搬走/已删代码的「`:app` 的 X」「`:core` 的 X」约 20 处等 | ~20 | ~40 行 | 低 |
| 10 | 去掉 18 个转发函数的无用 `context` 参数 + 2 个私有 Composable 的无用参数 | ~18 | 去掉 20 处 Suppress | 低 |

## 2. 分类明细

### 2.1 重复实现

**R1 定点小数格式化**：标准版 `shared/model/.../util/NumberText.kt` 的 `formatFixed`。逐行同算法的私有副本：
`ScoreReportModels.kt:28-39`（同名同模块）、`CampusCardAnalysis.kt:480-493`（`fixed` + `money0/1/2`、`percent0`）、`VenueScreen.kt:612-636`（`fixedDigits` + 同名 `money0/1/2`，与 card 包同模块）、`Gpa2048Screen.kt:351-357`（`format2`）、`FitnessModels.kt:101-106`。
后两处少 `isFinite` 判断，仅上游给 NaN/Infinity 时输出会变（从垃圾数字变成 `NaN`）。
另：`CouponScreen.kt:455-460` 与 `PaymentCodeScreen.kt:470-475` 的 `formatYuan(fen)` 逐字相同（同模块），留一份。

**R2 日期时间文案**：
- 分钟数→`HH:mm` 约 13 处（ExamSchedule、ScheduleComponents、AgentToolFormat、ScheduleScreen、UnifiedScheduleContent、DayPlan、HomeStats、AgentTool、DynamicScheduleNotifier、AttendanceWidgetSync、ScheduleWidgetProvider、SmartArbiter、ScheduleWidgetRemoteViewsService）→ 在 `BeijingTime.kt` 加 `minuteOfDayText`。
- `EmptyRoomScreen.kt:145-149`、`EmptyRoomViewModel.kt:368-372` 的 `hhmm` 与已有 `campusClockText` 等价。
- 周几名字表约 20 处 → 提供 `weekdayZh(isoDay)` 与字表常量。
- `DesktopHome.kt:267-269` 与 `WebHomeHost.kt:205-207` 的 `dateLabel` 逐字相同。
- 本地 `pad2`/`pad`/`two` 至少 10 处，可换 `formatTwoDigits`。
- 不并：`HomeHero.clock` 带 24:00/00:00 钳制。

**R3 JSON 宽松取值**：
- 可直接删：`LmsApi.kt:47-54` 的 `safeInt/safeLong/safeBoolean`；`PaymentCodeApi.kt:148-151`、`CouponModels.kt:134-137` 的 `safeLong`；`CouponModels.kt:139-141` 两个 `as?` 壳；`JsScheduleApi.kt:176-177` 与 `LiveRoomApi.kt:135-136` 两份 `str`；`LeaderboardApi.kt:149-150`、`SelfTodoAgentTools.kt:81-82` 的 runCatching 包装；agent 协议解析里 4 份逐字相同的 `str`（AnthropicStreamParser、AgentAnthropicFormat、AgentResponsesFormat、SseAgentTransport）。
- **小心**：`LmsApi.kt:44-45` 私有 `safeString(): String?` 与 util 的 `safeString(default): String` 可空性不同，直接删会让 139 处调用悄悄把 null 变成 `""`；应机械替换成 `safeStringOrNull()`。

### 2.2 死代码

- **D1** `shared/data/.../card/CampusCardApi.kt:75-108`：`FOOD_MERCHANT_KEYS`、`FOOD_SUB_RULES` 零引用，在用的是 `CampusCardAnalysis.kt` 里更新过的那两张。
- **D2** `desktop/.../DesktopSettings.kt:133-170`：`DesktopAccountSection` 零调用（#690 后由「我的」页接替）。
- **D3** `LibrarySeatPlan.kt` 的 `SeatPlanFullscreenContent` 只剩 `RenderCampusExperience.kt:108` 一个截图预览在调；`SeatPlanUiState.fullscreen` 只写不读。
- **D4** `GlassTopBar.kt:105-117`：`rememberStableTopPadding`、`Modifier.followTopBar` 零调用；删后 `CampusCardScreen.kt:309-311`、`PageScaffold.kt:117/212-214` 的警告注释也可删。
- **D5** 零散：`HeroAppearance.kt:152-167` 的 `paletteLabel`/`motionLabel`；`HomeCardGroupScreen.kt:976-983` 的 `defaultGroupIds`；`CampusSportsApi.kt:213-214` 的 `runSummaryFields`；`SystemCalendarSlices.kt:214-216` 的 `systemCalendarDay`；`Editorial.kt:57-93` 的 `EditorialSectionHeader`；`ScoreReportModels.kt:25-26` 的 `formatOneDecimal`；`AppUpdater.kt` 两个「兼容旧签名」的 Boolean 重载（`pickRelease(includePreview)` 只剩测试在用）；`DataCache.kt:59-60` 的 `TERM_TTL_MS`；`AppRouter.kt:97` 从不读的 `scope` 参数；`formatDownloadSize`/`formatFileSize`/`formatSize` 三个纯别名。

### 2.3 冗余实现

- **C1** `ReminderStore.kt:11-25`（8 个）、`NoticeWatchStore.kt:24-42`（10 个）、`HomeStats.kt:188-199`（3 个）带 `@Suppress("UNUSED_PARAMETER") context` 的转发函数：去参数，约 45 个调用点少传一个实参。
- **C2** `IclassfaceScreen.kt:224` 的 `isToday`、`Jiaocai1Screen.kt:510` 的 `loadingMore`、`AppUpdater.kt:143-144` 的 `releasesPageUrl(channel)` 参数未用。
- **C3** 手写「日期加 N 天」：`HomeHero.kt:190-192`、`SchoolCalendarModels.kt:81-83` 的 `plusDays`，以及 `civilFromEpochDay(x.toEpochDays() + n)` 多处，都能写成 `plus(n, DateTimeUnit.DAY)`。
- **C4** `CouiGlassBarSeam.kt:55` 的 `couiGlassBarMaterialEnabled = true` 永远为真（待确认是否有意留作应急开关）。

### 2.4 注释与文案（只列确定过期或说错的）

- 「与 `:app` 的 X 一致」类引用：抽查 23 个名字约一半已搬走或改名（例：CampusYellowPageApi、CampusVenueApi、CampusInboxApi、CampusLibraryApi、WebHomeHost、DesktopHome、ToolboxWebApp、LibraryViewModel、JudgeViewModel、SchoolCourseViewModel、AgentRunner、Jiaocai1Screen）；多处说 `SessionExpiredFailure` 在 `:core`，实际在 `shared/model/.../error/FriendlyError.kt`。
- `data/build.gradle.kts` 第 1/30 行说模块「只剩场馆滑块验证码」，实际还有 39 个文件。
- `ScoreCalculator.kt:100-111` 孤儿 KDoc（描述已不存在的参数）。
- `AppSegmentedTabs.kt:41-42` 说 `embedded` 没用，实际在算边距。
- `ExpressiveSurface.kt:86-88` 引用不存在的 `ExpressivePanel`。
- `NumberText.kt:6` 说 `formatFixed` 是 HALF_UP，实际 `round` 是向偶数取整（0.125→"0.12"）；先改注释，改行为另评估。
- `LmsActivityDetail.kt:834-837` 引用已删的 `oneDecimalMb`。
- 迁移叙事（「JVM 专属 ⇒ 手写」「旧行为一字不改」14 处）可随 R1/R2 一起删短。

## 3. 明确不建议合并

- 相对时间「N 分钟前」五处：阈值和兜底格式各不相同。
- 舍入口径不同的小数格式化：`formatScore1f`（`roundToLong`，85.25→85.3）、`yuanText(Float)`、`oneDecimal(Float)`、`int0`/`percent0`、`ReminderChecks.kt:171`。换成 `formatFixed` 会改 .5 时的结果。
- 存档行取值助手（`ArchiveFileRows.kt`、`RoomArchiveFamilies.kt`）：把 JsonNull 读成 `"null"` 参与排序，改了会变存档行序。
- 边界语义不同的 JSON 取值：`HelloApi`、`ServeDownloadsApi`、`PluginMarket`。
- 胶囊/徽标组件：圆角、透明度、内边距、字号各不相同，合并会改像素，需先定设计规格。
- 图片降采样解码四处：颜色格式、采样依据、返回类型、来源都不同。
- ViewModel 里的「代次」计数器：两行惯用写法，抽成类反而更长。
- 各 Api 的重试/分页循环：终止条件、退避策略各不相同。
- `formatLmsTime`（给人看）与 `lmsAgentTime`（给模型看）。
- `InMemoryCookieJar`（OkHttp）与 `MemoryCookieJar`（Ktor）。
- `serveData` 与 `serveWrite`：一个抛异常一个返回结果。
- `Campus*Api`（Ktor，对接 serve）与 shared/data 的同名 `*Api`（OkHttp，直连学校）。

## 4. 没扫到或拿不准

- COUI 整包移植件里的零引用函数（`shared/designsystem/src/androidMain/.../glass/coui/`），可能有意保持 API 完整。
- 死代码检测只做了「文件内只出现一次的私有声明」和「全仓只出现一次的顶层函数」，类内 public/internal 方法、`res/`、XML、server 路由、web JS 互操作没系统扫。
- 未审：`thirdparty/`、`testkit/`、测试代码、`tools/`、`.github/`；UI 文案只按关键词抽查。
- R2 的统计按 rg 模式匹配，可能有写法不同的漏网之鱼。
