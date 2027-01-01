package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.navigation.l10n.NavigationStrings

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
enum class ServiceCategory {
    LIFE,
    CLASS,
    STUDY,
    TOOL,

    /**
     * 单独一类而不是塞进 [TOOL]：「工具与助手」装游戏语义不搭，
     * 而底栏已经是 5 个 tab（miuix 的上限就是 5），加不了 tab，
     * 所以走首页分类卡这一层。
     */
    PLAY;

    val title: String
        get() = when (this) {
            LIFE -> NavigationStrings.current.categoryLifeTitle
            CLASS -> NavigationStrings.current.categoryClassTitle
            STUDY -> NavigationStrings.current.categoryStudyTitle
            TOOL -> NavigationStrings.current.categoryToolTitle
            PLAY -> NavigationStrings.current.categoryPlayTitle
        }

    val subtitle: String
        get() = when (this) {
            LIFE -> NavigationStrings.current.categoryLifeSubtitle
            CLASS -> NavigationStrings.current.categoryClassSubtitle
            STUDY -> NavigationStrings.current.categoryStudySubtitle
            TOOL -> NavigationStrings.current.categoryToolSubtitle
            PLAY -> NavigationStrings.current.categoryPlaySubtitle
        }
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

    val all: List<AppService>
        get() = allFor(AppLocale.current)

