package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute

/**
 * 主页宫格和全局搜索共用的服务目录。
 *
 * 新功能只在这里加一条：首页会出格子，搜索也能搜到。
 * 别再在 `GlobalSearchIndex` 里手写第二份清单。
 * [audience] 非空时，只给对应本科/研究生身份看。
 *
 * `:core` 里的消费方是「服务与状态的**卡片模型**」（[HomeCards]）：它把这份目录按
 * [ServiceCategory] 分组、再把每个功能此刻的状态填进对应那一行。各端只决定画不画、
 * 以及哪些入口在自己的外壳里真能打开（能打开的那一份由各端自己声明）。
 */
enum class ServiceCategory(val title: String, val subtitle: String) {
    LIFE("校园生活", "支付场馆与校园服务"),
    CLASS("教务与课程", "课程成绩与考勤"),
    STUDY("资料与自习", "教材资料与学习空间"),
    TOOL("工具与助手", "智能助手与连接工具"),

    /**
     * 单独一类而不是塞进 [TOOL]：「工具与助手」装游戏语义不搭，
     * 而底栏已经是 5 个 tab（miuix 的上限就是 5），加不了 tab，
     * 所以走首页分类卡这一层。
     */
    PLAY("课余", "活动、小游戏与匹配"),
}

data class AppService(
    val route: AppRoute,
    val title: String,
    val subtitle: String,
    val category: ServiceCategory,
    val aliases: List<String> = emptyList(),
    val showOnHome: Boolean = true,
    val audience: AccountType? = null,
    /**
     * 页面里的功能，写成「名称：说明」。小岱的 app_guide 照这里讲、全局搜索按名称搜；
     * 页面里加了能单独说出名字的功能就登记在这，不然小岱会说 App 没有。
     */
    val features: List<String> = emptyList(),
    /**
     * 这是插件公开页，不是内置功能（2026-11）。
     *
     * 插件页由宿主在运行时追加到目录末尾（见 `HomeHost.extraServices`）。首页编辑态的
     * 添加面板、经典版的服务列表靠这个标记在**内置功能之后**插一行小标题「插件」，
     * 内置功能那边不加标题。
     */
    val pluginPage: Boolean = false,
    /** 插件页声明的图标（语义名，见 `HomeIcons.semantic`）；空 = 按类型默认（dex 拼图 / web 地球）。 */
    val iconName: String = "",
    /** 插件页声明的图标颜色 `#RRGGBB`；空 = 按类型默认（dex 橙 / web 蓝，与列表里的类型徽章同色）。 */
    val colorHex: String = "",
)

object AppServices {
    /**
     * 第三方整理的西交常用网站导航（fjinzey-ctrl/xjtu-links，#762）；必须在 [all] 之前初始化。
     * 内置浏览器进页时先补新统一认证，页里点开的校内站点免密进入（#1020）。
     */
    val XJTU_LINKS = AppRoute.Browser("https://xjtu-links.com/")

