package com.xjtu.toolbox.nav

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.jiaocai1.isLocalPdfSsno
import com.xjtu.toolbox.util.decodeUrlComponentOrNull
import com.xjtu.toolbox.util.encodeUrlComponent
import kotlinx.serialization.Serializable
import io.github.dzhz.ui.nav.PageRoute

/**
 * 应用里所有能去的地方，全应用唯一的一套路由。打开一律走 [com.xjtu.toolbox.main.AppRouter.open]。
 *
 * [id] 已写进用户数据（服务表、首页统计、深链、快捷方式、小组件、通知），**不能改**；
 * 外面来的字符串用 [appRouteOf] 解析。
 *
 * miuix-nav 要求：每个都 `@Serializable`（返回栈要存盘），且是 `data object/class`
 * （页面状态以 toString 为键）。属性都写成 getter，不占序列化字段。
 */
@Serializable
sealed interface AppRoute : PageRoute {
    override val id: String

    /** 进入前要先登录的站点。null = 无需登录可直达。 */
    val loginType: LoginType? get() = null

    /** 不用登录、但没网打开也没用的页面（纯网络功能）。 */
    val needsNetwork: Boolean get() = false

    /** 有本地缓存，断网或登录失败时仍可打开。 */
    val offlineCapable: Boolean get() = false

    /** 有不归任何账号的本地内容（导入的 PDF），没登录也能打开。 */
    val usableWithoutAccount: Boolean get() = false

    @Serializable data object Main : AppRoute { override val id get() = "main" }

    // ── 默认在底栏上的页：在底栏上时导航层转成「切到那个 tab」，用户从底栏移走后才压栈 ──

    @Serializable data object Schedule : AppRoute {
        override val id get() = "schedule"
        override val loginType get() = LoginType.JWXT
        override val offlineCapable get() = true
    }

    /** 屁岱，没网也能进。 */
    @Serializable data object Agent : AppRoute { override val id get() = "agent" }

    /** 仲英学辅资料站。 */
    @Serializable data object Zyxf : AppRoute { override val id get() = "zyxf" }

    // ── 覆盖层：付款码盖在当前页上面，不进返回栈 ──

    @Serializable data object PaymentCode : AppRoute {
        override val id get() = "payment_code"
        override val loginType get() = LoginType.CAMPUS_CARD
    }

    // ── 普通页面 ──

    @Serializable data object EmptyRoom : AppRoute {
        override val id get() = "empty_room"
        // 按数据源不同要登的站点不同，由页面自己登
        override val needsNetwork get() = true
    }
    @Serializable data object Notification : AppRoute {
        override val id get() = "notification"
        override val needsNetwork get() = true
    }
    @Serializable data object Attendance : AppRoute {
        override val id get() = "new_attendance"
        override val loginType get() = LoginType.ATTENDANCE
    }
    /** 本科生人脸签到。固定的校方学生页，不接受外部传入的网址。 */
    @Serializable data object FaceCheckIn : AppRoute {
        override val id get() = "face_check_in"
        override val loginType get() = LoginType.ATTENDANCE
    }
    @Serializable data object Judge : AppRoute {
        override val id get() = "judge"
        override val loginType get() = LoginType.QMS
    }
    /** 智慧社区活动报名（ss.xjtu.edu.cn）。 */
    @Serializable data object SsActivity : AppRoute {
        override val id get() = "ss_activity"
        override val loginType get() = LoginType.SS
    }
    /** 学期总结，只读本机缓存。 */
    @Serializable data object TermReport : AppRoute { override val id get() = "term_report" }
    @Serializable data object JwappScore : AppRoute {
        override val id get() = "jwapp_score"
        override val loginType get() = LoginType.JWAPP
        override val offlineCapable get() = true
    }
    @Serializable data object Library : AppRoute {
        override val id get() = "library"
        override val loginType get() = LoginType.LIBRARY
    }
    @Serializable data object CampusCard : AppRoute {
        override val id get() = "campus_card"
        override val loginType get() = LoginType.CAMPUS_CARD
    }
    @Serializable data object Coupon : AppRoute {
        override val id get() = "coupon"
        override val loginType get() = LoginType.COUPON
    }
    @Serializable data object Transcript : AppRoute {
        override val id get() = "transcript"
        override val loginType get() = LoginType.DZPZ
    }
    /** 证明材料聚合页：成绩单、在读证明、学信网材料等；dzpz 那几项各自行内带登录。 */
    @Serializable data object Certificates : AppRoute { override val id get() = "certificates" }
    /** 个人档案：hello 的身份与老师 + 学工档案分级展示（#857 从「我的」页移出）。 */
    @Serializable data object StudentInfo : AppRoute {
        override val id get() = "student_info"
        override val loginType get() = LoginType.SS
        // 有账号就先出页面：hello 那半不依赖学工登录
        override val offlineCapable get() = true
    }
    @Serializable data object Venue : AppRoute {
        override val id get() = "venue"
        override val loginType get() = LoginType.VENUE
    }
    @Serializable data class DownloadManager(val focusFileUri: String? = null) : AppRoute {
        override val id get() = "download_manager"
    }