    fun allFor(language: ResolvedLanguage): List<AppService> {
        val s = NavigationStrings.of(language)
        return listOf(
                AppService(AppRoute.Schedule, s.appServiceScheduleTitle, s.appServiceScheduleSubtitle, ServiceCategory.CLASS, listOf("课表", "课程", "schedule", "今天", "明天"), // l10n-ignore
                    features = listOf(s.appServiceScheduleFeature0, s.appServiceScheduleFeature1)),
                AppService(AppRoute.EmptyRoom, s.appServiceEmptyRoomTitle, s.appServiceEmptyRoomSubtitle, ServiceCategory.STUDY, listOf("空教室", "自习", "教室"), // l10n-ignore
                    features = listOf(s.appServiceEmptyRoomFeature0)),
                AppService(AppRoute.Lms(), s.appServiceLmsTitle, s.appServiceLmsSubtitle, ServiceCategory.CLASS, listOf("思源学堂", "lms", "作业", "课件", "新思源", "思源学堂2.0", "lms-new", "录播"), // l10n-ignore
                    features = listOf(s.appServiceLmsFeature0, s.appServiceLmsFeature1)),
                AppService(AppRoute.SchoolCourse, s.appServiceSchoolCourseTitle, s.appServiceSchoolCourseSubtitle, ServiceCategory.CLASS, listOf("开课", "选课", "查课")), // l10n-ignore
                AppService(AppRoute.Attendance, s.appServiceAttendanceTitle, s.appServiceAttendanceSubtitle, ServiceCategory.CLASS, listOf("考勤", "考勤查询", "出勤", "迟到", "缺勤", "新考勤", "请假", "病假", "私事假", "销假")), // l10n-ignore
                AppService(AppRoute.Iclassface, s.appServiceIclassfaceTitle, s.appServiceIclassfaceSubtitle, ServiceCategory.CLASS, listOf("人脸考勤", "刷脸", "iclassface"), showOnHome = false, audience = AccountType.UNDERGRADUATE), // l10n-ignore

                AppService(AppRoute.JwappScore, s.appServiceJwappScoreTitle, s.appServiceJwappScoreSubtitle, ServiceCategory.CLASS, listOf("成绩查询", "分数", "gpa", "绩点", "报表", "成绩报表", "历年成绩", "未评教成绩")), // l10n-ignore
                AppService(AppRoute.Judge, s.appServiceJudgeTitle, s.appServiceJudgeSubtitle, ServiceCategory.CLASS, listOf("问卷", "打分", "本科评教", "研究生评教")), // l10n-ignore
                AppService(AppRoute.Jiaocai, s.appServiceJiaocaiTitle, s.appServiceJiaocaiSubtitle, ServiceCategory.STUDY, listOf("课本", "教材中心", "全文", "电子书", "在线阅读")), // l10n-ignore
                // 已并进「教材」的全文库栏；首页不单列，全局搜「教材全文」仍能直达那一栏
                AppService(AppRoute.Jiaocai1, s.appServiceJiaocai1Title, s.appServiceJiaocai1Subtitle, ServiceCategory.STUDY, listOf("全文", "电子书", "在线阅读"), showOnHome = false), // l10n-ignore
                AppService(AppRoute.Library, s.appServiceLibraryTitle, s.appServiceLibrarySubtitle, ServiceCategory.STUDY, listOf("图书", "借书", "座位", "自习室"), // l10n-ignore
                    features = listOf(s.appServiceLibraryFeature0, s.appServiceLibraryFeature1)),
                AppService(AppRoute.Zyxf, s.appServiceZyxfTitle, s.appServiceZyxfSubtitle, ServiceCategory.STUDY, listOf("学辅", "仲英学辅", "历年卷", "真题", "复习资料", "课件", "笔记"), // l10n-ignore
                    features = listOf(s.appServiceZyxfFeature0)),
                AppService(AppRoute.DegreeProgress, s.appServiceDegreeProgressTitle, s.appServiceDegreeProgressSubtitle, ServiceCategory.CLASS, listOf("培养方案", "毕业进度", "毕业要求", "学分", "还差多少学分", "方案树", "转专业"), audience = AccountType.UNDERGRADUATE), // l10n-ignore
                AppService(AppRoute.Transcript, s.appServiceTranscriptTitle, s.appServiceTranscriptSubtitle, ServiceCategory.CLASS, listOf("成绩证明", "打印成绩"), audience = AccountType.UNDERGRADUATE), // l10n-ignore
                // #720：在读证明（中文/中英文）、学籍证明、学信网与四六级材料收进「证明材料」一页，不再各挂一行
                AppService(AppRoute.Certificates, s.appServiceCertificatesTitle, s.appServiceCertificatesSubtitle, ServiceCategory.CLASS,
                    listOf("在读证明", "学籍证明", "在校证明", "学信网", "学籍在线验证报告", "学历备案表", "学历证明", "四六级成绩单", "办证明"), // l10n-ignore
                    features = listOf(s.appServiceCertificatesFeature0, s.appServiceCertificatesFeature1, s.appServiceCertificatesFeature2)),
                AppService(AppRoute.StudentInfo, s.appServiceStudentInfoTitle, s.appServiceStudentInfoSubtitle, ServiceCategory.CLASS,
                    listOf("学籍", "学院", "书院", "专业", "班级", "辅导员", "班主任", "学工档案", "个人信息", "校园卡号")), // l10n-ignore
                AppService(AppRoute.Notification, s.appServiceNotificationTitle, s.appServiceNotificationSubtitle, ServiceCategory.LIFE, listOf("通知", "公告", "教务"), // l10n-ignore
                    features = listOf(s.appServiceNotificationFeature0, s.appServiceNotificationFeature1)),
                AppService(AppRoute.Faculty, s.appServiceFacultyTitle, s.appServiceFacultySubtitle, ServiceCategory.STUDY, listOf("教师", "老师", "导师", "博导", "硕导", "研究方向", "teacher", "faculty")), // l10n-ignore

                AppService(AppRoute.CampusCard, s.appServiceCampusCardTitle, s.appServiceCampusCardSubtitle, ServiceCategory.LIFE, listOf("一卡通", "余额"), // l10n-ignore
                    features = listOf(s.appServiceCampusCardFeature0, s.appServiceCampusCardFeature1, s.appServiceCampusCardFeature2)),
                AppService(AppRoute.PaymentCode, s.appServicePaymentCodeTitle, s.appServicePaymentCodeSubtitle, ServiceCategory.LIFE, listOf("付款", "扫码")), // l10n-ignore
                AppService(AppRoute.Coupon, s.appServiceCouponTitle, s.appServiceCouponSubtitle, ServiceCategory.LIFE, listOf("加餐", "餐券", "食堂"), showOnHome = false), // l10n-ignore
                AppService(AppRoute.SchoolCalendar, s.appServiceSchoolCalendarTitle, s.appServiceSchoolCalendarSubtitle, ServiceCategory.LIFE, listOf("学期", "周数")), // l10n-ignore
                AppService(AppRoute.Venue, s.appServiceVenueTitle, s.appServiceVenueSubtitle, ServiceCategory.LIFE, listOf("场馆", "空闲场馆", "羽毛", "网球场"), // l10n-ignore
                    features = listOf(s.appServiceVenueFeature0, s.appServiceVenueFeature1)),
                AppService(AppRoute.Fitness, s.appServiceFitnessTitle, s.appServiceFitnessSubtitle, ServiceCategory.LIFE,
                    listOf("体测", "体测查询", "体育", "体能", "体育课程", "选课", "乐跑", "跑步记录", "体测预约", "fitness"), // l10n-ignore
                    features = listOf(s.appServiceFitnessFeature0, s.appServiceFitnessFeature1, s.appServiceFitnessFeature2, s.appServiceFitnessFeature3, s.appServiceFitnessFeature4)),
                AppService(AppRoute.YellowPage, s.appServiceYellowPageTitle, s.appServiceYellowPageSubtitle, ServiceCategory.LIFE, listOf("黄页", "电话", "分机")), // l10n-ignore
                AppService(AppRoute.CampusMap(), s.appServiceCampusMapTitle, s.appServiceCampusMapSubtitle, ServiceCategory.LIFE,
                    listOf("地图", "导航", "路线", "定位", "教学楼", "在哪", "怎么走", "map"), // l10n-ignore
                    features = listOf(s.appServiceCampusMapFeature0, s.appServiceCampusMapFeature1)),
                AppService(AppRoute.CampusBus, s.appServiceCampusBusTitle, s.appServiceCampusBusSubtitle, ServiceCategory.LIFE, listOf("校车", "班车", "通勤车", "创新港班车", "兴庆班车", "bus")), // l10n-ignore

                AppService(AppRoute.WebVpnConverter, s.appServiceWebVpnConverterTitle, s.appServiceWebVpnConverterSubtitle, ServiceCategory.TOOL, listOf("vpn", "webvpn")),
                AppService(XJTU_LINKS, s.appServiceXjtuLinksTitle, s.appServiceXjtuLinksSubtitle, ServiceCategory.TOOL,
                    listOf("官网", "原网站", "网址", "网站", "链接", "导航", "xjtu-links")), // l10n-ignore
                AppService(AppRoute.OfficialServices(), s.appServiceOfficialServicesTitle, s.appServiceOfficialServicesSubtitle, ServiceCategory.TOOL,
                    listOf("官方", "服务大厅", "一网通办", "官方服务", "学校服务", "superapp"), // l10n-ignore
                    features = listOf(s.appServiceOfficialServicesFeature0, s.appServiceOfficialServicesFeature1, s.appServiceOfficialServicesFeature2)),
                AppService(AppRoute.Agent, s.appServiceAgentTitle, s.appServiceAgentSubtitle, ServiceCategory.TOOL, listOf("问小岱", "屁岱", "ai", "助手")), // l10n-ignore
                // #1056：独立功能页（不是设置里的一行）——两件并列的事：设为默认打开，以及自动识别剪贴板里的校园链接让小岱冒泡
                AppService(AppRoute.SchoolLinks, s.appServiceSchoolLinksTitle, s.appServiceSchoolLinksSubtitle, ServiceCategory.TOOL,
                    listOf(
                        "学校链接", "默认打开", "默认打开学校链接", "默认打开校园链接", "学校域名", "域名接管", // l10n-ignore
                        "打开支持的链接", "剪贴板", "剪贴板识别", "小岱冒泡", "school_links", "domain", "clipboard", // l10n-ignore
                    ),
                    features = listOf(s.appServiceSchoolLinksFeature0, s.appServiceSchoolLinksFeature1, s.appServiceSchoolLinksFeature2)),
                AppService(AppRoute.Community, s.appServiceCommunityTitle, s.appServiceCommunitySubtitle, ServiceCategory.TOOL, listOf("社区讨论", "讨论", "论坛", "交流", "建议", "github")), // l10n-ignore
                AppService(AppRoute.Feedback, s.appServiceFeedbackTitle, s.appServiceFeedbackSubtitle, ServiceCategory.TOOL, listOf("反馈", "建议", "投票", "bug", "issue", "闪退"), showOnHome = false), // l10n-ignore

                AppService(AppRoute.Games, s.appServiceGamesTitle, s.appServiceGamesSubtitle, ServiceCategory.PLAY, listOf("游戏", "小游戏", "五子棋", "围棋", "象棋", "2048", "合成", "方块", "俄罗斯方块", "跳一跳", "摸鱼")), // l10n-ignore
                AppService(AppRoute.Match, s.appServiceMatchTitle, s.appServiceMatchSubtitle, ServiceCategory.PLAY, listOf("匹配", "交友", "契合", "一起自习", "共同空闲", "扫码匹配", "同楼", "偶遇", "同课", "课表匹配")), // l10n-ignore
                AppService(AppRoute.SsActivity, s.appServiceSsActivityTitle, s.appServiceSsActivitySubtitle, ServiceCategory.PLAY,
                    listOf("智慧社区", "活动", "讲座", "报名", "签到", "签退", "第二课堂", "课外学分", "集体活动", "集体活动证明", "活动证明"), // l10n-ignore
                    features = listOf(s.appServiceSsActivityFeature0, s.appServiceSsActivityFeature1, s.appServiceSsActivityFeature2, s.appServiceSsActivityFeature3, s.appServiceSsActivityFeature4, s.appServiceSsActivityFeature5)),
                AppService(AppRoute.TermReport, s.appServiceTermReportTitle, s.appServiceTermReportSubtitle, ServiceCategory.PLAY,
                    // 改名前叫「学期总结 / 年度总结」：老名字留在搜索词里，搜得到
                    listOf("学期手账", "年度手账", "手账", "学期总结", "年度总结", "学期报告", "学期回顾", "年终总结", "年度报告", "总结", "回顾"), // l10n-ignore
                    features = listOf(s.appServiceTermReportFeature0, s.appServiceTermReportFeature1, s.appServiceTermReportFeature2)),

                AppService(AppRoute.DownloadManager(), s.appServiceDownloadManagerTitle, s.appServiceDownloadManagerSubtitle, ServiceCategory.TOOL, listOf("下载", "已下载"), showOnHome = false), // l10n-ignore
                AppService(AppRoute.Settings, s.appServiceSettingsTitle, s.appServiceSettingsSubtitle, ServiceCategory.TOOL, listOf("偏好", "主题", "深色模式", "底栏", "语言"), showOnHome = false), // l10n-ignore
                AppService(AppRoute.Accounts, s.appServiceAccountsTitle, s.appServiceAccountsSubtitle, ServiceCategory.TOOL, listOf("切换账号", "多账号"), showOnHome = false), // l10n-ignore
                AppService(AppRoute.Tips, s.appServiceTipsTitle, s.appServiceTipsSubtitle, ServiceCategory.TOOL, listOf("tips", "技巧", "常见问题", "帮助", "新手", "彩蛋"), showOnHome = false), // l10n-ignore
            )
        }

    /** 默认长按快捷方式顺序；动态启动器可按用户选择覆盖。 */
    val launcherDefaults: List<AppService>
        get() {
            val currentAll = all
            return listOf(AppRoute.PaymentCode, AppRoute.Agent, AppRoute.Schedule, AppRoute.CampusCard)
                .map { route -> currentAll.single { it.route == route } }
        }

    val home: List<AppService>
        get() = all.filter { it.showOnHome }

    fun visibleFor(accountType: AccountType): List<AppService> =
        all.filter { it.audience == null || it.audience == accountType }

    fun homeFor(accountType: AccountType): List<AppService> =
        visibleFor(accountType).filter { it.showOnHome }
}
