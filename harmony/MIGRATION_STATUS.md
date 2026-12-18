# 鸿蒙薄壳迁移进度

**当前阶段为共享代码合并，尚未完成整体验收。** 2026-12-18 更新。本页记录 [54693eb59](https://github.com/JimmyWang0417/dzhz/commit/54693eb59b9c66382d35f2678911a9c08ede6483) 的源码状态。行号链接固定到该版本，后续改动以新的核对记录为准。

| 核对维度 | 结果 | 如何理解 |
| --- | --- | --- |
| [路由定义](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/nav/AppRoute.kt) | 58 种 | 包括弹层、带参数的详情页和插件页。底栏「我的」与首页搜索另列 |
| 有处理路径 | 56 / 58，96.6% | 含功能不全的页面、普通网页和弹层。不能据此计算薄壳完成率 |
| 受限入口 | 2 / 58 | Plugin、PluginTools 仍依赖 DEX。仅显示限制，未计入接通 |
| 全部操作通过鸿蒙设备回归 | 本版本暂无逐条通过记录 | 旧版本的登录、冷启动与课表反馈不替代本版验收 |
| [薄壳例外清单](tests/policy/shell-exceptions.txt) | 26 条 | 包括平台绑定和历史差异。条数不等于缺失页面数，列入例外也不代表获得批准 |

## 距离薄壳还有哪些工作

1. **根页面和导航。** [手机端入口](client/src/ohosMain/kotlin/PhoneApp.kt) 仍有 1443 行。两端已共用登录门禁、部分路由策略、10 个校园页面和 8 个游戏入口的分发。其余不少页面仍在 Android 与鸿蒙分别装配。验收时要检查上游修改页面后是否还需单独改鸿蒙分支。
2. **数据和状态。** [Campus.kt](client/src/commonMain/kotlin/Campus.kt) 仍有教务、思源、校园卡地址。思源待办的请求、解析和截止历史已共用。仍需消除其他站点的重复请求和缓存规则。
3. **界面和构建。** 玻璃底栏、Markdown、头像与部分组件仍有平台实现。逐条区分必要系统适配与重复界面，检查 [构建选源](client/build.gradle.kts) 和 [MIUIX 兼容处理](miuix.gradle.kts)。不扩大例外表。
4. **验收。** 功能和架构收敛后，按[设备验收说明](README.md#模拟器验收)核对包、提交与 ABI。只在鸿蒙运行设备测试。分开记录访客、登录、离线、权限拒绝、进程恢复和切号结果。真实提交、领取、支付不由自动化代办。

## 近期进展与证据

| 提交 | 改动 | 仍需检查 |
| --- | --- | --- |
| [54693eb59](https://github.com/JimmyWang0417/dzhz/commit/54693eb59b9c66382d35f2678911a9c08ede6483) | 日程与收纳接入共享思源待办解析、截止历史和账号校验，例外减少 1 条 | 切号、删除缓存、离线恢复 |
| [37300cc19](https://github.com/JimmyWang0417/dzhz/commit/37300cc19051194e32331ce7940ed9a2c21c8ff2) | 全校课程、校历、证明材料、提示和 WebVPN 转换器改由共享入口分发 | 登录门禁、链接策略和返回栈 |
| [a6a5e739c](https://github.com/JimmyWang0417/dzhz/commit/a6a5e739c059282092a1fdd6f880dd5507d08ece) | ArkUI 提供系统品牌色，默认、系统、自选和首页背景取色由共享主题处理 | 系统换色、前后台恢复及读取失败时的实际配色 |
| [a4c713c5](https://github.com/JimmyWang0417/dzhz/commit/a4c713c509cb94d42e960bf89266e540d23bd085) | 共用节假日主源、跨年回退、离线缓存，课程详情接入教室座位数 | 断网及跨年显示 |
| [f7652805](https://github.com/JimmyWang0417/dzhz/commit/f76528057242a59d46a60ec3b558604efb20dedd) | 共用课程考勤、思源关联及设置项规则 | 学期变更、静默认证、切号和课程详情回跳 |
| [0a11a556](https://github.com/JimmyWang0417/dzhz/commit/0a11a556a7e2be8c88c99b83803dbdabe9696b46) | 注册表异常时停止清理插件包 | 存储写入中断和恢复 |

本轮[离线测试](tools/test.sh)通过 535 项（JVM 356、Python 54、Node 125），另有思源截止相关的 15 项 JVM 测试通过。鸿蒙 ARM64 和 x86_64 Kotlin 编译及 Android 入口编译通过。此前 ArkTS 验证沿用旧原生库。本版完整 HAP、逐路由设备回归和独立复审均待完成。

## 58 条路由逐项核对

每行的路由名链接到本次核对的处理位置。左列编号沿用源码声明顺序。最后一列同时标出已知差异与待测场景，待测不表示已发现故障。

| 序号 | 路由与源码 | 当前处理 | 缺口、限制或待验场景 |
| ---: | --- | --- | --- |
| 1 | [Main](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L721) | 首页、常用功能、卡片及摘要 | 部分分类统计和插件入口仍缺，核对默认排序和刷新 |
| 2 | [Schedule](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L812) | 课表、考试、调课、自建课程、考勤关联 | 好友课表和壁纸待补，思源截止缓存待验 |
| 3 | [Agent](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L853) | 小岱会话、图片、语音与分享草稿 | 验证中断、草稿恢复、工具范围及切号 |
| 4 | [Zyxf](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1165) | 学辅目录、检索、分块另存和历史 | 验证取消、打开失败与重下 |
| 5 | [PaymentCode](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L513) | 付款码弹层和加餐券选择 | 验证隐私保护、窗口亮度及退后台恢复 |
| 6 | [EmptyRoom](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L36) | 公开排课快照、楼栋与节次筛选 | 仅反映排课，不提供实时占用 |
| 7 | [Notification](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L36) | 多来源通知、检索、翻页和详情 | 非 OA 的解析和搜索仍需合并 |
| 8 | [Attendance](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L947) | 学期、按课统计、打卡流水 | 校外 WebVPN、缓存及课表角标待验 |
| 9 | [Judge](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L936) | 评教列表、问卷、提交和撤回 | 仅合成验证，未操作真实问卷 |
| 10 | [SsActivity](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L924) | 活动报名、取消和现场签到签退 | 仅前台按需定位，附件及团体报名待核 |
| 11 | [TermReport](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1029) | 学期与年度手账、本机查看和打码 | 背景音乐、图片导出与分享尚缺 |
| 12 | [JwappScore](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1092) | 成绩查询、分项和精确分 | 成绩报表尚缺 |
| 13 | [Library](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1203) | 图书馆选座、扫码、预约及签到 | 验证会话恢复、拒权、座位状态和收纳更新 |
| 14 | [CampusCard](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1135) | 校园卡余额、流水与餐报分享 | 未接充值和挂失，核对区间查询与首页统计隔离 |
| 15 | [Coupon](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1145) | 加餐券筛选、领取和首页摘要 | 未真实领取，临期提醒和跨进程恢复待验 |
| 16 | [Transcript](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1102) | 成绩单申请、短信验证和 PDF 另存 | 同源 PDF 限 32 MiB，未提交真实申请 |
| 17 | [Certificates](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L39) | 证明目录与成绩单入口 | 核对本研身份及校方网页免登录 |
| 18 | [StudentInfo](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L702) | 个人档案与验证后限时展示 | 验证取消、迟到回调和后台隐藏 |
| 19 | [Venue](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1195) | 场馆、时段、订单与校方验证 | 独立 HTTPS WebVPN 会话，网关到原站仍为 HTTP |
| 20 | [DownloadManager](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1168) | 下载记录、回放队列、暂停与恢复 | 验证重启续传、文件授权失效与切号 |
| 21 | [Lms](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1150) | 思源课程、活动、附件、回放和消息 | 验证双路音频、校园流及过期签名恢复 |
| 22 | [Jiaocai](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L964) | 教材服务、检索与分类 | 验证独立校方认证和超星回跳 |
| 23 | [Jiaocai1](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L964) | 教材书架、全文入口与阅读进度 | 验证默认页签、离线文件和重启恢复 |
| 24 | [Jiaocai1Reader](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1014) | PDFKit 按页阅读 | 插件批注与伴读依赖未定的执行方案 |
| 25 | [SchoolCourse](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L38) | 全校课程、学期和院系筛选、分页 | 真实教务权限和空结果待验 |
| 26 | [SchoolCalendar](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L38) | 校历、原图预览和另存 | 验证跨年、原图保存和取消 |
| 27 | [YellowPage](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L37) | 校园黄页、部门和号码预填 | 验证拨号盘与无处理应用时的反馈 |
| 28 | [DegreeProgress](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1113) | 培养方案、在修课程和学业进度 | 仅用户主动重算，权限失败待验 |
| 29 | [CampusBus](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L36) | 校车班次、站点和余量查询 | 未接订座 |
| 30 | [Fitness](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1050) | 校园体育课程、体测、乐跑成绩与历史 | 实时乐跑定位仍待明确，单次定位不涵盖持续跟踪 |
| 31 | [Iclassface](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1088) | 快速考勤流水查询 | 只查询，核对日期及校外访问 |
| 32 | [Browser](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L411) | 应用内网页、历史返回和外跳 | 会话预热、跳转和关闭策略仍需统一 |
| 33 | [Plugin](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L412) | 受限 · DEX 插件页面 | 不执行，跨端执行器实验暂停 |
| 34 | [Plugins](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L674) | 插件列表、市场与本地导入 | 核对升级、损坏清单、重启和卸载 |
| 35 | [PluginWeb](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L413) | 普通网页插件启动前复验 | 独立认证包不支持，WebVPN 可能要求重新登录 |
| 36 | [PluginTools](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L412) | 受限 · DEX 插件工具 | 不执行，不增加脚本注入或桥接权限 |
| 37 | [PluginDetail](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L677) | 插件详情、签名和安装确认 | 验证换签、降级、写入中断及恢复 |
| 38 | [Settings](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L880) | 设置、主题、底栏和默认页面 | 网络模式、后台提醒与更新等仍有差异 |
| 39 | [Tips](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L39) | 小贴士、常见问题与路由跳转 | 核对链接、已读和返回 |
| 40 | [Inbox](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L802) | 收纳、消息和待办 | 思源作业合并与日程读缓存仍需统一 |
| 41 | [QrScan](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L836) | 扫码与登录确认入口 | 验证相机拒权、取消、切号和释放 |
| 42 | [Community](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L897) | 社区列表与独立 GitHub 登录 | 真实授权和锁库恢复待验 |
| 43 | [Feedback](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L911) | 反馈中心与诊断预览 | 仅勾选附带诊断才提供机型和系统版本 |
| 44 | [CommunityPost](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L897) | 社区帖子与回复 | Markdown 和重定向图片存在差异 |
| 45 | [NoticeDetail](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L799) | 项目公告详情与编号查找 | 缓存仍在内存，核对外链和无效编号 |
| 46 | [Faculty](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L37) | 教师检索、筛选、主页和照片 | 非规范主页与外站图片可能无法加载 |
| 47 | [Accounts](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L680) | 账号管理、添加、切换、退出及删除 | 核对锁库回滚、MFA、删除范围与隔离 |
| 48 | [WebVpnConverter](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L39) | WebVPN 地址转换与申请跳转 | 验证网关拒绝和返回行为 |
| 49 | [OfficialServices](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1120) | 官方服务目录、检索和详情 | 浏览器预热和校外自动判断仍缺 |
| 50 | [Games](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L28) | 游戏大厅、最近玩过和战绩 | 核对统计恢复、排行榜及返回 |
| 51 | [Game2048](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L29) | GPA 2048 本地玩法 | 核对存档与音效 |
| 52 | [GameMerge](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L30) | 合成西交大原包内页面 | 核对离线隔离、暂停、重开和销毁 |
| 53 | [GameBlocks](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L31) | 方块本地玩法 | 验证手势、切后台与恢复 |
| 54 | [GameHop](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L32) | 跳一跳及地标图片 | 验证贴图、音效与中断 |
| 55 | [GameGomoku](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L33) | 五子棋本地玩法 | 附近蓝牙联机暂缓 |
| 56 | [GameGo](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L34) | 围棋本地玩法 | 附近蓝牙联机暂缓 |
| 57 | [GameXiangqi](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L35) | 象棋本地玩法 | 附近蓝牙联机暂缓 |
| 58 | [Match](https://github.com/JimmyWang0417/dzhz/blob/54693eb59b9c66382d35f2678911a9c08ede6483/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L954) | 匹配交友、分享码与本地对比 | 验证相机、相册取消和账号隔离 |

## 不单独计入路由的入口

| 场景 | 当前进度 | 还要验证 |
| --- | --- | --- |
| 首启和账号恢复 | 共用协议版本与首次账号引导，安全库不可用时提供重试 | 首启中断、升级、锁库与解锁恢复 |
| 我的 | 共用登录表单、短信验证、头像裁剪、退出确认 | 进度、失败重试、头像更新及切换账号后的资料一致性 |
| 首页搜索 | 原地展开，支持别名、拼音与首字母匹配 | 键盘、返回、搜索结果跳转和原滚动位置 |
| 首页卡片与常用功能 | 共用部分统计、问候和布局规则，按当前账号读取缓存 | 分类统计和插件入口仍有差异，需要核对默认卡片与顺序 |
| 底栏与窗口 | 有共享底栏规则、窗口短边判断与系统栏适配 | 横屏、键盘、安全区、玻璃采样与动效开销 |
| 系统分享与深链 | 文字和链接进入材料面板，提示词仅填草稿 | 冷启动、重复投递、切号、取消和返回 |
| 日历 | 默认只读本应用创建的日程。选择其他日历后才申请扩大读取范围 | 权限拒绝、重复事件、跨学期隔离。禁止系统日历删除 |
| 通知与快捷方式 | 普通通知与 APK 默认四项长按菜单 | 后台准点切换尚缺，长按菜单不能按用户顺序重排 |
| 文件和媒体 | 接入用户选图、另存、预览、系统分享和回放队列 | 空间不足、中断、授权失效、音频焦点与跨账号清理 |

## 哪些能力保留暂缓

原 57 个 H 类子项初始记录为 48 项批准、8 项暂缓、1 项拒绝。该数字描述审批范围，不代表开发完成度。H12b 后续仅开放现有分块和队列，因此原 8 项中仍有 7 项整体暂缓，另有 1 项部分放行。A–F 原题缺失，不推定授权。

### 优先复核的四项

以下顺序仅用于安排调研。四项均未获实施授权，过去合计 42～104 人时的粗估没有设备实测依据，不能据此推算交付日期。

| 项目 | 已核对的能力 | 下一步与放行条件 |
| --- | --- | --- |
| H19b 蓝牙联机 | [共享联机层](../feature/game/src/commonMain/kotlin/com/xjtu/toolbox/game/net)已有大厅、二维码、协议和传输接口。本地 SDK 提供 GATT 服务端、客户端、扫描及广播，涉及 ACCESS_BLUETOOTH | 先区分 [Android 控制器](../app/src/main/java/com/xjtu/toolbox/game/net/OnlineController.kt)中的握手、超时与 BLE 操作。获批后只适配传输，双机验证发现、重连、拒权和退出即停。当前保留本地玩法 |
| 一镜到底 | [原转场](../app/src/main/java/com/xjtu/toolbox/sharedview/SeamlessPageActivity.kt)依赖页面起点和导航。[鸿蒙入口](host/entry/src/main/ets/pages/Index.ets)挂载 Compose 画面。ArkUI 的 geometryTransition 和 sharedTransition 尚无直接操作内部 Compose 节点的证据 | 优先核查 CMP 与 MIUIX 共用起点、返回手势和中断恢复的能力。不在 ArkUI 重画页面 |
| H18c 实况窗 | [共享日程通知](../core/src/commonMain/kotlin/com/xjtu/toolbox/schedule/DynamicScheduleNoticeBinding.kt)已接[普通通知](host/entry/src/main/ets/pages/ScheduleNotice.ets)。本地 SDK 可检查启用状态和启动、更新、停止实况窗，也有无权限错误 | 最终设备回归先验普通通知、锁屏隐私、前后台切换和准点更新。确认有展示缺口且具备使用资格后再审，后台调度另验 |
| H17d 自动勿扰 | [原调度器](../app/src/main/java/com/xjtu/toolbox/notification/AutoDndScheduler.kt)需比较原状态与当前状态。本地公开 SDK 声明中尚未找到可验证完整恢复流程的接口 | 先证明取消、崩溃重启、用户手动改动时均能正确恢复或保留用户选择。继续使用普通提醒，不改全局勿扰 |

### 按实际需求再审

- **H12b** 已接现有 Ktor 分块和共享思源队列。仅在续传、重启或切号出现可复现缺口时评估专用接口。
- **H19d** 沿用原识别流程，有明确能力缺口再评估新服务。
- **H20d** 交付范围限未签名 HAP。签名、凭据和商店发布另审。

### 继续暂缓

- **H05b、H08b** 继续使用现有 Ktor 与存储。出现无法处理的请求或可量化的存储瓶颈后再审。
- **[跨端插件执行器](PLUGIN_COMPATIBILITY.md)** 暂停实验。仅维护市场、详情、验签和普通网页插件，保持原 Web 格式与 web-ui 权限边界。

**其他边界**　H16c 系统日历删除已拒绝。H18a 桌面卡片逐项另审。

[审批边界测试](tests/policy/test_approval_boundaries.py)检查部分已知系统接口和配置，并用反例验证拦截。该检查不涵盖所有 Kotlin、原生调用与依赖，仍需人工核对。更多操作限制见[功能矩阵](FEATURES.md)。