    /** 思源学堂（2.0，lms-new）；课程及活动 ID 可用于从待办直达作业详情。 */
    @Serializable data class Lms(
        val courseId: Int? = null,
        val activityId: Int? = null,
        /** 公告详情：全校公告不带课程号，课程公告必须带。 */
        val bulletinId: Int? = null,
        val messages: Boolean = false,
    ) : AppRoute {
        override val id get() = lmsRouteId(this)
        override val loginType get() = LoginType.LMS
    }
    @Serializable data object Jiaocai : AppRoute {
        override val id get() = "jiaocai"
        override val loginType get() = LoginType.JIAOCAI
        /** 书架里导入的 PDF 不靠教材中心会话。 */
        override val offlineCapable get() = true
        override val usableWithoutAccount get() = true
    }

    /** 教材全文库（jiaocai1.lib），借教材中心的会话。 */
    @Serializable data object Jiaocai1 : AppRoute {
        override val id get() = "jiaocai1"
        override val loginType get() = LoginType.JIAOCAI
        override val offlineCapable get() = true
        override val usableWithoutAccount get() = true
    }
    @Serializable data class Jiaocai1Reader(val ssno: String, val title: String = "") : AppRoute {
        override val id get() = "jiaocai1_reader/$ssno?title=${encode(title)}"
        override val loginType get() = if (isLocalPdfSsno(ssno)) null else LoginType.JIAOCAI
    }
    @Serializable data object SchoolCourse : AppRoute {
        override val id get() = "school_course"
        override val loginType get() = LoginType.JWXT
    }
    @Serializable data object SchoolCalendar : AppRoute { override val id get() = "school_calendar" }
    @Serializable data object YellowPage : AppRoute {
        override val id get() = "yellow_page"
        override val needsNetwork get() = true
    }
    @Serializable data object DegreeProgress : AppRoute {
        override val id get() = "degree_progress"
        // 页面自己登教务和移动教务
        override val needsNetwork get() = true
    }
    /** 校园地图。[place] 是要看的地点：楼名或教室号（主楼A-403），空着看整个校区。 */
    @Serializable data class CampusMap(val place: String = "") : AppRoute {
        override val id get() = if (place.isBlank()) "campus_map" else "campus_map?place=${encode(place)}"
    }
    @Serializable data object CampusBus : AppRoute {
        override val id get() = "campus_bus"
        override val needsNetwork get() = true
    }
    @Serializable data object Fitness : AppRoute {
        override val id get() = "fitness"
        override val loginType get() = LoginType.FITNESS
    }
    @Serializable data object Iclassface : AppRoute {
        override val id get() = "iclassface"
        override val loginType get() = LoginType.ICLASSFACE
    }
    /**
     * [then] 非空时，[url] 先加载完并走完登录，再自动跳到 [then]（支付页要先过一遍登录）。
     *
     * [external]：由系统「默认打开」、「校园链接」页粘贴或剪贴板气泡交进来的校园网址（#1056）。这类入口只做一件事——
     * 直接交给 WebView 加载，不先等电子凭证平台的登录门禁（dzpz 的网页自己会走统一认证）；登录态照常按
     * 学校域名白名单注入。应用内自己的入口（证明材料里的 dzpz 项等）保持 `false`，行为不变。
     */
    @Serializable data class Browser(
        val url: String = "",
        val then: String = "",
        val external: Boolean = false,
    ) : AppRoute {
        override val id get() = "browser?url=${encode(url)}" + (if (then.isEmpty()) "" else "&then=${encode(then)}") +
            (if (external) "&external=1" else "")
        override val loginType get() = LoginType.DZPZ.takeIf { !external && url.startsWith("https://dzpz.xjtu.edu.cn/") }
    }
    /**
     * 插件自己的一级公开页（`page` 空串 = 清单里的第一页）。
     *
     * 和普通页面一样进返回栈、能深链；以后 dex 插件的主页可以挂到首页宫格或底栏，
     * web 插件则固定把它的网页当作唯一公开页。
     */
    @Serializable data class Plugin(val pluginId: String, val page: String = "") : AppRoute {
        override val id get() = "plugin/${encode(pluginId)}" + if (page.isEmpty()) "" else "/${encode(page)}"
    }
    /**
     * 插件管理列表。
     *
     * 和 [PluginDetail] 是两个不同的路由类型——miuix-nav 按类型复用 entry，
     * 同一个类里用参数区分列表/详情会让两条路由撞在一起（点第二个插件时显示的还是第一个）。
     */
    @Serializable data object Plugins : AppRoute { override val id get() = "plugins" }

