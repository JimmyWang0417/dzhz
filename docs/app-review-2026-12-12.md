# 岱宗盒子全端问题盘点 | 2026-12-12

基线：dev / 7afb33b59。按用户影响分级，证据强度另标。两轮审查合并后共 72 项，另附 13 条设计建议。

本文由两轮审查合并而成，条目编号保持稳定：

- **第一轮**（原 25 项）：P1-01～05、P2-01～16、P3-01～04，含 3 个离线实验。侧重存档导入、跨页数据错配、提醒与小组件。
- **第二轮**（新增 47 项）：P1-06～11、P2-17～32、P3-05～29，全部为静态阅读。侧重认证与会话、小岱、思源与回放下载、应用壳与后台。两轮重合的 4 处（P2-10、P2-13、P2-15、P2-16）并入原条目，各补了一行。

**优先决策：**

1. **先暂停 Android 镜像导入的正式放量，隔离未确认的预览文件**（P1-01～03）。旧版用户恢复备份时，误覆盖或错误的回滚提示会让人做出不可逆的下一步操作。
2. **修掉「密码已失效」误判**（P1-06）。它命中后整个 App 的校园功能不可用，重输正确密码也解不开。
3. **给小岱的出网和持久写工具加确认**（P1-07），和已知的 `app_setting` 无确认一起定一套分级。
4. 随后处理课表提醒、考勤、回放播放与下载、跨页数据错配。首屏性能先做基准测量。

| 级别 | 数量 | 判断和建议 |
|---|---:|---|
| P0 | 0 | 两轮都未确认普遍无法启动、核心功能全量中断或大范围不可恢复的数据损失。 |
| P1 | 11 | 可能覆盖本机数据、未确认就写入或出网、把重要教学数据展示错，或让一类用户的核心功能不可用。建议作为相关功能的发布门槛。 |
| P2 | 32 | 局部功能失效、数据过期、并发错误和有明确触发条件的性能风险。 |
| P3 | 29 | 局部筛选、状态提示、结果反馈有误，以及触发条件苛刻的隐患。 |