    val all: List<AppService> = listOf(
        AppService(AppRoute.Schedule, "日程", "本学期课表与考试", ServiceCategory.CLASS, listOf("课表", "课程", "schedule", "今天", "明天"),
            features = listOf(
                "自建日程：手动添加、编辑、删除自己的安排",
                "小岱排日程：选一天说一句，小岱整理安排，可一键加进日程或待办",
            )),
        AppService(AppRoute.EmptyRoom, "空闲教室", "查找自习空教室", ServiceCategory.STUDY, listOf("空教室", "自习", "教室"),
            features = listOf("三种数据源：此刻实况、课表 CDN、直查教务")),
        AppService(AppRoute.Lms(), "思源", "课程作业与资料", ServiceCategory.CLASS, listOf("思源学堂", "lms", "作业", "课件", "新思源", "思源学堂2.0", "lms-new"),
            features = listOf("课程公告与讨论区：按课程看公告、发帖回帖", "小岱思源待办：快截止的作业排在一起")),
        AppService(AppRoute.SchoolCourse, "课程查询", "全校开课查询", ServiceCategory.CLASS, listOf("开课", "选课", "查课")),
        AppService(AppRoute.Attendance, "考勤", "出勤流水与统计", ServiceCategory.CLASS, listOf("考勤", "考勤查询", "出勤", "迟到", "缺勤", "新考勤", "请假", "病假", "私事假", "销假")),
        AppService(AppRoute.Iclassface, "快速考勤流水", "课堂人脸考勤记录", ServiceCategory.CLASS, listOf("人脸考勤", "刷脸", "iclassface"), showOnHome = false, audience = AccountType.UNDERGRADUATE),

        AppService(AppRoute.JwappScore, "成绩", "学期成绩与绩点", ServiceCategory.CLASS, listOf("成绩查询", "分数", "gpa", "绩点", "报表", "成绩报表", "历年成绩", "未评教成绩")),
        AppService(AppRoute.Judge, "评教", "课程评教", ServiceCategory.CLASS, listOf("问卷", "打分", "本科评教", "研究生评教")),
        AppService(AppRoute.Jiaocai, "教材", "查课程教材、读全文", ServiceCategory.STUDY, listOf("课本", "教材中心", "全文", "电子书", "在线阅读")),
        // 已并进「教材」的全文库栏；首页不单列，全局搜「教材全文」仍能直达那一栏
        AppService(AppRoute.Jiaocai1, "教材全文", "教材全文库", ServiceCategory.STUDY, listOf("全文", "电子书", "在线阅读"), showOnHome = false),
        AppService(AppRoute.Library, "图书馆", "借阅与座位", ServiceCategory.STUDY, listOf("图书", "借书", "座位", "自习室"),
            features = listOf(
                "座位热力图：按区域看拥挤程度，按评分标出最好坐的空座",
                "收藏座位：长按座位收藏",
            )),
        AppService(AppRoute.Zyxf, "学辅资料", "历年卷与复习资料", ServiceCategory.STUDY, listOf("学辅", "仲英学辅", "历年卷", "真题", "复习资料", "课件", "笔记"),
            features = listOf("小岱找资料：说要找什么，小岱帮你挑")),
        AppService(AppRoute.DegreeProgress, "学业进度", "培养方案与毕业要求", ServiceCategory.CLASS, listOf("培养方案", "毕业进度", "毕业要求", "学分", "还差多少学分", "方案树", "转专业"), audience = AccountType.UNDERGRADUATE),
        AppService(AppRoute.Transcript, "成绩单", "电子成绩单", ServiceCategory.CLASS, listOf("成绩证明", "打印成绩"), audience = AccountType.UNDERGRADUATE),
        // #720：在读证明（中文/中英文）、学籍证明、学信网与四六级材料收进「证明材料」一页，不再各挂一行
        AppService(AppRoute.Certificates, "证明材料", "在读证明、学信网材料", ServiceCategory.CLASS,
            listOf("在读证明", "学籍证明", "在校证明", "学信网", "学籍在线验证报告", "学历备案表", "学历证明", "四六级成绩单", "办证明"),
            features = listOf(
                "学校开具：成绩单与在读证明（中文/中英文）走电子凭证平台，学籍证明在 dzpz 自助选择流程",
                "学信网：学籍在线验证报告、学历证书电子注册备案表、学信档案（外部站点，需单独注册登录）",
                "四六级电子成绩单：中国教育考试网的官方入口",
            )),
        AppService(AppRoute.StudentInfo, "个人档案", "学籍、老师与联系方式", ServiceCategory.CLASS,
            listOf("学籍", "学院", "书院", "专业", "班级", "辅导员", "班主任", "学工档案", "个人信息", "校园卡号")),
        AppService(AppRoute.Notification, "通知公告", "教务与学院通知", ServiceCategory.LIFE, listOf("通知", "公告", "教务"),
            features = listOf("小岱通知精选：从多个来源里挑出和你相关的", "按来源看：顶部来源条点一个只看这一个来源，右上角「更多」里管理通知来源、设通知规则")),
        AppService(AppRoute.Faculty, "教师主页", "教师与研究方向", ServiceCategory.STUDY, listOf("教师", "老师", "导师", "博导", "硕导", "研究方向", "teacher", "faculty")),

        AppService(AppRoute.CampusCard, "校园卡", "余额与今日消费", ServiceCategory.LIFE, listOf("一卡通", "余额"),
            features = listOf(
                "消费分析：全年流水、食堂分布、吃饭节奏",
                "干饭人账单：消费分析里按吃饭习惯出一张海报，可存图分享",
                "小岱今天吃啥：按课表和位置推荐去哪吃",
            )),
        AppService(AppRoute.PaymentCode, "付款码", "出示校园付款码", ServiceCategory.LIFE, listOf("付款", "扫码")),
        AppService(AppRoute.Coupon, "加餐券", "食堂加餐券", ServiceCategory.LIFE, listOf("加餐", "餐券", "食堂"), showOnHome = false),
        AppService(AppRoute.SchoolCalendar, "校历", "学期与考试安排", ServiceCategory.LIFE, listOf("学期", "周数")),
        AppService(AppRoute.Venue, "场馆预订", "预约羽毛球、网球等", ServiceCategory.LIFE, listOf("场馆", "空闲场馆", "羽毛", "网球场"),
            features = listOf("我的订单：查看、支付、取消订单", "验证码自动识别：预订时自动滑过滑块验证码")),
        AppService(AppRoute.Fitness, "校园体育", "体育课程、乐跑查询、体测预约与成绩", ServiceCategory.LIFE,
            listOf("体测", "体测查询", "体育", "体能", "体育课程", "选课", "乐跑", "跑步记录", "体测预约", "fitness"),
            features = listOf("Android：体育课程查询、选退课与收藏", "Android：乐跑成绩、历史记录与规则", "Android：实时乐跑（内嵌学校页面，直接开跑）", "Android：体测预约与取消", "体测成绩：各学年成绩与分项明细")),
        AppService(AppRoute.YellowPage, "校园黄页", "校内电话与机构", ServiceCategory.LIFE, listOf("黄页", "电话", "分机")),
        AppService(AppRoute.CampusBus, "校车查询", "班次、站点与余量", ServiceCategory.LIFE, listOf("校车", "班车", "通勤车", "创新港班车", "兴庆班车", "bus")),

        AppService(AppRoute.WebVpnConverter, "WebVPN", "非校园网访问转换", ServiceCategory.TOOL, listOf("vpn", "webvpn")),
        AppService(XJTU_LINKS, "网站导航", "xjtu-links 整理的西交常用网站", ServiceCategory.TOOL,
            listOf("官网", "原网站", "网址", "网站", "链接", "导航", "xjtu-links")),
        AppService(AppRoute.OfficialServices, "官方服务", "学校官方服务入口", ServiceCategory.TOOL,
            listOf("官方", "服务大厅", "一网通办", "官方服务", "学校服务", "superapp"),
            features = listOf(
                "服务宫格：学校服务大厅的分类与服务清单，点开即用",
                "登录态随行：内置浏览器带着统一认证的登录态打开，登录态有效时接入统一认证的服务不用再输密码",
                "校内服务：学校标为校内的服务，在校外自动经 WebVPN 打开",
            )),
        AppService(AppRoute.Agent, "小岱", "校园 AI 助手", ServiceCategory.TOOL, listOf("问小岱", "屁岱", "ai", "助手")),
        // #1056：独立功能页（不是设置里的一行）——两件并列的事：设为默认打开，以及自动识别剪贴板里的校园链接让小岱冒泡
        AppService(AppRoute.SchoolLinks, "校园链接", "默认打开，或识别剪贴板里的校园链接", ServiceCategory.TOOL,
            listOf(
                "学校链接", "默认打开", "默认打开学校链接", "默认打开校园链接", "学校域名", "域名接管",
                "打开支持的链接", "剪贴板", "剪贴板识别", "小岱冒泡", "school_links", "domain", "clipboard",
            ),
            features = listOf(
                "默认打开校园链接：查看系统是否已允许本应用打开 xjtu.edu.cn 的校园链接，一键跳到系统设置",
                "自动识别剪贴板：开启后进入或切回盒子时识别剪贴板里的校园链接（省了协议头的也认）；在主界面小岱冒泡，不在主界面或主界面开着半屏抽屉时底部弹出可点的消息条，都只显示域名，点了直接进内置浏览器；通过系统「默认打开」把链接交给盒子时不会再弹剪贴板提醒；默认关闭，不阻塞启动",
                "粘贴打开：粘贴或输入 xjtu.edu.cn 的网址，直接交给内置浏览器打开并带上登录态",
            )),
        AppService(AppRoute.Community, "社区", "提建议、报问题", ServiceCategory.TOOL, listOf("社区讨论", "讨论", "论坛", "交流", "建议", "github")),
        AppService(AppRoute.Feedback, "反馈中心", "报问题、提建议、看回复、参与投票", ServiceCategory.TOOL, listOf("反馈", "建议", "投票", "bug", "issue", "闪退"), showOnHome = false),

        AppService(AppRoute.Games, "小游戏", "合成方块与棋类", ServiceCategory.PLAY, listOf("游戏", "小游戏", "五子棋", "围棋", "象棋", "2048", "合成", "方块", "俄罗斯方块", "跳一跳", "摸鱼")),
        AppService(AppRoute.Match, "匹配交友", "课表匹配找同伴", ServiceCategory.PLAY, listOf("匹配", "交友", "契合", "一起自习", "共同空闲", "扫码匹配", "同楼", "偶遇", "同课", "课表匹配")),
        AppService(AppRoute.SsActivity, "活动报名", "智慧社区讲座与活动", ServiceCategory.PLAY,
            listOf("智慧社区", "活动", "讲座", "报名", "签到", "签退", "第二课堂", "课外学分", "集体活动", "集体活动证明", "活动证明"),
            features = listOf(
                "集体活动：一键找讲座、报告、分享会这类常能开集体活动证明的活动",
                "课外学分参考：活动的课程性质、素养能力与积分构成",
                "一键报名与取消：附件或团体报名跳网页", "现场签到签退：输入现场 6 位验证码", "我的报名：报名状态与审核结果", "小岱找活动：按主题查活动并帮你报名")),
        AppService(AppRoute.TermReport, "学期手账", "这学期、这一年的日子", ServiceCategory.PLAY,
            // 改名前叫「学期总结 / 年度总结」：老名字留在搜索词里，搜得到
            listOf("学期手账", "年度手账", "手账", "学期总结", "年度总结", "学期报告", "学期回顾", "年终总结", "年度报告", "总结", "回顾"),
            features = listOf(
                "全屏竖滑回顾：课程与早八、考勤与全勤、GPA 与分数段、待办完成率、校园卡支出与干饭、体测、小游戏、和小岱聊了多少、最常用的功能",
                "称号与学期之最：四十来个称号挑最贴切的一个，外加副标签、彩蛋和写给下学期的话，可截图分享",
                "生成与存档：学期所有周结束后才生成，只在本机计算；最近一学期每次打开按最新数据刷新，往期存档随时回顾")),

        AppService(AppRoute.DownloadManager(), "下载管理", "课件与回放下载", ServiceCategory.TOOL, listOf("下载", "已下载"), showOnHome = false),
        AppService(AppRoute.Settings, "设置", "外观、校园网与通知", ServiceCategory.TOOL, listOf("偏好", "主题"), showOnHome = false),
        AppService(AppRoute.Accounts, "账号管理", "管理校园账号", ServiceCategory.TOOL, listOf("切换账号", "多账号"), showOnHome = false),
        AppService(AppRoute.Tips, "小贴士", "冷门功能与常见问题", ServiceCategory.TOOL, listOf("tips", "技巧", "常见问题", "帮助", "新手", "彩蛋"), showOnHome = false),
    )

    /** Default long-press order. Dynamic launchers may override this with the user's selection. */
    val launcherDefaults: List<AppService> by lazy {
        listOf(AppRoute.PaymentCode, AppRoute.Agent, AppRoute.Schedule, AppRoute.CampusCard)
            .map { route -> all.single { it.route == route } }
    }

    val home: List<AppService> = all.filter { it.showOnHome }

    fun visibleFor(accountType: AccountType): List<AppService> =
        all.filter { it.audience == null || it.audience == accountType }

    fun homeFor(accountType: AccountType): List<AppService> =
        visibleFor(accountType).filter { it.showOnHome }
}