    /** web 插件打开的那一页（内置浏览器 + 可选的 WebVPN）。 */
    @Serializable data class PluginWeb(val pluginId: String) : AppRoute {
        override val id get() = "plugin-web/${encode(pluginId)}"
    }

    /** 某个插件的工具列表（二级页）。 */
    @Serializable data class PluginTools(val pluginId: String) : AppRoute {
        override val id get() = "plugin-tools/${encode(pluginId)}"
    }

    /** 某个插件的详情页。 */
    @Serializable data class PluginDetail(val pluginId: String) : AppRoute {
        override val id get() = "plugin-detail/${encode(pluginId)}"
    }
    @Serializable data object Settings : AppRoute { override val id get() = "settings" }
    /** 小贴士与常见问题（`com.xjtu.toolbox.tips.Tips` 全集）。 */
    @Serializable data object Tips : AppRoute { override val id get() = "tips" }
    /** 消息收纳：待办与消息。 */
    @Serializable data object Inbox : AppRoute { override val id get() = "inbox" }

    /**
     * 扫一扫（电脑端登录二维码 / 图书馆座位码）。Android 顶栏圆钮的落点；
     * ROM 支持金标联盟一镜到底时由独立 Activity 宿主承载，其它端没有这一屏。
     */
    @Serializable data object QrScan : AppRoute { override val id get() = "qr_scan" }
    @Serializable data object Community : AppRoute { override val id get() = "community" }
    @Serializable data object Feedback : AppRoute { override val id get() = "feedback" }
    /** 直达社区里的某一帖（首页卡片、链接）；返回时直接退出社区。 */
    @Serializable data class CommunityPost(val number: Int) : AppRoute { override val id get() = "community/$number" }

    /**
     * 站内公告详情。内容随路由带上（公告本身很短），所以进程被杀、深链进来都能恢复；
     * 首页公告条「查看详情」在 ROM 支持金标联盟一镜到底时走独立 Activity，不支持时压这条路由。
     */
    @Serializable data class NoticeDetail(
        val noticeId: String,
        val level: String = "info",
        val title: String = "",
        val body: String = "",
        val url: String = "",
    ) : AppRoute {
        override val id: String
            get() = buildString {
                append("notice_detail/").append(encode(noticeId))
                append("?level=").append(encode(level))
                append("&title=").append(encode(title))
                if (body.isNotEmpty()) append("&body=").append(encode(body))
                if (url.isNotEmpty()) append("&url=").append(encode(url))
            }

        companion object {
            /** 首页/通知里的公告 → 详情路由。 */
            fun of(bulletin: Bulletin): NoticeDetail = NoticeDetail(
                noticeId = bulletin.id,
                level = bulletin.level.name.lowercase(),
                title = bulletin.title,
                body = bulletin.body,
                url = bulletin.url.orEmpty(),
            )
        }
    }

    /** 教师主页检索，公开站点。 */
    @Serializable data object Faculty : AppRoute { override val id get() = "faculty" }
    @Serializable data object Accounts : AppRoute { override val id get() = "accounts" }
    @Serializable data object WebVpnConverter : AppRoute { override val id get() = "webvpn_converter" }