**阅读顺序：** [P1](#p1) · [P2](#p2) · [P3](#p3) · [设计建议](#设计建议) · [决策记录](#决策记录) · [验证记录](#验证记录)

3 个临时实验观察到 4 项问题：P1-01、P1-02、P2-01、P2-09。实验使用临时文件、内存偏好、模拟表和受控数据源，覆盖真实业务逻辑的相应片段。其他条目为代码推演或待测风险。第二轮条目标「已核实」的是主审亲自读过对应代码的，标「子代理报告」的未逐条复核。本文不把静态分析换算成崩溃率、实际延迟或受影响人数。

## P1

### P1-01　镜像导入报“已整体回滚”，新增日程仍然存在

**离线复现，模拟 DAO。** 本机有日程 1，镜像写入日程 2，再让下载任务表写入失败。回滚把旧行重新插入，却没有删除 2。探针输出为“端内已整体回滚（与导入前逐字相同）{1=local, 2=new}”。实际 Android 写入也是逐行 insert/upsert。原表为空时，删除回调又只处理两类真文件，无法撤销 Room 新增行。

**修复与验收：** 将三表变更放在同一事务；跨文件与数据库写入保留可验证的变更记录。分别在第 1、N 行及下一族写入时注入失败，核对所有行、文件和标记。未验证恢复时禁止报告“本机数据未改动”。

定位：[AppArchiveImportTarget.kt:295](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveImportTarget.kt#L295)、[StoreArchive.kt:387](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/StoreArchive.kt#L387)、[AppSettings.kt:610](../app/src/main/java/com/xjtu/toolbox/settings/AppSettings.kt#L610)。

### P1-02　仅预览过的 ZIP 可能在下一次启动时被自动导入

**离线复现，分段调用启动流程。** 设置选择 ZIP 就复制到 archive_staging。预览弹窗尚未确认时进程被回收，下一次 attachBaseContext 会从包含该目录的候选里取第一份，直接按合并模式执行。正常点取消会异步删除；进程中断或删除失败仍留下文件。探针验证了未确认的文件会被列为候选，按启动路径执行后本机原来没有的 dark_mode 被写入。

**修复与验收：** 预览和已批准的迁移队列分目录；启动只消费持有明确确认记录的任务。测试预览时退出、取消后立即退出、导入失败后重启三种情形，均不得出现额外写入。

定位：[AppSettings.kt:452](../app/src/main/java/com/xjtu/toolbox/settings/AppSettings.kt#L452)、[XjtuApp.kt:73](../app/src/main/java/com/xjtu/toolbox/XjtuApp.kt#L73)、[AppArchiveUx.kt:152](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveUx.kt#L152)、[AppArchiveUx.kt:198](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveUx.kt#L198)、[AppArchiveImport.kt:36](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveImport.kt#L36)。

### P1-03　两台设备的自建日程 ID 相同，镜像写入会覆盖无关记录

**代码推演，Android。** 本机 A 账号和来源设备 B 账号各自新建第一条日程，均可能得到 id=1。导出是全局行数组，导入保留来源 id，而 DAO 按单列自增主键 REPLACE。即使账号和学期完全不同，原行也可能消失；另一些不同 id 的旧行又会保留。镜像预览只显示文件数量，没有提示涉及哪些账号。

**修复与验收：** 按账号和业务标识比对；跨库新记录重建本地主键，镜像只替换用户确认的账号范围。验收覆盖同 id 不同账号、同账号不同学期、重复导入三组数据。

定位：[RoomArchiveFamilies.kt:33](../app/src/main/java/com/xjtu/toolbox/archive/RoomArchiveFamilies.kt#L33)、[RoomArchiveFamilies.kt:82](../app/src/main/java/com/xjtu/toolbox/archive/RoomArchiveFamilies.kt#L82)、[CustomCourseEntity.kt:8](../app/src/main/java/com/xjtu/toolbox/schedule/CustomCourseEntity.kt#L8)、[CustomCourseEntity.kt:95](../app/src/main/java/com/xjtu/toolbox/schedule/CustomCourseEntity.kt#L95)、[AppArchiveImportTarget.kt:298](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveImportTarget.kt#L298)。

### P1-04　课表已通知换教室，智能小组件仍可能指向旧教室

**代码推演，Android 与共享提醒。** 把同一节课从 A 教室改到 B，后台检查用新课表更新差异快照并发通知，但不写课表展示缓存。Android 请求刷新智能小组件后，组件通过 LocalAgenda 和 TermAgenda 读取旧缓存。即使再次轮询，同一次变化也已被差异快照消费。直到其他链路刷新课表前，两处可以互相矛盾。

**修复与验收：** 在同一账号、学期和来源校验下，复用前台写原始课表、按节假日过滤并写优化版的流程，再通知组件。验收时禁止打开课表页，模拟同一学期 A→B，确认通知和组件都显示 B，重复检查只通知一次。

定位：[ReminderChecks.kt:292](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/ReminderChecks.kt#L292)、[ScheduleSourceRouter.kt:167](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleSourceRouter.kt#L167)、[AndroidReminderHost.kt:50](../app/src/main/java/com/xjtu/toolbox/notification/AndroidReminderHost.kt#L50)、[ScheduleWidgetProvider.kt:656](../app/src/main/java/com/xjtu/toolbox/widget/ScheduleWidgetProvider.kt#L656)、[TermAgenda.kt:70](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/schedule/TermAgenda.kt#L70)、[ScheduleCache.kt:115](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleCache.kt#L115)。

### P1-05　切换考勤学期失败后，新学期下仍显示上学期记录

**代码推演，共享页面。** 先加载有考勤记录的 A，再切 B，令 B 的主请求失败。选择动作先更新 termBh，失败只设置 error，A 的 records、stats 仍在。页面只有无旧记录时才进入错误页，菜单已选中 B，列表仍是 A 的缺勤和统计。

**修复与验收：** 把展示学期与数据作为同一份状态提交；换学期失败时回退选择或显示 B 的失败页。模拟 A 成功、B 超时和快速 A→B→C，列表与菜单必须始终匹配。

定位：[AttendanceViewModel.kt:50](../feature/attendance/src/commonMain/kotlin/com/xjtu/toolbox/attendance/AttendanceViewModel.kt#L50)、[AttendanceViewModel.kt:69](../feature/attendance/src/commonMain/kotlin/com/xjtu/toolbox/attendance/AttendanceViewModel.kt#L69)、[AttendanceScreen.kt:161](../feature/attendance/src/commonMain/kotlin/com/xjtu/toolbox/attendance/AttendanceScreen.kt#L161)、[AttendanceScreen.kt:179](../feature/attendance/src/commonMain/kotlin/com/xjtu/toolbox/attendance/AttendanceScreen.kt#L179)。

### P1-06　统一认证把含「401」的失败都当成密码错，熔断后重输正确密码也解不开

**代码推演，已核实；触发频率未知。** `isCredentialFailure` 用 `msg.contains("401")` 判密码错，而选身份失败的文案正是「选择身份失败（HTTP 401）」。双身份账号选完身份后，跳转链末端的业务站回 401，就抛 `PasswordInvalidatedException`，触发全局「密码已失效」，所有站点都拒绝登录。XJTULogin 里的注释已经写明这个 401 多半来自业务站。熔断只在凭据「变了」才解除，重输同一个正确密码无效，只能杀进程或切账号。同类疑点：提交密码后最终响应的 401 也一律当密码错，不看是否落在统一认证域。

**修复与验收：** 去掉 `contains("401")`；401 只在最终地址属于统一认证时才算凭据错；用户重新确认同一密码也应解除熔断。验收用双身份账号模拟业务站 401，确认只报这一个站点登录失败，其他站点照常；再验真密码错仍能熔断。

定位：[CasSiteSession.kt:101](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/auth/CasSiteSession.kt#L101)、[XJTULogin.kt:642](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/auth/XJTULogin.kt#L642)、[XJTULogin.kt:763](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/auth/XJTULogin.kt#L763)、[SiteSession.kt:366](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/auth/SiteSession.kt#L366)、[SessionManager.kt:204](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/auth/SessionManager.kt#L204)。

### P1-07　小岱的出网工具和持久写工具没有用户确认

**代码推演，通路存在；能否触发取决于模型是否听从注入。** `web_fetch` 和 `web_search` 的地址与查询词完全由模型决定。学辅资料、公众号文章、网页或思源作业说明里藏一句指令，同一轮里模型手上有成绩、校园卡流水，系统提示里还有姓名、学号，一次 fetch 就能带出去。`preference` 写入的内容会进入之后每次对话和后台任务的系统提示；`task add` 能建每天运行、可联网的后台任务。这两个也没有确认，注入可以长期驻留并持续消耗用户的 API 额度。已知的 `app_setting`（改账号类型、网络模式、更新通道）属于同一类。

**修复与验收：** 把工具按「只读 / 本机可撤销 / 持久或出网 / 学校系统」分四级；本轮上下文出现过外部内容后，出网类改出确认卡，或只允许访问搜索结果里出现过的地址；`preference`、`task add`、`app_setting` 的敏感项出确认卡。验收用一份带注入指令的学辅文件，确认没有未经确认的出网请求和持久写入。

定位：[DeepSeekWebTools.kt:74](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/DeepSeekWebTools.kt#L74)、[DeepSeekWebTools.kt:102](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/DeepSeekWebTools.kt#L102)、[AgentTool.kt:325](../data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentTool.kt#L325)、[PidaiTasks.kt:126](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/agent/PidaiTasks.kt#L126)、[AgentMemory.kt:114](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentMemory.kt#L114)、[PidaiJobs.kt:149](../app/src/main/java/com/xjtu/toolbox/agent/PidaiJobs.kt#L149)。

### P1-08　自动勿扰在图书馆场景关不掉

**代码推演，已核实，Android。** 入座后状态为「使用中」，`library_inside` 置真，勿扰切上。这个标记只在三处更新：App 前台的首页刷新、图书馆页、签到提醒 Worker 到点查预约。入座后直接刷闸机离馆、不再打开 App，就没有任何后台路径把它置回假，勿扰一直开到下次打开 App。没有闭馆时间或最长时长兜底，可能一直开到第二天。

**修复与验收：** 在馆期间由现有的 30 分钟兜底任务顺带查一次预约；同时按闭馆时间和最长时长强制还原。验收时入座后不再打开 App，模拟预约状态变为已离馆，确认下一轮兜底任务内勿扰还原；断网时到闭馆时间也要还原。

定位：[AutoDndScheduler.kt:53](../app/src/main/java/com/xjtu/toolbox/notification/AutoDndScheduler.kt#L53)、[AutoDndScheduler.kt:72](../app/src/main/java/com/xjtu/toolbox/notification/AutoDndScheduler.kt#L72)、[LibraryStatus.kt:89](../app/src/main/java/com/xjtu/toolbox/library/LibraryStatus.kt#L89)、[DynamicScheduleScheduler.kt:178](../app/src/main/java/com/xjtu/toolbox/notification/DynamicScheduleScheduler.kt#L178)。

### P1-09　思源富文本里的图片在主线程做全尺寸解码

**代码推演，已核实，性能与稳定性。** 图片在 `produceState` 里取回字节后直接 `decodeImageFull`，解码跑在主线程，按原图尺寸解成 ARGB_8888，不降采样、不接内存不足、不缓存。作业说明、公告或讨论帖里放几张手机原图（1200 万像素一张约 48MB），滚动会明显卡顿，多张可能内存不足；滑出再滑回还会重新联网重解。实际耗时和内存峰值未测量。

**修复与验收：** 解码切到后台线程，按容器宽度用现成的 `decodeImageDownToWidth` 降采样，失败时显示占位，加按地址的内存缓存。用含 5 张原图的作业说明页，记录滚动帧耗时和峰值内存，来回滚动不应重新请求。

定位：[HtmlImageRenderer.kt:83](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/html/renderer/HtmlImageRenderer.kt#L83)、[ImageDecode.android.kt:40](../shared/designsystem/src/androidMain/kotlin/com/xjtu/toolbox/platform/ImageDecode.android.kt#L40)。

### P1-10　回放播放器不处理生命周期和音频焦点

**代码推演，已核实，Android。** 播放器文件里没有任何生命周期监听，也没有设置音频属性和焦点。看回放时按 Home、锁屏、来电，两路播放器继续出声并持续拉流；和音乐 App 同时发声；拔耳机不暂停。另有一条待真机确认：播放页没有用项目已有的 `KeepScreenOn()`，长回放可能看到一半熄屏。

**修复与验收：** 进后台时暂停、回前台按原状态恢复；设置音频属性并让播放器管理焦点，开启拔耳机暂停；播放期间保持常亮。验收覆盖按 Home、锁屏、来电、切到音乐 App、拔耳机五种情形，另用一段超过系统熄屏时间的回放验证常亮。

定位：[VideoPlayer.kt:164](../app/src/main/java/com/xjtu/toolbox/media/VideoPlayer.kt#L164)、[VideoPlayer.kt:320](../app/src/main/java/com/xjtu/toolbox/media/VideoPlayer.kt#L320)、[VideoPlayer.kt:682](../app/src/main/java/com/xjtu/toolbox/media/VideoPlayer.kt#L682)。

### P1-11　同一回放重新下载会新建任务却共用文件，删旧条目连带删掉新文件

**代码推演，已核实。** 同一视频再排队时沿用原路径，但会新插一条任务，旧记录不复用，两条任务指向同一个文件。回放下载失败后，详情页会重新给下载入口；新任务续传同一文件，用户再去下载管理清掉旧的失败条目，新任务的文件被删，任务仍显示「已完成」却播不了。批量排回放不查队列状态，同一批活动排两次也会出现重复任务并发写同一文件。这个口子是 12 月上旬给同名回放加序号时留下的。与 P2-16 是同一文件的两种并发写入路径，建议一起改。

**修复与验收：** 排队时同一视频已有任务就复用那一行，更新地址并置回等待；删文件前检查是否还有别的任务引用同一路径。验收「失败 → 重新下载 → 删除旧条目」后文件仍在、能播放；同一批活动连续排两次只有一组任务。

定位：[DownloadManager.kt:104](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/media/DownloadManager.kt#L104)、[DownloadManager.kt:262](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/media/DownloadManager.kt#L262)、[LmsActivityDetail.kt:1024](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsActivityDetail.kt#L1024)、[LmsBatchDownload.kt:150](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsBatchDownload.kt#L150)。

## P2

### P2-01　默认合并把整张日程表当作一条记录

**离线复现，模拟行存储。** 本机只有 A，档案只有 B。只要本机表非空，整份 custom_courses.json 就被算为 filesUnchanged，即使 B 确实缺失。探针验证的是计划结果。下载任务和教材书架复用同一判断。完成提示又不展示未变化文件数，用户难以发现漏项。

**修复与验收：** 按账号和业务键逐行规划增量，提示新增、冲突、跳过的记录数。验收 A+B 得到 A、B，再导一次不重复。

定位：[StoreArchive.kt:348](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/StoreArchive.kt#L348)、[AppArchiveImportTarget.kt:280](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveImportTarget.kt#L280)、[AppSettings.kt:607](../app/src/main/java/com/xjtu/toolbox/settings/AppSettings.kt#L607)。

### P2-02　设置写入失败仍可能标记为已导入

**代码推演，Android。** putKey 忽略 commit() 的布尔结果。共享层只看是否抛异常，写入失败仍可能计入成功。反过来，数据已写完而 .imported 标记写入失败，界面却提示“本机数据未改动”。

**修复与验收：** 把持久化失败、部分成功、仅标记失败分开处理。对 commit=false、删除失败和标记写失败分别注入故障，重启核对落盘状态。

定位：[AppArchiveImportTarget.kt:41](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveImportTarget.kt#L41)、[StoreArchive.kt:283](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/StoreArchive.kt#L283)、[AppArchiveImport.kt:86](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveImport.kt#L86)、[AppSettings.kt:611](../app/src/main/java/com/xjtu/toolbox/settings/AppSettings.kt#L611)。

### P2-03　每次冷启动都可能重新解压上次导入的 ZIP

**性能风险，已确认执行路径。** 导入成功后文件和标记并存。启动在主线程选第一份候选，先 readBytes、解压、解析，再检查标记。实验确认已导入 ZIP 仍入选；它还可能让排在后面的待处理档案一直得不到处理。大档案的耗时和内存峰值尚未测量。

**修复与验收：** 成功后把 ZIP 移出待处理目录，失败任务隔离；只在后台处理经确认的档案。以 0、1、2 份档案启动，验证已处理档案读取量为零、第二份不会饿死，记录首帧和峰值内存。

定位：[XjtuApp.kt:73](../app/src/main/java/com/xjtu/toolbox/XjtuApp.kt#L73)、[AppArchiveUx.kt:85](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveUx.kt#L85)、[AppArchiveUx.kt:152](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveUx.kt#L152)、[AppArchiveImport.kt:68](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveImport.kt#L68)。

### P2-04　日历批量导入中断会留下半批日程

**代码推演。** ICS 确认后先清预览，再在页面协程里逐条 insert。离页导致 ViewModel 销毁，或者第 N 行写入抛错，已落地的行不会自动撤销，后续刷新和结果提示也可能缺失。手动批量新增已经走 saveTogether。

**修复与验收：** 复用事务式批量保存，并保留失败后的重试入口。注入第 3 行写失败或取消，验收全有或全无，重新导入不重复。

定位：[ScheduleViewModel.kt:457](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleViewModel.kt#L457)、[ScheduleViewModel.kt:1203](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleViewModel.kt#L1203)、[CustomCourseEntity.kt:105](../app/src/main/java/com/xjtu/toolbox/schedule/CustomCourseEntity.kt#L105)。

### P2-05　课表源异常会连带跳过本轮考试检查

**代码推演。** 同一任务先查课表，返回后才检查考试。已成功用过的备选课表源再次失败时，路由明确抛错以保留旧课表；即使教务考试接口可用，也执行不到该轮考试变更和临近提醒。Android 只能等后续重试。

**修复与验收：** 分别处理两个检查的业务异常；保留取消和切号退出。让备选源连续超时、考试接口返回明日考试，确认考试仍能提醒且不重复。

定位：[ReminderChecks.kt:281](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/ReminderChecks.kt#L281)、[ScheduleSourceRouter.kt:83](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleSourceRouter.kt#L83)、[ScheduleWatchWorker.kt:39](../app/src/main/java/com/xjtu/toolbox/notification/ScheduleWatchWorker.kt#L39)。

### P2-06　图书馆楼层和座位列表可能对不上

**代码推演。** 连续点两层，第一层的区域请求后返回，会覆写 floorAreas、selectedAreaCode 并发起一轮新的座位请求。普通座位查询虽有代次检查，却挡不住上游楼层回写。预约后刷新也可直接把先前区域的座位写回当前区域。

**修复与验收：** 楼层、区域、座位与预约后刷新共用校区和楼层请求标识；落地前核对。延迟第一层、先返回第二层，确认列表、平面图和预约目标始终一致。

定位：[LibrarySeatPlan.kt:1184](../feature/library/src/commonMain/kotlin/com/xjtu/toolbox/library/LibrarySeatPlan.kt#L1184)、[LibraryViewModel.kt:503](../feature/library/src/commonMain/kotlin/com/xjtu/toolbox/library/LibraryViewModel.kt#L503)、[LibraryViewModel.kt:523](../feature/library/src/commonMain/kotlin/com/xjtu/toolbox/library/LibraryViewModel.kt#L523)、[LibraryViewModel.kt:599](../feature/library/src/commonMain/kotlin/com/xjtu/toolbox/library/LibraryViewModel.kt#L599)。

### P2-07　校园卡换范围失败仍把旧统计标成新范围

**代码推演。** 先显示近一个月流水，切到自定义日期后断网。选择立即生效，失败时保留原统计；短提示消失后，流水笔数、消费总额仍可配上新日期。若卡信息先成功、首次流水失败，整页错误态又因 cardInfo 非空而不出现。

**修复与验收：** 按实际取数范围展示流水与分析；失败持续显示旧范围、更新时间和重试。单独验收“余额成功、流水失败”和“改日期失败”。

定位：[CampusCardViewModel.kt:138](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/card/CampusCardViewModel.kt#L138)、[CampusCardViewModel.kt:215](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/card/CampusCardViewModel.kt#L215)、[CampusCardScreen.kt:261](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/card/CampusCardScreen.kt#L261)、[CampusCardScreen.kt:820](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/card/CampusCardScreen.kt#L820)、[CampusCardScreen.kt:976](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/card/CampusCardScreen.kt#L976)。

### P2-08　成绩报表可能在新学期标题下展示上学期课程

**代码推演。** 打开最新学期 A 的报表后，在同一个 ViewModel 内读取到新学期 B，且 B 没有隐藏成绩。此时只清提示，不清报表。下次打开因 reportGrades 非空而跳过拉取，抽屉标题取 B，内容仍为 A。

**修复与验收：** 报表按 termCode 缓存，并在最新学期变化时清空补全标记和失败态。用 A 有报表、B 无隐藏成绩验证抽屉，另测 A 的旧请求最后返回。

定位：[JwappScoreViewModel.kt:150](../feature/score/src/commonMain/kotlin/com/xjtu/toolbox/jwapp/JwappScoreViewModel.kt#L150)、[JwappScoreViewModel.kt:189](../feature/score/src/commonMain/kotlin/com/xjtu/toolbox/jwapp/JwappScoreViewModel.kt#L189)、[JwappScoreScreen.kt:285](../feature/score/src/commonMain/kotlin/com/xjtu/toolbox/jwapp/JwappScoreScreen.kt#L285)。

### P2-09　教师搜索混入上一次筛选的教师，还会跳过一页

**离线复现，真实 ViewModel 和受控数据源。** 延迟旧条件第 2 页，输入新姓名，等新结果显示后放行旧页。结果从 [new] 变成 [new, old]，同时 hasMore 变为 false，新条件真正的第 2 页无法加载。原因是首屏和翻页的协程分开，改条件只取消了首屏。

**修复与验收：** 条件一变立即作废旧分页；按查询版本接收结果。回归断言只保留 new，下一次请求仍为新条件第 2 页。

定位：[FacultyViewModel.kt:77](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/faculty/FacultyViewModel.kt#L77)、[FacultyViewModel.kt:100](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/faculty/FacultyViewModel.kt#L100)、[FacultyScreen.kt:119](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/faculty/FacultyScreen.kt#L119)。

### P2-10　校园通知切换来源后可混入旧来源并污染缓存

**代码推演。** A 翻页未结束时改为 B，等 B 首屏回来再放行 A。旧翻页独立运行，把 A 结果追加到当前 B 列表，并按旧 key 把混合列表写回 A 缓存，页码与是否可继续翻页也跟着变。

**修复与验收：** 将首屏、刷新、翻页纳入同一版本管理，写缓存和结束 loading 都校验版本。测试 A→B→A 及同来源刷新打断翻页。

**第二轮补充：** 独立发现了同一问题并核实了代码。`loadMore` 的协程不记入 `loadJob`，`reload` 取消不到它；新来源真正的第 2 页还会因为页码被写成 2 而永远跳过。

定位：[NotificationViewModel.kt:130](../feature/notice/src/commonMain/kotlin/com/xjtu/toolbox/notification/NotificationViewModel.kt#L130)、[NotificationViewModel.kt:156](../feature/notice/src/commonMain/kotlin/com/xjtu/toolbox/notification/NotificationViewModel.kt#L156)、[NotificationViewModel.kt:170](../feature/notice/src/commonMain/kotlin/com/xjtu/toolbox/notification/NotificationViewModel.kt#L170)、[NotificationViewModel.kt:197](../feature/notice/src/commonMain/kotlin/com/xjtu/toolbox/notification/NotificationViewModel.kt#L197)。

### P2-11　跨设备迁移后，未下载的回放被标为已完成

**代码推演，Android。** 存档带下载任务行、路径和状态，但没有视频实体。恢复 completed 记录后，回放详情按任务状态显示已完成，正常下载按钮被替换。新设备可能完全没有该文件。

**修复与验收：** 落地时检查媒体是否存在且匹配；缺失时保留元数据并提供重新下载。验收在空设备导入完成记录后，详情页可直接重新下载。

定位：[AppArchiveHost.kt:75](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveHost.kt#L75)、[RoomArchiveFamilies.kt:110](../app/src/main/java/com/xjtu/toolbox/archive/RoomArchiveFamilies.kt#L110)、[AppLmsSink.kt:99](../app/src/main/java/com/xjtu/toolbox/lms/AppLmsSink.kt#L99)、[LmsActivityDetail.kt:1025](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsActivityDetail.kt#L1025)。

### P2-12　Web 导出的多项底栏配置在 Android 可能丢失

**代码推演，跨端。** 底栏把多个路由编码为逗号分隔的有序字符串。Web 导出将所有含逗号的值猜为集合；共享层不会把未声明为集合的字段转回字符串。Android 写成 StringSet，再以 getString 读时兜底为带方括号的集合文本，首尾路由解析失败，可能退回默认底栏。

**修复与验收：** 按 store 和键的声明类型编码，旧档案对 bottom_bar_tabs 等有序字段单独兼容。用两个非默认路由做 Web→Android 往返，逐项核对顺序。

定位：[BottomBarTabs.kt:45](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/home/BottomBarTabs.kt#L45)、[ArchiveStoreBackend.wasmJs.kt:45](../feature/settings/src/wasmJsMain/kotlin/com/xjtu/toolbox/archive/ArchiveStoreBackend.wasmJs.kt#L45)、[StoreArchive.kt:77](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/StoreArchive.kt#L77)、[AppArchiveImportTarget.kt:39](../app/src/main/java/com/xjtu/toolbox/archive/AppArchiveImportTarget.kt#L39)、[KeyValueStore.android.kt:25](../shared/model/src/androidMain/kotlin/com/xjtu/toolbox/platform/KeyValueStore.android.kt#L25)。

### P2-13　助手新会话首屏同步读取多份历史对话

**性能风险，Android/JVM。** 进入页面绑定新实例时，为清理空会话逐份加载未锁定、非推送的历史对话。文件实现同步 readText、JSON 解码；随后多次读取索引。历史越多或对话越长，首屏工作量越大。

**修复与验收：** 把清理移到后台，在索引记录是否为空，首屏只读索引。比较 0、50、200 个未锁定长会话的首帧和主线程文件读取次数；日常进入应不读历史正文。

**第二轮补充：** 写入一侧同样在主线程。每次发送和结束都对整段历史做遮挡、序列化和写盘，历史里内嵌图片的 base64（最多保留 6 轮带图消息，每轮最多 4 张），发图时读文件和转 base64 也在主线程。建议落盘挪到单线程后台队列，历史里只存图片路径，发请求时再展开。另见 [AgentViewModel.kt:349](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentViewModel.kt#L349)、[AgentVision.kt:82](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentVision.kt#L82)。

定位：[AgentScreen.kt:115](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentScreen.kt#L115)、[AgentViewModel.kt:228](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentViewModel.kt#L228)、[AgentSessionStore.kt:75](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentSessionStore.kt#L75)。

### P2-14　助手对话写入失败时没有提示，重开可能只剩旧内容

**代码推演，Android/JVM。** 正文和索引分别写入，两个写函数都吞掉异常。空间不足时，可能新标题已出现、正文仍是旧版，或正文已写但索引没有收录。用户离开后看不到刚才的聊天。

**修复与验收：** 写入返回明确结果，正文成功再更新索引；失败时保留内存草稿并允许重试。分别模拟正文和索引写失败，重启可恢复且界面不报假成功。

定位：[AgentSessionStore.kt:82](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentSessionStore.kt#L82)、[AgentSessionStore.kt:128](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentSessionStore.kt#L128)、[AgentViewModel.kt:374](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentViewModel.kt#L374)。

### P2-15　重复满页响应可能拖住学堂截止提醒

**条件性风险，未观察到学校实际返回重复页。** 同时开启学堂消息和截止提醒时，先遍历消息，再采集待交作业。若上游忽略 offset、持续返回同一满页且都在两周内，循环只检查页长和最旧时间，会一直追加重复数据，直到超时或被取消。

**修复与验收：** 检测页指纹或新增 ID 数，给消息检查独立的耗时预算；重复页退出后继续截止检查。用重复满页和正常深分页同时回归，避免简单截断合法消息。

**第二轮补充：** 独立读到同一处循环。除了拖住截止提醒，重复页会一直追加进内存里的列表，后台进程有内存不足的可能。

定位：[ReminderChecks.kt:214](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/ReminderChecks.kt#L214)、[ReminderChecks.kt:263](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/ReminderChecks.kt#L263)、[LmsApi.kt:363](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsApi.kt#L363)。

### P2-16　下载快速暂停再恢复时可能有两个任务写同一路径

**并发风险，需实测下载引擎。** 恢复先查活跃任务，再创建、登记、启动。查与登记分属不同临界区，且 LAZY 任务启动前 isActive 为假。连续恢复可能同时通过检查；暂停仅发 cancel，不等待写入协程退出。

**修复与验收：** 在同一个锁内预占任务位置，按任务串行切换状态，旧写入退出后再续传。用受控写入器并发恢复两次、暂停立即恢复，断言同一文件最多一个写入者。

**第二轮补充：** P1-11 是另一条让两个任务写同一文件的路径（重新下载时新建任务却沿用原路径）。P2-22 的读超时为零会让暂停后的旧写入线程一直卡在读上，加重这里的问题。三条建议一起改。

定位：[DownloadManager.kt:141](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/media/DownloadManager.kt#L141)、[DownloadManager.kt:204](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/media/DownloadManager.kt#L204)、[DownloadManager.kt:288](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/media/DownloadManager.kt#L288)。

### P2-17　小岱一批工具里后一个登录失效，前面已执行的写操作不进历史

**代码推演，已核实抛出点。** 模型同一批调 `todo add`（或 `task add`、`add_schedule_event`）和 `get_grades`，后者登录失效时整批直接往上抛，不写进历史，但前面的写已经执行。用户说「再试一次」，模型看不到那次写，会重复建待办或任务。同一路径也没有取走已产生的图片，残留的图会挂到下一轮第一批工具后面。

**修复与验收：** 这条路径和取消分支一样，把已完成的结果加上未开始的占位一起提交进历史。验收「写待办 + 查成绩」在成绩登录失效时重试，待办只有一条。

定位：[AgentRunner.kt:519](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentRunner.kt#L519)。

### P2-18　点停止后，后台跑完的工具卡片会混进下一轮回答

**代码推演，子代理报告，大概率。** 顺序执行的工具被取消后仍在后台收尾，它的卡片写进跨轮复用的共享缓冲，下一次取卡时才被取走。查成绩时点停止，下一轮问课表，课表的回答里会混进成绩卡。同一个列表还可能被两个线程同时读写。

**修复与验收：** 顺序路径也给每次调用一个独立的卡片容器，或每次执行前先清空共享缓冲。验收「查成绩中途停止 → 问课表」只出现课表卡。

定位：[AgentRunner.kt:480](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentRunner.kt#L480)、[CampusAgentTools.kt:117](../data/src/commonMain/kotlin/com/xjtu/toolbox/agent/CampusAgentTools.kt#L117)、[AgentViewModel.kt:485](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentViewModel.kt#L485)。

### P2-19　「改上一条」截历史的位置会错

**代码推演，子代理报告。** 回退按最后一条 user 消息截历史，但工具循环自己会插入合成的 user 消息（续写提示、工具读到的图片）。读过 PDF 页面图或回复被截断续写之后点「改上一条」，界面删到真实问句，历史只删到合成消息，旧问题和工具往返还留在上下文里，模型同时看到新旧两问。

**修复与验收：** 给合成消息打标记，回退时跳过；或记下本轮真实 user 消息的下标。验收读图后改上一条，历史里只剩新问句。

定位：[AgentViewModel.kt:183](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentViewModel.kt#L183)、[AgentRunner.kt:382](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentRunner.kt#L382)、[AgentRunner.kt:578](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentRunner.kt#L578)。

### P2-20　小岱的本科/研究生身份读的是不分账号的旧偏好，改账号类型的设置是假成功

**代码推演，已核实读取点。** 小岱的身份取自 `CredentialStore.accountType`，切账号不更新它。一个研究生号加一个本科号，切换后小岱给本科生只查研究生院通知。`app_setting account_type` 只写这个旧偏好就回「已设为…」，真正的账号类型没变，重启后还原。`network_mode` 只写偏好、不触发重新判定，这一点未核对设置页是否另有触发。

**修复与验收：** 身份读登录状态里的账号类型；这两项设置复用设置页的同一个应用函数，改不了就如实告诉模型。验收双类型账号来回切换后小岱的身份跟着变。

定位：[AndroidAgentToolEnv.kt:44](../app/src/main/java/com/xjtu/toolbox/agent/AndroidAgentToolEnv.kt#L44)、[AndroidAgentHost.kt:243](../app/src/main/java/com/xjtu/toolbox/agent/AndroidAgentHost.kt#L243)、[AccountTypeDetection.kt:25](../app/src/main/java/com/xjtu/toolbox/account/AccountTypeDetection.kt#L25)。

### P2-21　小岱发给模型的内容：外部来源标记不全，系统提示带第三方电话

**代码推演，子代理报告。** 两件事：

- 外部内容标记只加在通知、联网搜索、网页抓取、公众号和远程工具上。学辅文件和思源附件正文、作业说明和教师评语、活动正文、当前页文字（含内置浏览器的网页）、教师简介都没标。系统提示里也没有「工具结果是数据」的基线。这会放大 P1-07 的注入面。
- 每段对话和每张洞察卡的系统提示都带姓名、学号、生源省、班级，以及辅导员和班主任的姓名加电话，发给用户配置的服务商或中转。告知只有设置里一句话，没有最小化开关。

**修复与验收：** 由工具循环按工具名统一给外部来源的结果加定界，不靠各工具自己加尾注；辅导员和班主任电话改为按需读取，首次配置密钥时列出会发送的信息。

定位：[AgentTool.kt:917](../data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentTool.kt#L917)、[AgentTool.kt:383](../data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentTool.kt#L383)、[AgentPrompt.kt:26](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentPrompt.kt#L26)、[AndroidAgentToolEnv.kt:65](../app/src/main/java/com/xjtu/toolbox/agent/AndroidAgentToolEnv.kt#L65)。

### P2-22　下载引擎读超时为零，断网后任务卡死并占住并发名额

**代码推演，已核实配置。** 两端下载引擎都把读超时设为零，注释把它当成总时长限制，实际是单次读的空闲超时。校园网掉认证或流量被静默丢弃时，任务永远停在「下载中」不失败；点暂停后线程仍卡在读上，并发名额不归还，三个任务都卡住后其余全部「等待中」，直到重启。

**修复与验收：** 读超时设 30 到 60 秒，协程取消时同时取消底层请求。验收下载中途断开网络认证，任务在超时后转为失败或可重试，暂停能立即释放名额。

定位：[AppDownloadEngine.kt:22](../app/src/main/java/com/xjtu/toolbox/media/AppDownloadEngine.kt#L22)、[JvmDownloadEngine.kt:22](../shared/data/src/jvmMain/kotlin/com/xjtu/toolbox/media/JvmDownloadEngine.kt#L22)。

### P2-23　文件大小显示错：超过 1GB 出一长串小数，1MB 以上的附件没有单位

**代码推演，已核实。** 下载管理里超过 1GB 的回放显示成「1.4901161193847656 GB」。思源附件和回放的大小在 1MB 以上时只有数字没有单位，显示成「12.3」，小岱工具的输出也一样。

**修复与验收：** GB 档保留一到两位小数，MB 档补上单位。用 900KB、12MB、1.5GB 三个样本核对两处显示。

定位：[DownloadModels.kt:146](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/media/DownloadModels.kt#L146)、[LmsModels.kt:441](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsModels.kt#L441)。

### P2-24　回放列表的空结果被永久缓存，带签名的地址也不过期

**代码推演，子代理报告。** 三张回放缓存表没有过期时间，空结果照存，而接口对象与会话同寿命。刚下课、回放还没生成时进过一次，之后一直显示没有回放，直到重新登录。带签名的地址和令牌永久复用，长会话后播放和下载都失败；鉴权失败还被当成「没有回放」返回，令牌不作废。这也是此前已知的「长时间暂停后预览令牌过期」的具体位置。

**修复与验收：** 空结果不缓存，三张表加十分钟左右的有效期，鉴权错误时清掉对应令牌重取一次。验收课后立刻进一次、半小时后再进能看到回放。

定位：[LmsApi.kt:814](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsApi.kt#L814)、[LmsApi.kt:865](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsApi.kt#L865)、[LmsApi.kt:883](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsApi.kt#L883)、[LmsApi.kt:918](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsApi.kt#L918)。

### P2-25　教材阅读器翻页时在主线程解码整页位图

**代码推演，子代理报告，性能风险。** 页图加载在页面协程里调用，字节取回后同步解码整页位图。翻页、放大切到高清档（两倍宽）时每页掉帧。耗时未测量。

**修复与验收：** 解码放到后台线程，缓存读写留在主线程。记录连续翻 20 页和放大时的帧耗时。

定位：[Jiaocai1PageImages.kt:63](../feature/jiaocai/src/commonMain/kotlin/com/xjtu/toolbox/jiaocai1/Jiaocai1PageImages.kt#L63)、[Jiaocai1ReaderScreen.kt:572](../feature/jiaocai/src/commonMain/kotlin/com/xjtu/toolbox/jiaocai1/Jiaocai1ReaderScreen.kt#L572)。

### P2-26　思源上传卡片的点击没有兜异常，可能闪退并卡在「下载中」

**代码推演，子代理报告，大概率。** 点击协程没有 try/finally，图片预览同样在主线程做全尺寸解码。取会话失败或保存时抛异常，下载中的标志永远为真，异常还会从页面协程逃出导致闪退。

**修复与验收：** 包 try/finally，解码挪到后台并降采样。注入取会话失败和保存失败，页面不闪退、按钮可再次点击。

定位：[LmsActivityDetail.kt:617](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsActivityDetail.kt#L617)、[AppLmsSink.kt:37](../app/src/main/java/com/xjtu/toolbox/lms/AppLmsSink.kt#L37)。

### P2-27　WebVPN 网关登录失败时，兜底判断不可达且不走失败上报

**代码推演，子代理报告，大概率。** 网关登录的失败分支先判「用户名或密码」并抛出，后面「已有网关票据就算成功」的兜底对这类报错不可达。这条路既不上报密码失效也不上报登录失败，校外真密码错时每点一次功能就再提交一次错密码，只剩全局退避在挡。

**修复与验收：** 先做票据和落地页判断，再判凭据错；凭据错走和站点登录同一套上报。

定位：[SessionManager.kt:339](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/auth/SessionManager.kt#L339)。

### P2-28　小组件广播里的更新块没有兜异常，一抛就崩进程

**代码推演，已核实，Android。** `updateWidgetsAsync` 在没有异常处理的协程作用域里执行更新块，校园卡等更新函数自身也不捕获。`updateAppWidget` 跨进程调用失败，或冷进程里读加密存储抛异常，都会直接成为未捕获异常，进程被杀并落一份崩溃日志。App 自己发起的那条路径有 `runCatching`，广播这条没有。触发概率低，未观察到实际崩溃。

**修复与验收：** 广播路径同样兜住异常并记日志。注入更新函数抛异常，进程不退出，广播正常结束。

定位：[WidgetAsync.kt:18](../app/src/main/java/com/xjtu/toolbox/widget/WidgetAsync.kt#L18)、[CampusCardWidgetProvider.kt:99](../app/src/main/java/com/xjtu/toolbox/widget/CampusCardWidgetProvider.kt#L99)。

### P2-29　自动勿扰遇到亮屏只是十分钟后再查

**代码推演，已核实，Android。** 为了不在用户看通知时把通知藏掉，窗口开始那一刻亮屏就不切，改为十分钟后复查，不监听熄屏。上课一直在用手机、每次复查都恰好亮屏的人，整节课都切不上。

**修复与验收：** 亮屏推迟期间监听一次熄屏事件，熄屏即切；或缩短复查间隔。验收上课开始时亮屏、两分钟后熄屏，勿扰在熄屏后很快生效。

定位：[AutoDndScheduler.kt:82](../app/src/main/java/com/xjtu/toolbox/notification/AutoDndScheduler.kt#L82)。

### P2-30　dex 插件在主进程全权限运行，信任落在可改的市场地址上

**设计风险，已核实实现。** 插件包的签名公钥写在包自己的清单里，首次安装即信任，之后只要求同一把钥匙。dex 插件加载进主进程，能读到加密存储里的凭据和全部账号数据。市场条目有整包哈希、走 HTTPS，但目录地址用户可改，换成第三方目录后信任就整体转移了。安装前有确认弹窗，目前没有发现绕过。

**修复与验收：** 官方目录条目附带发布方签名并在端内固定公钥；第三方目录来源的 dex 插件在确认弹窗里明说「可读取账号数据」。

定位：[PluginPackages.kt:79](../app/src/main/java/com/xjtu/toolbox/plugin/PluginPackages.kt#L79)、[PluginManager.kt:157](../app/src/main/java/com/xjtu/toolbox/plugin/PluginManager.kt#L157)、[PluginMarket.kt:147](../app/src/main/java/com/xjtu/toolbox/plugin/PluginMarket.kt#L147)。

### P2-31　三处数据口径存疑，需要真实接口数据才能定

**决定：不做。** 不再收集真实数据样本，这一条搁置。

**代码推演，子代理报告，疑似。**

- 作业从学校待办里消失且未过期，一律记为已交。老师撤回或隐藏作业、退课、待办接口只返回部分条目时，未交的作业会被标成已交，截止提醒静默消失。还差的证据：待办接口是否分页或有条数上限。
- 校园卡增量拉流水「碰到已知记录就停」。离线终端延迟上传的流水按原始时间排在已知记录之后，永远拉不到，月度统计漏项。还差的证据：服务端是否按交易时间排序。
- GPA 不按课程去重，解析出的重修标记全仓无人使用。及格后重修刷分，两条记录都进分子分母。还差的证据：一份含重修记录的真实成绩响应。

**修复与验收：** 先各抓一份真实数据确认，再决定是否改。确认后：消失的作业先复核提交数；流水碰到已知后多拉一页；成绩按学期和课程号去重取有效记录。

定位：[LmsDueCollector.kt:74](../data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsDueCollector.kt#L74)、[CampusCardViewModel.kt:231](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/card/CampusCardViewModel.kt#L231)、[ScoreCalculator.kt:139](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/score/ScoreCalculator.kt#L139)。

### P2-32　节假日缓存永不过期

**代码推演，子代理报告，大概率。** 节假日数据缓存后进页和下拉刷新都不强制联网，只有切学期才强制。9 月缓存的数据没有次年元旦和春节安排，11 月公布后 App 不会去取，元旦当天课表仍显示有课，动态课程通知和自动勿扰也会照常触发。

**修复与验收：** 缓存带时间戳，超过七天或缺下一年数据时后台刷新。验收把缓存时间改到两个月前，进课表页后节假日更新。

定位：[HolidayApi.kt:38](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/schedule/HolidayApi.kt#L38)、[ScheduleViewModel.kt:254](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleViewModel.kt#L254)。

## P3

### P3-01　社区新帖可能插入不匹配的筛选列表

**代码推演。** 在只看其他作者或已关闭帖子的列表发帖成功后，插入分支只检查分类范围，未检查作者、状态或排序；刷新后帖子又消失。

**修复与验收：** 发帖后按原查询刷新，或复用相同筛选和排序条件。验收只看其他作者、已关闭、非更新时间排序三种视图。

定位：[DiscussionsViewModel.kt:97](../feature/community/src/commonMain/kotlin/com/xjtu/toolbox/community/DiscussionsViewModel.kt#L97)、[DiscussionsViewModel.kt:214](../feature/community/src/commonMain/kotlin/com/xjtu/toolbox/community/DiscussionsViewModel.kt#L214)。

### P3-02　连续展开两门课的分项成绩，加载提示会提前消失

**代码推演。** 先展开 A，再展开 B，若 A 先结束，会把共享 detailLoading 清空，即使 B 还没返回。B 重开时还可能重复请求。

**修复与验收：** 按课程 ID 跟踪进行中的加载；只允许本次请求清自己的标志。模拟 A、B 乱序完成并重开 B，确认 B 只请求一次。

定位：[JwappScoreViewModel.kt:197](../feature/score/src/commonMain/kotlin/com/xjtu/toolbox/jwapp/JwappScoreViewModel.kt#L197)、[JwappScoreViewModel.kt:213](../feature/score/src/commonMain/kotlin/com/xjtu/toolbox/jwapp/JwappScoreViewModel.kt#L213)、[JwappScoreScreen.kt:515](../feature/score/src/commonMain/kotlin/com/xjtu/toolbox/jwapp/JwappScoreScreen.kt#L515)。

### P3-03　打卡流水请求失败被显示为“暂无打卡流水”

**代码推演。** 主考勤成功、流水子请求超时时，异常被转成空列表，用户无法判断是真的没刷卡还是查询失败。

**修复与验收：** 区分无数据、不支持和请求失败。失败时在流水页显示单独重试，不打断其他两个分页。

定位：[AttendanceViewModel.kt:85](../feature/attendance/src/commonMain/kotlin/com/xjtu/toolbox/attendance/AttendanceViewModel.kt#L85)、[AttendanceScreen.kt:292](../feature/attendance/src/commonMain/kotlin/com/xjtu/toolbox/attendance/AttendanceScreen.kt#L292)。

### P3-04　网页导入结果可能只显示“写入 0 项”却已新增日程

**代码推演。** 实际确认分支只显示键的写入与保留数量、删除数量。仅导入自建日程时，记录经文件层合并，既没有显示新增行数，也未提示被过滤的不支持项。

**修复与验收：** 独立显示设置键、日程新增与跳过行数、不支持文件数。导入仅含两条日程的样本，检查汇总和实际列表完全一致。

定位：[WebArchiveHost.kt:125](../web/src/wasmJsMain/kotlin/com/xjtu/toolbox/web/WebArchiveHost.kt#L125)、[WebArchiveHost.kt:252](../web/src/wasmJsMain/kotlin/com/xjtu/toolbox/web/WebArchiveHost.kt#L252)、[WebArchiveRows.kt:47](../web/src/wasmJsMain/kotlin/com/xjtu/toolbox/web/WebArchiveRows.kt#L47)。

### P3-05～29　第二轮的小问题（合并列表）

均为代码推演。「核」一栏：✓ 为主审读过代码，其余为子代理报告。

| 编号 | 模块 | 问题 | 定位 | 核 |
|---|---|---|---|---|
| P3-05 | 考勤 | 接口没给结束节次时，结束时间按「最近的节次开始」匹配，多算一节；作息按今天的月份而非记录日期 | [AttendanceApi.kt:308](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/attendance/AttendanceApi.kt#L308) | |
| P3-06 | 考勤 | 周次仍按天数除以七计算，没锚到周一；学期起始日不是周一时整体错位 | [AttendanceApi.kt:300](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/attendance/AttendanceApi.kt#L300) | |
| P3-07 | 课表 | 没存钟点的老自建日程，App 内按整点画，导出日历文件却按节次表换算，两边时间不一致 | [ScheduleExport.kt:57](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleExport.kt#L57) | |
| P3-08 | 课表 | 编辑自建日程时把周次过滤到当前总周数再整串重建，超出的周静默丢失 | [CustomCourseDialog.kt:128](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/CustomCourseDialog.kt#L128) | |
| P3-09 | 课表（桌面） | 自建日程文件解码失败返回空表，下一次写入用空表覆盖，全部自建日程丢失 | [CustomCourseStore.kt:124](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/schedule/CustomCourseStore.kt#L124) | |
| P3-10 | 课表 | 假期教务未配置当前学期时返回空数组，直接取第一项报下标越界 | [JwxtScheduleApi.kt:107](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/schedule/JwxtScheduleApi.kt#L107) | |
| P3-11 | 课表 | 离线兜底把 1 月算成春季学期，与别处「1 月归秋季」不一致 | [JwxtScheduleApi.kt:300](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/schedule/JwxtScheduleApi.kt#L300) | |
| P3-12 | 图书馆 | 约座和签到入口不判进行中，刷新期间可再点；配合自动换座可能连环换座 | [LibraryViewModel.kt:636](../feature/library/src/commonMain/kotlin/com/xjtu/toolbox/library/LibraryViewModel.kt#L636) | |
| P3-13 | 图书馆 / 小岱 | 标为只读可并行的 `get_library` 会临时切账号在图书馆系统里的校区再切回，中途被杀会留在别的校区 | [AgentTool.kt:983](../data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentTool.kt#L983) | |
| P3-14 | 图书馆提醒 | 签到提醒从 App 第一次看到预约起算 25 分钟；在别处约的座到提醒时可能已过期。Worker 持续报错时无上限重试 | [LibraryReminderWorker.kt:62](../app/src/main/java/com/xjtu/toolbox/notification/LibraryReminderWorker.kt#L62) | ✓ |
| P3-15 | 社区 | 表情回应失败时整对象回滚到点击前快照，会盖掉期间刷新到的新内容 | [DiscussionDetailViewModel.kt:55](../feature/community/src/commonMain/kotlin/com/xjtu/toolbox/community/DiscussionDetailViewModel.kt#L55) | |
| P3-16 | 社区 | 发送中页面被重建，提交照常成功但输入框还留着原文，再点一次会重复发楼 | [DiscussionDetailScreen.kt:517](../feature/community/src/commonMain/kotlin/com/xjtu/toolbox/community/DiscussionDetailScreen.kt#L517) | |
| P3-17 | 社区提醒 | 当前账号为空时不写收纳，却照样推进已读游标，这批回复和提及就此丢失 | [ReminderChecks.kt:435](../data/src/commonMain/kotlin/com/xjtu/toolbox/notification/ReminderChecks.kt#L435) | ✓ |
| P3-18 | 评教 | 主观题评语不够最小长度时只补一次默认句，要求五十字时仍被拒 | [QmsJudgeApi.kt:252](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/judge/QmsJudgeApi.kt#L252) | |
| P3-19 | 下载 | 续传时 416 直接判完成，206 不核对起点，没有 ETag，写完不比对大小；同路径旧文件可能被当成下完 | [AppDownloadEngine.kt:44](../app/src/main/java/com/xjtu/toolbox/media/AppDownloadEngine.kt#L44) | |
| P3-20 | 下载 | 回放大小用 32 位整数，超过 2GB 变成负数，卡片上不显示大小 | [LmsModels.kt:426](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsModels.kt#L426) | |
| P3-21 | 教材 | 清缓存另起协程，和紧跟的重新打开并发，可能删掉刚下好的页 | [Jiaocai1ReaderViewModel.kt:57](../feature/jiaocai/src/commonMain/kotlin/com/xjtu/toolbox/jiaocai1/Jiaocai1ReaderViewModel.kt#L57) | |
| P3-22 | 小岱 | 判断微信和搜狗跳转链接用「主机名包含」，`mp.weixin.qq.com.evil.net` 也算，会从手机本机直连该主机 | [AgentWeb.kt:235](../app/src/main/java/com/xjtu/toolbox/agent/AgentWeb.kt#L235) | |
| P3-23 | 小岱 | 中转站在 200 状态下发的 error 帧被跳过并当成断流，静默重试两次后只报「连接中断」，限流、余额不足等真实原因丢失 | [SseAgentTransport.kt:181](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/agent/SseAgentTransport.kt#L181) | |
| P3-24 | 小岱 | 记忆的键名 `__order` 与内部顺序键相撞；值里的换行原样进系统提示，可伪造标题段 | [AgentMemory.kt:43](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentMemory.kt#L43) | |
| P3-25 | 小岱 | 工具里十几处 `catch (e: Exception)` 没有先放行取消，停止后还会走缓存回退继续跑（P2-18 的成因之一）。服务端失败分支落盘的历史停在 user 消息上 | [AgentTool.kt:481](../data/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentTool.kt#L481)、[ServeAgent.kt:302](../server/src/main/kotlin/com/xjtu/toolbox/server/ServeAgent.kt#L302) | |
| P3-26 | 认证 | 每新建一个登录状态对象就把全局密码闸门换成指向自己的弱引用，后台任务也会新建临时实例；目前无实际影响，修好界面层熔断后会被抵消 | [AppLoginState.kt:116](../app/src/main/java/com/xjtu/toolbox/auth/AppLoginState.kt#L116) | |
| P3-27 | 存储 | cookie 落盘只转义值里的竖线，名字、路径、域不转义，恶意 cookie 名可在重启后变成别的域的 cookie。加密存储首次打开失败不分原因就删文件重建，密钥库临时故障会清空账号表 | [PersistentCookieJar.kt:306](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/network/PersistentCookieJar.kt#L306)、[SecurePrefs.kt:58](../shared/data/src/androidMain/kotlin/com/xjtu/toolbox/data/SecurePrefs.kt#L58) | |
| P3-28 | 更新 | 安装包下载不响应取消，临时文件名固定（重复点击会并发写同一文件）；GitHub 渠道拿不到哈希时跳过校验仍可安装 | [AppUpdater.kt:471](../app/src/main/java/com/xjtu/toolbox/update/AppUpdater.kt#L471) | ✓ |
| P3-29 | 网络 | 明文 HTTP 全域放开，非 Secure 的会话 cookie 也注到 `http://`，通用浏览器允许混合内容；公共 Wi-Fi 下可被嗅探。属于为校内无 HTTPS 站点做的取舍，建议收窄到清单内域名 | [network_security_config.xml:8](../app/src/main/res/xml/network_security_config.xml#L8)、[BrowserScreen.kt:547](../app/src/main/java/com/xjtu/toolbox/browser/BrowserScreen.kt#L547) | ✓ |

## 设计建议

以下为页面结构和交互代码审读，未做真机视觉评分。建议用窄屏、深色模式、大字号和自定义壁纸复核。第 1～4 条来自第一轮，第 5～13 条来自第二轮。

1. **存档导入：让用户看懂会失去什么。** 当前显示键、store、红线等工程概念，整张表被算作一条。改为“新增 12 条日程、替换 2 条、删除 3 个会话”，按账号展开差异，镜像使用“确认覆盖并删除”而非与合并共用“确认导入”。见 [ArchiveImportPrompt.kt:22](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/archive/ArchiveImportPrompt.kt#L22)。
2. **首页：给下一项留出视觉主位。** 同一块动态壁纸上依次可能出现紧急公告、下一项、考试、收件箱、普通公告，横线层层分隔。保留紧急公告和一条醒目的时间地点，把普通公告移到常用入口之后。用字重和留白区分主次，减少分隔线；在明暗壁纸下都保住地点和时间的对比。见 [HomeCardGroupScreen.kt:1035](../feature/home/src/commonMain/kotlin/com/xjtu/toolbox/home/HomeCardGroupScreen.kt#L1035)。
3. **考勤、校园卡：把当前范围露在页面上。** 只有日期图标时，用户要点开菜单才能确认学期。用“本学期 ▾”“近 30 天 ▾”作为短筛选入口，保留当前数据的实际日期；更新失败时就地显示“仍为 11 月数据 · 重试”。见 [AttendanceScreen.kt:158](../feature/attendance/src/commonMain/kotlin/com/xjtu/toolbox/attendance/AttendanceScreen.kt#L158)、[CampusCardScreen.kt:207](../feature/campus/src/commonMain/kotlin/com/xjtu/toolbox/card/CampusCardScreen.kt#L207)。
4. **图书馆：确认选座前复述地点。** 把校区、楼层、区域、座号合成一行稳定的确认摘要，选区切换时清空旧选择，数据未完成匹配前禁用确认。避免用户在平面图、列表、预约弹层间反复核对。见 [LibraryScreen.kt:568](../feature/library/src/commonMain/kotlin/com/xjtu/toolbox/library/LibraryScreen.kt#L568)。
5. **图书馆：换座要让用户知道。** 「预约」恒带自动换座，已有预约时静默换掉，没有二次确认；「我的预约」查询失败时用户并不知道这一点会换座。和第 4 条的确认摘要合在一起做：摘要里写明「将释放 X 座，改约 Y 座」。见 [LibraryViewModel.kt:615](../feature/library/src/commonMain/kotlin/com/xjtu/toolbox/library/LibraryViewModel.kt#L615)。
6. **小岱：写操作按后果分级确认。** 报名、发帖、远程工具、个人信息有确认卡或弹窗；记忆、定时任务、日程、待办、存文件、改设置没有。按「只读 / 本机可撤销 / 持久或出网 / 学校系统」四级统一，本机可撤销的给撤销入口即可，不必都弹窗。对应 P1-07。
7. **小岱：长对话和切会话。** 上下文没有压缩，到 80 万 token 直接要求新建对话，之前每轮全量重发。生成中切会话或新建对话，那条问句只落在界面消息里，切回来看得到问句，模型却不记得。并行查询遇到第一个未声明可并行的工具就停，「查课表 + 联网搜」这种常见组合仍然串行。见 [AgentViewModel.kt:465](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentViewModel.kt#L465)、[AgentRunner.kt:174](../feature/agent/src/commonMain/kotlin/com/xjtu/toolbox/agent/AgentRunner.kt#L174)。
8. **课表：调休补课日是空的。** 只剔除放假日的课，不处理周末按某个工作日上课的补课日，课表、动态通知和导出的日历在补课日都没有课。见 [HolidayApi.kt:69](../shared/data/src/commonMain/kotlin/com/xjtu/toolbox/schedule/HolidayApi.kt#L69)。
9. **下载管理：危险操作和常用操作挨得太近。** 任务卡上的 X 不经确认直接删文件和记录，紧挨「继续 / 重试」，容易误删几百 MB 的半成品；左滑删除反而有确认。图片类附件点了只能全屏预览，没有保存入口。见 [DownloadManagerScreen.kt:447](../feature/lms/src/commonMain/kotlin/com/xjtu/toolbox/media/DownloadManagerScreen.kt#L447)。
10. **教材：单页失败先重试这一页。** 单页加载失败只有「重新打开」，会清掉整本书的缓存再重开。偶发网络失败应只重试当前页。见 [Jiaocai1ReaderScreen.kt:599](../feature/jiaocai/src/commonMain/kotlin/com/xjtu/toolbox/jiaocai1/Jiaocai1ReaderScreen.kt#L599)。
11. **成绩：说明 GPA 的口径。** 「初修挂科不计、重修或补考挂科计入」的算法界面上没有说明，和教务成绩单的数字对不上时用户无从判断。在 GPA 卡片加一行口径说明。见 [ScoreCalculator.kt:153](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/score/ScoreCalculator.kt#L153)。
12. **首页与底栏：可配置项的组合太多。** 首页两套布局、底栏可放任意功能页、子页悬浮小岱球、玻璃与普通两种质感、简化光效开关叠在一起。每加一个页面都要在这些组合下各验一遍，第一轮的首页建议（第 2 条）也要在两套布局下各做一次。建议定一套默认组合作为主验收路径，其余组合降为兼容性保证。
13. **视觉一致性：收敛圆角、字号和颜色。** `app` 与 `feature` 里统计到 21 种圆角取值、约 30 种字号，其中有 9sp、10sp、10.5sp 这类偏小的字（首页磁贴、空教室图表、校园卡页都有）。硬编码颜色 554 处，分布在 59 个文件：小游戏和分享海报用固定色合理，但思源、图书馆座位图、选课、账号页这些业务页也有，深色模式和自定义主题色下容易出对比度问题。建议定 5 到 6 档圆角和字号的命名刻度，业务页的颜色改取主题令牌。更新日志里旧版本条目仍写「屁岱」，其余界面已统一为「小岱」。

## 决策记录

2026-12-12 与项目负责人逐条确认的结果。总原则：**不做补丁式修复，找到根因规范修正，必要时改写实现。**

| 项 | 决定 |
|---|---|
| 设计 1 导入弹窗 | 随导入重写一起做。弹窗直接说结果（新增几条日程、替换几条、删除几条），「用备份替换本机」用单独的「替换并删除」按钮。 |
| 设计 2 首页头卡 | 不拆块，所有行留在头卡里。去掉横线改用留白，下一项放大，考试和待办合成一行小字，普通公告多于一条时折成「还有 N 条公告」。 |
| 设计 3 考勤、校园卡范围 | 用标准副标题显示实际数据的学期或日期范围。副标题只是文字，不可点、不弹菜单，切换仍走右上角图标。切换失败用短提示或整页失败态。 |
| 设计 4 选座确认摘要 | 做。校区、楼层、区域、座号合成一行，数据匹配完成前禁用确认。 |
| 设计 5 自动换座 | 已有预约时，确认摘要写明「将退掉 X，改约 Y」，点了才换。 |
| 设计 6 小岱确认 | 按后果分四档，工具声明自己的档位，由工具循环统一执行。已核实记忆、定时任务、改设置目前是直接执行、不出卡。 |
| 设计 7 小岱体验 | 做「问题一发出就进历史」和「更多只读工具并行」。长对话压缩不做：用户不跑超长任务，也没有重要的对话资产。 |
| 设计 8 调休补课日 | 不另做。教务的调停课记录（`xsdkkc.do`）已在取课表时合进课表（`JwxtChanges`），调休补课由教务按调课录入，课表、小组件、提醒、导出读的都是合并后的数据。只剔除放假日的过滤保留。 |
| 设计 9 下载管理 | 卡片上去掉 X，删除统一走左滑或长按并确认。图片附件预览页加保存。 |
| 设计 10 教材重试 | 失败页先只重试这一页，连续失败后才给「清缓存重新打开」。 |
| 设计 11 GPA 口径 | 不做（不再收集真实数据样本）。 |
| 设计 12 选项组合 | 定「卡片组首页 + 悬浮底栏 + 默认五格」为主线，其余组合只保证可用。 |
| 设计 13 视觉刻度 | 先定命名刻度（圆角 5 档、字号 6 档、最小字号 11），按页面逐步迁移，先迁业务页的硬编码颜色。 |
| 修复范围 | 全部连续做完，不分批停顿。 |
| 导入入口 | 不做临时下线，直接重写。 |
| 提交方式 | 直接推 dev 或走 PR，视改动大小灵活决定。 |
| 插件信任 | 官方市场目录加签名并在端内固定公钥；第三方来源的 dex 插件在确认弹窗里写明「能读取账号和密码」。官方目录签名不做；第三方目录的风险提示已加。 |
| 图书馆页结构 | 地图铺满标题栏以下的全部空间，整页不再上下滚动。楼层和区域固定在地图上方；我的预约缩成一条细条；点座位后底部浮出座位号和预约按钮。 |
| 图书馆区域切换 | 楼层下面一行可横滑的区域按钮，按钮上写空座数，没空座的变灰。 |
| 图书馆座位号 | 看整区时不标号；放大到座位足够大时显示数字部分；选中的座位始终在底部浮条显示完整座位号。 |
| 图书馆地图对齐 | 在生成工具里加对齐步骤（成行成列、统一大小、摆正），由实施方自行对齐并出图自查，不需要逐区过目。 |

## 验证记录

- 常规任务：`.\gradlew.bat --continue --offline -PtestForks=2 :app:testDebugUnitTest jvmTest :desktop:test :server:test :web:wasmJsBrowserTest`，构建成功。25 组有结果的测试任务，含 Gradle 复用；移除探针后再次运行 :feature:campus:jvmTest、:app:testDebugUnitTest，成功。
- 最终常规 XML 汇总：Android 771、共享与功能模块 JVM 1,804、桌面 171、服务端 175、Web 浏览器 74，共 2,995；2,994 通过、0 失败、1 跳过。跳过项为 [MakeWritableJvmTest.kt:22](../shared/data/src/jvmTest/kotlin/com/xjtu/toolbox/MakeWritableJvmTest.kt#L22) 的 POSIX 文件属性前置条件。三个临时实验不计入总数。
- 重点走查：存档、日程、提醒、小组件、考勤、成绩、校园卡、教师查询、通知、图书馆、回放下载、助手、社区、首页和设置。桌面与 Web 重点核查共享逻辑与存档。教材、游戏、场馆等仅抽查部分路径。账号登录、WebVPN、插件、联机、后台保活等未逐功能端到端验收。
- 本机 ADB 未连接设备；未用真实校园账号、未实际提交订单或预约。没有真机帧耗时、耗电、峰值内存和外部接口成功率数据。Android 单测与 Web 浏览器测试均不覆盖全部用户操作。

### 第二轮

- 方式：只读代码，没有改业务文件、没有跑构建和测试、没有实验。主审负责应用壳、后台提醒、小组件、更新与插件、本地服务端、视觉一致性统计；两个子代理分别负责小岱加认证会话、各业务功能模块。子代理报告的 P1 和一部分 P2 由主审回读代码核实，条目里已标注。
- 对第一轮的抽查：回读了 P1-02（预览文件复制进暂存区、启动时扫描暂存区）和 P1-05（先改学期、失败只置错误）的代码，与描述一致。
- 读过且没有发现问题的区域：`xjtu://` 深链白名单、内部启动别名、更新包校验、插件包验签与路径检查、本地服务端的令牌闸门与地址校验、备份排除规则、崩溃上报脱敏、切账号的代数校验、小岱工具循环的配对与确认绕过、教材批注落盘、逐帧动画的可见性门控。
- 没有细读的区域：小游戏、桌面端与 Web 端的界面层、本地服务端的各业务路由、插件运行时、XJTULogin 全文、空教室、黄页、学业进度、成绩单、师资、场馆、付款码等页面。
- 性能结论全部来自静态阅读，没有帧耗时、内存和耗电数据。
- 依赖告警：GitHub 上 12 条 Dependabot 告警针对 `main`。`dev` 已由提交 ff6650295 把相关间接依赖抬到修复版本，本轮用依赖解析结果逐条确认；其中只有 guava 会打进正式包。`dev` 合入 `main` 后告警应自动关闭，这一步未验证。

### 跨页面回归用例

| 场景 | 操作 | 通过标准 |
|---|---|---|
| 旧请求后到 | A 翻页或加载区域，切 B，先回 B、再回 A | B 的内容、缓存、页码、按钮和加载态都不受 A 影响 |
| 切换失败 | A 有数据，切 B，B 请求失败 | 展示 B 的明确错误，或回退 A 并标明实际范围 |
| 后台刷新 | 进程冷启动，仅后台获得变更 | 通知、组件、首页离线重开后的时间和地点相同 |
| 导入中断 | 预览、写第 N 行、写标记三个时刻分别退出 | 未确认零写入；已确认可恢复或明确说明已完成的部分 |
| 身份与日期 | A→B→A、跨学期、跨日后再回前台 | 旧请求不能覆盖当前数据，失败不会伪装成空结果 |
