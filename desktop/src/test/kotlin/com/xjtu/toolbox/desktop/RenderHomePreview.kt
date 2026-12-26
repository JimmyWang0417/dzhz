package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.skin.readTheme
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinLevel
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.home.HomeTile
import com.xjtu.toolbox.home.HomeLayoutStore
import com.xjtu.toolbox.home.HomeLayout
import com.xjtu.toolbox.home.HomeGroup
import com.xjtu.toolbox.home.HomeChannelBadge
import com.xjtu.toolbox.home.HomeHero
import com.xjtu.toolbox.home.HomeLine
import com.xjtu.toolbox.home.HomeExam
import com.xjtu.toolbox.home.HomeInboxSummary
import com.xjtu.toolbox.home.HomeSubsystem
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.todayOnCampus
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.shell.*
import com.xjtu.toolbox.ui.LocalIsWideLayout
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Icon

/** Offline previews of the real shared home screen; values below are demonstration fixtures. */
@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    val output = File(args.firstOrNull() ?: "build/home-preview").apply { mkdirs() }
    System.setProperty("xjtu.toolbox.keyValueRoot", File(output, "preferences").absolutePath)
    var opened: AppRoute? = null
    val fixture = object : HomeHost {
        override val honoredCards = HomeCard.entries.toSet()
        override val audience = AccountType.UNDERGRADUATE
        override val greetingName = ""
        override val dateLabel = "10月21日 · 周三"
        override val weekNumber = 8
        override val nextUp = HomeNextUp(
            icon = HomeIcons.of(AppRoute.Schedule), title = "大学物理", timeLabel = "14:00",
            timeCaption = "至 15:50", eta = "32 分钟后", detail = "中二 · 1201", route = AppRoute.Schedule,
        )
        override val glances = listOf(
            HomeGlanceItem(HomeIcons.of(AppRoute.CampusCard), "校园卡", "128.60", number = 128.6,
                caption = "今日消费 ¥18.50", route = AppRoute.CampusCard),
            HomeGlanceItem(HomeIcons.of(AppRoute.Schedule), "还有 5 天", "高等数学 · 期中考试",
                route = AppRoute.Schedule),
        )
        override val stats = mapOf(
            AppRoute.Schedule.id to HomeStat("今天 3 门课"),
            AppRoute.SchoolCalendar.id to HomeStat("第 8 教学周"),
            AppRoute.JwappScore.id to HomeStat("GPA 3.82", "已修 86 学分"),
            AppRoute.Library.id to HomeStat("已预约 · 14:00"),
            AppRoute.Lms().id to HomeStat("第6章作业", "数学物理方法 · 周日 23:59 截止"),
            AppRoute.Notification.id to HomeStat("3 条新通知"),
            AppRoute.Attendance.id to HomeStat("本周出勤正常"),
        )
        override fun onRoute(route: AppRoute) { opened = route }
    }
    fun find(root: SemanticsNode, predicate: (SemanticsNode) -> Boolean): SemanticsNode? =
        if (predicate(root)) root else root.children.firstNotNullOfOrNull { find(it, predicate) }
    val tabs = ShellTabs(listOf(
        ShellTab("HOME", "首页", Icons.Default.Home, ShellTarget.App(AppRoute.Main)),
        ShellTab("COURSES", "日程", Icons.Default.CalendarMonth, ShellTarget.App(AppRoute.Schedule)),
        ShellTab("PIDAI", "屁岱", Icons.Default.SmartToy, ShellTarget.App(AppRoute.Agent)),
        ShellTab("TOOLS", "学辅", Icons.AutoMirrored.Filled.MenuBook, ShellTarget.Custom("zyxf")),
        ShellTab("PROFILE", "我的", Icons.Default.Person, ShellTarget.Custom("profile")),
    ))

    /** [fontScale] 是系统字号倍率：手机设置里「大」档一般 1.15~1.3，超大 1.5 以上。 */
    data class Preview(
        val name: String, val width: Int, val height: Int, val dark: Boolean = false, val fontScale: Float = 1f,
        val density: Float = 1f,
        /** 头图样式，取值同 `SettingsStore.heroBackground`。 */
        val hero: String = "liquid",
        /** 铺一张自定义壁纸：头图要照样显示，并淡进壁纸。 */
        val wallpaper: Boolean = false,
        /** 主题 id；空串 = 默认。 */
        val skin: String = "",
    )
    val now = Clock.System.now()
    fun todo(id: String, title: String, source: String, category: String, inMinutes: Int) = InboxItem(
        id = id, category = category, source = source, title = title,
        expiresAt = (now + inMinutes.minutes).toEpochMilliseconds(),
    )
    val busy = object : HomeHost by fixture {
        override val greetingName = "小岱"
        override val statusLine = HomeStatusLine("校园网", "12/14 就绪", HomeTone.NORMAL, listOf(HomeSubsystem("教务", true)))
        override val nextUp = fixture.nextUp.copy(startAt = nowOnCampus(), quiet = true)
        override val exam = HomeExam("线性代数与解析几何", LocalDateTime(todayOnCampus().plus(3, DateTimeUnit.DAY), LocalTime(9, 0)), true, "还有 3 天", "主楼B-205 · 座 37")
        override val inbox = HomeInboxSummary(2, 0, null, todos = listOf(
            todo("a", "程序设计 第 5 次作业", "思源学堂", InboxCategories.LMS, 1),
            todo("b", "兴庆 → 创新港", "校车预约", InboxCategories.BOOKING, 60 * 26),
        ))
        override val bulletins = listOf(Bulletin("n", BulletinLevel.INFO, "插件生态建设与接入说明", "正文", mustAck = false, block = false))
    }
    // 照用户截图：没有安排、挂着重要公告、带渠道角标、正在后台刷新
    val quiet = object : HomeHost by busy {
        override val greetingName = "同学"
        override val statusLine = HomeStatusLine("非校园网", "12/14 就绪", HomeTone.ACCENT, listOf(HomeSubsystem("教务", true)))
        override val channelBadge = HomeChannelBadge("Dev", "6.6.7-dev.local")
        override val pullRefreshing = true
        override val nextUp = HomeHero.placeholder(loaded = true, scheduleMissing = false)
        override val exam: HomeExam? = null
        override val inbox: HomeInboxSummary? = null
        override val bulletins = listOf(
            Bulletin("n", BulletinLevel.CRITICAL, "关于插件生态建设与第三方接入的说明", "正文", mustAck = false, block = false),
            Bulletin("m", BulletinLevel.INFO, "普通公告", "正文", mustAck = false, block = false),
        )
    }
    // 几张卡带明细列表
    val listed = object : HomeHost by busy {
        override val stats = fixture.stats + mapOf(
            AppRoute.Schedule.id to HomeStat("今天 3 门课", lines = listOf(HomeLine("08:00 大学物理"), HomeLine("10:10 线性代数"))),
            AppRoute.Notification.id to HomeStat("3 条新通知", lines = listOf(HomeLine("关于期末考试安排的通知"), HomeLine("寒假图书馆开放时间"), HomeLine("校园网维护公告"))),
            AppRoute.Library.id to HomeStat("已预约", "14:00 前签到", lines = listOf(HomeLine("三楼 A 区 128"), HomeLine("还能续约 1 次"))),
        )
    }
    // 大卡配大数字和说明，看主题的画压不压字
    val figures = object : HomeHost by busy {
        override val glances = listOf(
            HomeGlanceItem(HomeIcons.of(AppRoute.CampusCard), "校园卡", "8.49", number = 8.49, caption = "只剩这些了，记得充值", route = AppRoute.CampusCard, tone = HomeTone.ALERT),
        )
        override val stats = fixture.stats + mapOf(
            AppRoute.Library.id to HomeStat("12 本", "最近一本 3 天后到期"),
            AppRoute.CampusBus.id to HomeStat("14:20", "兴庆 → 创新港，还有 6 个座"),
            AppRoute.JwappScore.id to HomeStat("3.82", "GPA，已修 86 学分"),
            AppRoute.Lms().id to HomeStat("第三次大作业：校园导航系统需求分析与设计", "程序设计与问题求… · 明天 23:59 截止",
                lines = listOf(HomeLine("程序设计与 · 第三次大作业：校园导航系统需求分析与设计"), HomeLine("数学物理方法 · 第6章作业"))),
            AppRoute.Attendance.id to HomeStat("98%", "本周 12 节，缺 0 节"),
        )
    }
    val bigCards = HomeLayout(listOf(HomeGroup("big", "大卡", tiles = listOf(
        Triple(AppRoute.CampusCard, 4f to 2f, 0f to 0f), Triple(AppRoute.Library, 4f to 2f, 0f to 2f),
        Triple(AppRoute.CampusBus, 3f to 2f, 0f to 4f), Triple(AppRoute.Lms(), 2f to 2f, 0f to 6f), Triple(AppRoute.JwappScore, 2f to 2f, 2f to 6f),
        Triple(AppRoute.Attendance, 2f to 3f, 0f to 8f), Triple(AppRoute.Notification, 2f to 1f, 2f to 8f),
    ).map { (route, size, at) -> HomeTile("big-${route.id}", route.id, at.first, at.second, size.first, size.second) })))
    val only = args.getOrNull(1)?.takeIf { it.isNotEmpty() }?.split(',')?.toSet()
    // 写主题时看效果用：指一个放着 theme.json 的文件夹，只渲染这套主题
    val draft = args.getOrNull(2)?.let(::File)?.let { dir ->
        readTheme(File(dir, "theme.json").readText()) { path -> File(dir, path).takeIf { it.isFile && it.canonicalPath.startsWith(dir.canonicalPath) }?.readBytes() }
    }
    val themed = draft?.let {
        listOf(false, true).flatMap { dark ->
            val tail = if (dark) "-dark.png" else ".png"
            listOf(
                Preview("home-head-theme$tail", 780, 1740, density = 2f, dark = dark, skin = it.id),
                Preview("skin-controls-theme$tail", 780, 2700, density = 2f, dark = dark, skin = it.id),
            ) + if (it.scenes.isEmpty()) emptyList() else listOf(Preview("skin-controls-scenes-theme$tail", 1560, 2360, density = 2f, dark = dark, skin = it.id))
        }
    }
    for (spec in themed ?: listOf(
        Preview("home-head-busy.png", 780, 1740, density = 2f),
        Preview("home-head-quiet-dark.png", 780, 1740, density = 2f, dark = true),
        Preview("home-head-busy-dark.png", 780, 1740, density = 2f, dark = true),
        Preview("home-head-busy-forest.png", 780, 1740, density = 2f, hero = "forest"),
        Preview("home-head-custom.png", 780, 1740, density = 2f, hero = "custom"),
        Preview("home-head-custom-dialog.png", 780, 1740, density = 2f, hero = "custom"),
        // 不要头图：整页背景铺到顶
        Preview("home-head-none.png", 780, 1740, density = 2f, hero = "none"),
        Preview("home-head-none-wallpaper.png", 780, 1740, density = 2f, hero = "none", wallpaper = true),
        Preview("home-head-none-wallpaper-dark.png", 780, 1740, density = 2f, dark = true, hero = "none", wallpaper = true),
        Preview("home-head-none-dialog.png", 780, 1740, density = 2f, hero = "none"),
        // 编辑态：正文收拢，头图照样铺满屏宽，四周不露底色
        Preview("home-head-custom-edit-dark.png", 780, 1740, density = 2f, dark = true, hero = "custom"),
        Preview("home-head-cat-edit-dark.png", 780, 1740, density = 2f, dark = true, skin = "cat"),
        Preview("home-head-cat-dialog.png", 780, 1740, density = 2f, skin = "cat"),
        Preview("home-head-wide-cat-dialog.png", 2600, 1500, density = 2f, skin = "cat"),
        Preview("home-head-big-cat-edit.png", 780, 2300, density = 2f, skin = "cat"),
        Preview("home-head-wallpaper.png", 780, 1740, density = 2f, wallpaper = true),
        Preview("home-head-wallpaper-dark.png", 780, 1740, density = 2f, dark = true, wallpaper = true),
        Preview("home-head-cat.png", 780, 1740, density = 2f, skin = "cat"),
        Preview("home-head-cat-dark.png", 780, 1740, density = 2f, dark = true, skin = "cat"),
        Preview("home-head-cat-quiet.png", 780, 1740, density = 2f, skin = "cat"),
        Preview("home-head-cat-wallpaper.png", 780, 1740, density = 2f, skin = "cat", wallpaper = true),
        Preview("skin-controls-default.png", 780, 2700, density = 2f),
        Preview("skin-controls-default-dark.png", 780, 2700, density = 2f, dark = true),
        Preview("skin-controls-default-font.png", 780, 3300, density = 2f, fontScale = 1.5f),
        Preview("skin-controls-cat.png", 780, 2700, density = 2f, skin = "cat"),
        Preview("skin-controls-cat-dark.png", 780, 2700, density = 2f, dark = true, skin = "cat"),
        Preview("skin-controls-wallpaper.png", 780, 1740, density = 2f, skin = "cat"),
        Preview("skin-controls-wallpaper-dark.png", 780, 1740, density = 2f, dark = true, skin = "cat"),
        Preview("skin-controls-samples.png", 2340, 2900, density = 2f, skin = "cat"),
        Preview("skin-controls-samples2.png", 2340, 2900, density = 2f, skin = "cat"),
        Preview("skin-controls-samples-dark.png", 2340, 2900, density = 2f, dark = true, skin = "cat"),
        Preview("skin-controls-samples2-dark.png", 2340, 2900, density = 2f, dark = true, skin = "cat"),
        Preview("skin-controls-scenes.png", 1560, 2360, density = 2f, skin = "cat"),
        Preview("skin-controls-scenes-dark.png", 1560, 2360, density = 2f, dark = true, skin = "cat"),
        Preview("home-head-full-cat-dark.png", 780, 3600, density = 2f, dark = true, skin = "cat"),
        Preview("home-head-full-cat-lines.png", 780, 3600, density = 2f, skin = "cat"),
        Preview("home-head-full-cat-font.png", 780, 3600, density = 2f, fontScale = 1.3f, skin = "cat"),
        Preview("home-head-full-cat.png", 780, 3600, density = 2f, skin = "cat"),
        Preview("home-head-big-cat.png", 780, 2300, density = 2f, skin = "cat"),
        Preview("home-head-big-cat-dark.png", 780, 2300, density = 2f, dark = true, skin = "cat"),
        Preview("home-head-big-cat-font.png", 780, 2300, density = 2f, fontScale = 1.3f, skin = "cat"),
        Preview("home-head-busy-font.png", 780, 1740, density = 2f, fontScale = 1.3f),
        Preview("home-mobile.png", 412, 915),
        // 系统字号调大后的首页：卡片该把字收进格子里，而不是切掉半行（#622）
        Preview("home-large-font.png", 412, 915, fontScale = 1.3f),
        Preview("home-large-font-xl.png", 412, 915, fontScale = 1.5f),
        Preview("home-full.png", 412, 1690),
        Preview("home-dark.png", 412, 1690, dark = true),
        Preview("home-wide.png", 1100, 1150),
        // 用桌面端实际可打开的入口和常用组，覆盖窄窗口、双列窗口与专注模式的内容区。
        Preview("home-desktop-narrow.png", 620, 2900),
        Preview("home-desktop-window.png", 820, 1650),
        Preview("home-desktop-focus.png", 1382, 1900),
        Preview("home-compact.png", 360, 915),
        Preview("home-compact-status.png", 360, 915),
    ).filter { only == null || it.name in only }) {
        SettingsStore().heroBackground = spec.hero
        SettingsStore().heroImageData = if (spec.hero == "custom") previewWallpaper else ""
        SettingsStore().homeWallpaperImage = if (spec.wallpaper) previewWallpaper else ""
        SettingsStore().homeBackground = if (spec.wallpaper) "image" else "solid"
        AppSkins.select(draft ?: AppSkins.find(spec.skin))
        HomeLayoutStore().run { if ("-big-" in spec.name) importLayout(bigCards) else reset() }
        val gallery = spec.name.startsWith("skin-controls-")
        val head = spec.name.startsWith("home-head-") || gallery
        val desktop = spec.name.startsWith("home-desktop-")
        val previewHost = if (desktop) object : HomeHost by fixture {
            override val openableRouteIds = DESKTOP_OPENABLE_ROUTE_IDS
            override val fitCardGroups = true
            override val quickRoutes = HomeQuickRoutes.resolve(HomeQuickRoutes.defaults(openableRouteIds), audience)
        } else if (spec.name == "home-compact-status.png") object : HomeHost by fixture {
            override val greetingName = "李同学"
            override val statusLine = HomeStatusLine("校内", "8/10 就绪", HomeTone.NORMAL)
        } else if (head) (if ("quiet" in spec.name) quiet else if ("lines" in spec.name) listed else if ("-big-" in spec.name) figures else busy) else fixture
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(spec.width, spec.height, Density(spec.density, spec.fontScale)) {
                XJTUToolBoxTheme(darkModeOverride = if (spec.dark) "dark" else "light") {
                    CompositionLocalProvider(LocalIsWideLayout provides (spec.width >= 840)) {
                        Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
                            if ("samples" in spec.name) SkinSamplesGallery(if ("samples2" in spec.name) 1 else 0) else if ("scenes" in spec.name) SkinScenesGallery() else if (gallery) com.xjtu.toolbox.ui.components.PageWallpaperHost(com.xjtu.toolbox.shell.rememberSharedPageWallpaper(), Modifier.fillMaxSize()) { if ("wallpaper" !in spec.name) SkinControlsGallery() } else if (spec.height == 915 || head) {
                                AppShell(
                                    nav = ShellNavState(tabs, ShellTarget.App(AppRoute.Main), {}),
                                    pageHost = ShellPageHost.CURRENT_ONLY,
                                    contentWindowInsets = WindowInsets(0),
                                    glassStyle = false,
                                    bottomInset = 0.dp,
                                    page = { _, insets -> HomeScreen(previewHost,
                                        extraBottomPadding = insets.bottomBarReserve,
                                        topActions = {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                listOf(Icons.Default.Search, Icons.Default.QrCodeScanner,
                                                    Icons.Default.NotificationsNone).forEach { icon ->
                                                    Box(Modifier.size(36.dp).background(
                                                        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                                                        CircleShape), contentAlignment = Alignment.Center) {
                                                        Icon(icon, null, modifier = Modifier.size(19.dp))
                                                    }
                                                }
                                            }
                                        }) },
                                )
                            } else HomeScreen(previewHost)
                        }
                    }
                }
            }
            scene.render(0)
        }
        repeat(8) { frame ->
            Thread.sleep(100)
            SwingUtilities.invokeAndWait { scene.render((frame + 1) * 200_000_000L) }
        }
        // 长按空白处进编辑态；长按大卡打开外观弹窗
        val longPress = when {
            "-edit" in spec.name -> { node: SemanticsNode -> node.config.getOrNull(SemanticsActions.OnLongClick) != null }
            "-dialog" in spec.name -> { node: SemanticsNode -> node.config.getOrNull(SemanticsActions.OnLongClick)?.label == "设置首页头图" }
            else -> null
        }
        if (longPress != null) {
            SwingUtilities.invokeAndWait {
                val target = requireNotNull(find(scene.semanticsOwners.first().rootSemanticsNode, longPress)) { "Long press target missing in ${spec.name}" }
                target.config[SemanticsActions.OnLongClick].action!!.invoke()
            }
            repeat(20) { frame ->
                Thread.sleep(50)
                SwingUtilities.invokeAndWait { scene.render(1_600_000_000L + (frame + 1) * 19_000_000L) }
            }
        }
        SwingUtilities.invokeAndWait {
            val png = requireNotNull(scene.render(2_000_000_000L).encodeToData()).bytes
            File(output, spec.name).writeBytes(png)
            if (spec.name == "home-mobile.png") {
                val screenshot = ImageIO.read(ByteArrayInputStream(png))
                ImageIO.write(screenshot.getSubimage(0, 0, spec.width, 100), "png", File(output, "home-header.png"))
            }
            if (head) return@invokeAndWait
            val root = scene.semanticsOwners.first().rootSemanticsNode
            val card = requireNotNull(find(root) { node ->
                node.config.getOrNull(SemanticsActions.OnClick) != null &&
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "校园卡" }
            }) { "Campus card entry missing from ${spec.name}" }
            card.config.getOrNull(SemanticsActions.OnClick)!!.action!!.invoke()
            check(opened == AppRoute.CampusCard)
            if (desktop) {
                fun tile(title: String) = requireNotNull(find(root) { node ->
                    node.config.getOrNull(SemanticsActions.OnClick) != null &&
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == title }
                }) { "Missing desktop tile: $title" }
                fun aligned(vararg titles: String) {
                    val edges = titles.map { tile(it).boundsInRoot.bottom }
                    check(edges.max() - edges.min() <= 1f) { "Uneven tile bottoms in ${spec.name}: $edges" }
                }
                aligned("评教", "学业进度", "成绩单")
                aligned("图书馆", "教师主页")
                tile("成绩单").config.getOrNull(SemanticsActions.OnClick)!!.action!!.invoke()
                check(opened == AppRoute.Transcript)
            }
            if (spec.height >= 1600) {
                for (service in AppServices.homeFor(AccountType.UNDERGRADUATE)) {
                    if (desktop && service.route.id !in DESKTOP_OPENABLE_ROUTE_IDS) continue
                    check(find(root) { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty()
                        .any { it.text == service.title } } != null) { "Missing service: ${service.title}" }
                }
            }
        }
        if (spec.name in setOf("home-mobile.png", "home-compact.png", "home-dark.png", "home-wide.png")) {
            SwingUtilities.invokeAndWait {
                val root = scene.semanticsOwners.first().rootSemanticsNode
                val hero = requireNotNull(find(root) {
                    it.config.getOrNull(SemanticsActions.OnLongClick)?.label == "设置首页头图"
                }) { "Hero appearance long press missing" }
                hero.config.getOrNull(SemanticsActions.OnLongClick)!!.action!!.invoke()
                check(opened == AppRoute.CampusCard) { "Long press must not navigate" }
            }
            repeat(8) { frame ->
                Thread.sleep(100)
                SwingUtilities.invokeAndWait { scene.render(3_000_000_000L + frame * 100_000_000L) }
            }
            SwingUtilities.invokeAndWait {
                check(scene.semanticsOwners.any { owner -> find(owner.rootSemanticsNode) { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "首页头图" }
                } != null }) { "Appearance dialog did not open" }
                File(output, spec.name.replace("home-", "hero-settings-")).writeBytes(
                    requireNotNull(scene.render(4_000_000_000L).encodeToData()).bytes,
                )
            }
        }
        SwingUtilities.invokeAndWait { scene.close() }
        println("Rendered ${File(output, spec.name).absolutePath}")
    }
    exitProcess(0)
}

/** 一张有明暗、有细节的假壁纸（斜向渐变加几个圆），编成 Base64。 */
private val previewWallpaper: String by lazy {
    val image = java.awt.image.BufferedImage(720, 1560, java.awt.image.BufferedImage.TYPE_INT_RGB)
    val g = image.createGraphics()
    g.paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(0xF6B26B), 720f, 1560f, java.awt.Color(0x3D85C6))
    g.fillRect(0, 0, 720, 1560)
    for (i in 0 until 14) {
        g.color = java.awt.Color(255, 255, 255, 40 + i * 6)
        g.fillOval(i * 97 % 640, i * 211 % 1480, 90 + i * 11, 90 + i * 11)
    }
    g.dispose()
    val out = java.io.ByteArrayOutputStream()
    ImageIO.write(image, "png", out)
    java.util.Base64.getEncoder().encodeToString(out.toByteArray())
}