    /**
     * 官方服务：学校官方服务入口的宫格页（`:app` 安卓专属）。
     *
     * 点服务走 [Browser]：内置浏览器把共享的统一认证 TGC 注进 WebView，登录态有效时接入
     * 统一认证的服务免密进入；进页时先把统一认证的登录态补新，补不上时需在网页里登录。
     *
     * [find] 是要找的服务：名字正好对上就直接打开，对不上当搜索词；空着看整个目录。
     */
    @Serializable data class OfficialServices(val find: String = "") : AppRoute {
        override val id get() = if (find.isBlank()) "official_services" else "official_services?find=${encode(find)}"
        // 同 6.3.0「移动交大」：清单走一网通办 portal-api，进门前由导航根部先登好一网通办
        override val loginType get() = LoginType.YWTB
    }

    /**
     * 校园链接（#1056，`:app` 安卓专属）：把 xjtu.edu.cn 的网址交给内置浏览器打开。不是设置页里的一行，
     * 是一个独立功能页：最上面是输入框（粘贴链接直接开），下面两张并列的卡：「默认打开校园链接」引导用户把本应用设为
     * 校园链接的默认打开方式（讲清系统「打开支持的链接」怎么开、各厂商入口差异和域名被其他应用占用时怎么办）；
     * 「自动识别剪贴板」让进入或切回盒子时看一眼剪贴板，有校园链接就在主页让小岱冒泡、不在主页时底部弹消息条
     * （都只显示域名，点了直接进内置浏览器；默认关闭、不阻塞启动）。
     *
     * 路由 id 仍是 `school_links`：它已写进用户的服务表与首页统计，改显示名不能改 id。
     */
    @Serializable data object SchoolLinks : AppRoute { override val id get() = "school_links" }

    // ── 小游戏：各游戏单独一条路由，全局搜索能直达 ──
    @Serializable data object Games : AppRoute { override val id get() = "games" }
    @Serializable data object Game2048 : AppRoute { override val id get() = "game_2048" }
    @Serializable data object GameMerge : AppRoute { override val id get() = "game_merge" }
    @Serializable data object GameBlocks : AppRoute { override val id get() = "game_blocks" }
    @Serializable data object GameHop : AppRoute { override val id get() = "game_hop" }
    @Serializable data object GameGomoku : AppRoute { override val id get() = "game_gomoku" }
    @Serializable data object GameGo : AppRoute { override val id get() = "game_go" }
    @Serializable data object GameXiangqi : AppRoute { override val id get() = "game_xiangqi" }

    /** 匹配交友，只读本地缓存。ID 是历史遗留的服务表键，不能改。 */
    @Serializable data object Match : AppRoute { override val id get() = "schedule_match" }
}

/** 不带参数的路由：字符串和对象一一对应。 */
private val simpleRoutes: Map<String, AppRoute> = listOf(
    AppRoute.Main, AppRoute.Schedule, AppRoute.Agent, AppRoute.Zyxf, AppRoute.PaymentCode,
    AppRoute.EmptyRoom, AppRoute.Notification, AppRoute.Attendance, AppRoute.FaceCheckIn, AppRoute.Judge, AppRoute.SsActivity, AppRoute.TermReport,
    AppRoute.JwappScore, AppRoute.Library, AppRoute.CampusCard, AppRoute.Coupon,
    AppRoute.Transcript, AppRoute.Certificates, AppRoute.StudentInfo, AppRoute.Venue, AppRoute.DownloadManager(),
    AppRoute.Jiaocai, AppRoute.Jiaocai1, AppRoute.SchoolCourse, AppRoute.SchoolCalendar,
    AppRoute.YellowPage, AppRoute.CampusBus, AppRoute.DegreeProgress, AppRoute.Fitness, AppRoute.Iclassface, AppRoute.Settings, AppRoute.Inbox, AppRoute.QrScan,
    AppRoute.Feedback, AppRoute.Community, AppRoute.Faculty, AppRoute.Accounts,
    AppRoute.WebVpnConverter, AppRoute.OfficialServices(), AppRoute.SchoolLinks, AppRoute.Games, AppRoute.Game2048, AppRoute.GameMerge,
    AppRoute.GameBlocks, AppRoute.GameHop, AppRoute.GameGomoku, AppRoute.GameGo, AppRoute.GameXiangqi, AppRoute.Match,
    AppRoute.Tips, AppRoute.Plugins,
).associateBy { it.id }

/**
 * 把 [AppRoute.id] 解析回路由；认不出返回 null（可能是旧版本存下的快捷方式），调用方别闪退。
 * 带参数的：`lms?courseId=`、`browser?url=&then=`、`campus_map?place=`、`official_services?find=`、`jiaocai1_reader/<ssno>?title=`，参数 URL 编码。
 */
fun appRouteOf(id: String): AppRoute? {
    simpleRoutes[id]?.let { return it }
    val path = id.substringBefore('?')
    val query = id.substringAfter('?', missingDelimiterValue = "")
    fun param(name: String): String? = query.split('&')
        .firstOrNull { it.substringBefore('=') == name }
        ?.substringAfter('=', missingDelimiterValue = "")
        ?.let { raw -> decodeUrlComponentOrNull(raw) ?: raw }
    return when {
        // `lms_new` 是并存期「新思源」的 id：旧快捷方式、通知、待办里存着的照样打开思源学堂
        path == "lms" || path == "lms_new" -> {
            val rawCourse = param("courseId")
            val courseId = rawCourse?.toIntOrNull()?.takeIf { it > 0 }
            val bulletin = param("bulletinId")
            when {
                param("messages") == "1" -> AppRoute.Lms(messages = true)
                bulletin != null -> {
                    val id = bulletin.toIntOrNull()?.takeIf { it > 0 }
                    // 非法课程号不能降级成同编号的全校公告。
                    if (id == null || (rawCourse != null && courseId == null)) AppRoute.Lms(messages = true)
                    else AppRoute.Lms(courseId, bulletinId = id)
                }
                else -> {
                    // 学堂把测试映射成负活动号，保留符号才能命中课程的测试条目。
                    val activityId = param("activityId")?.toIntOrNull()?.takeIf {
                        it > 0 || (courseId != null && it in -Int.MAX_VALUE..-1)
                    }
                    AppRoute.Lms(courseId, activityId)
                }
            }
        }
        path == "browser" -> AppRoute.Browser(param("url").orEmpty(), param("then").orEmpty(), external = param("external") == "1")
        path == "official_services" -> AppRoute.OfficialServices(param("find").orEmpty())
        path == "campus_map" -> AppRoute.CampusMap(param("place").orEmpty())
        path.startsWith("plugin-web/") -> path.removePrefix("plugin-web/")
            .takeIf { it.isNotBlank() }
            ?.let(AppRoute::PluginWeb)
        path.startsWith("plugin-tools/") -> path.removePrefix("plugin-tools/")
            .takeIf { it.isNotBlank() }
            ?.let(AppRoute::PluginTools)
        path.startsWith("plugin-detail/") -> path.removePrefix("plugin-detail/")
            .takeIf { it.isNotBlank() }
            ?.let(AppRoute::PluginDetail)
        path.startsWith("plugin/") -> {
            val rest = path.removePrefix("plugin/")
            val id = rest.substringBefore('/')
            if (id.isBlank()) null else AppRoute.Plugin(id, rest.substringAfter('/', ""))
        }
        path.startsWith("community/") -> path.removePrefix("community/").toIntOrNull()?.takeIf { it > 0 }?.let(AppRoute::CommunityPost)
        path.startsWith("notice_detail/") -> {
            val noticeId = path.removePrefix("notice_detail/")
            if (noticeId.isBlank()) {
                null
            } else {
                AppRoute.NoticeDetail(
                    noticeId = noticeId,
                    level = param("level").orEmpty().ifEmpty { "info" },
                    title = param("title").orEmpty(),
                    body = param("body").orEmpty(),
                    url = param("url").orEmpty(),
                )
            }
        }
        path.startsWith("jiaocai1_reader/") -> {
            val ssno = path.removePrefix("jiaocai1_reader/")
            if (ssno.isBlank()) null else AppRoute.Jiaocai1Reader(ssno, param("title").orEmpty())
        }
        else -> null
    }
}

/** 学校系统维护中的页面 → 显示名。命中时入口直接提示，不登录也不跳转（免得批量 401）。 */
val maintenanceRoutes: Map<AppRoute, String> = mapOf()

private fun encode(value: String): String = encodeUrlComponent(value)

/** 新旧思源同一种 id：`lms?courseId=&activityId=`，只换前缀。 */
private fun lmsRouteId(route: AppRoute.Lms): String {
    val query = listOfNotNull(
        route.courseId?.let { "courseId=$it" },
        route.activityId?.let { "activityId=$it" },
        route.bulletinId?.let { "bulletinId=$it" },
        if (route.messages) "messages=1" else null,
    )
    return if (query.isEmpty()) "lms" else query.joinToString("&", prefix = "lms?")
}
