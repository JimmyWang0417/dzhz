// 首页头部（两种首页布局共用）：铺满顶端的头图、问好那一行、大卡加小行、点开的「接下来」弹层。
// 头图、大卡怎么画在组件库里；显示什么由 HomeHeadline.kt 的规则定，这里把两边接起来。
package com.xjtu.toolbox.home

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.inbox.InboxItem
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.page.VisiblePageEffect
import com.xjtu.toolbox.profile.callNameOf
import com.xjtu.toolbox.profile.CallNames
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.ui.components.CallNameSheet
import com.xjtu.toolbox.weather.CampusWeather
import com.xjtu.toolbox.profile.UsualCampus
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Box
import com.xjtu.toolbox.l10n.ResolvedLanguage
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.AnimatedVisibility
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.AgendaRow
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import com.xjtu.toolbox.ui.components.rememberHeadImage
import io.github.dzhz.ui.board.BOARD_BAR_HEIGHT
import io.github.dzhz.ui.board.BoardLook
import io.github.dzhz.ui.head.HeadLine
import io.github.dzhz.ui.head.HeadLead
import io.github.dzhz.ui.head.HeadCard
import io.github.dzhz.ui.head.HeadContent
import io.github.dzhz.ui.head.rememberHead
import io.github.dzhz.ui.head.HeadState
import androidx.compose.runtime.collectAsState
import com.xjtu.toolbox.ui.rememberCampusNow
import com.xjtu.toolbox.weather.CampusWeatherStore
import kotlin.time.Clock
import io.github.dzhz.ui.page.tabSwipeZone
import com.xjtu.toolbox.ui.skin.AppSkins
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.outlined.Place
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.bulletin.BulletinNoticePanel
import com.xjtu.toolbox.bulletin.bulletinLevelLabel
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.home.l10n.HomeStringsTable
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.tips.HomeTipPanel
import com.xjtu.toolbox.tips.Tip
import com.xjtu.toolbox.ui.components.HeroFrames
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.overlay.ElementSheet
import io.github.dzhz.ui.overlay.morphSource
import io.github.dzhz.ui.overlay.rememberElementAnchor
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.LocalDateTime

/** 一页首页的头部：头图、用户选的外观，以及「设置首页头图」弹窗开没开。 */
@Stable
internal class HomeHeadState(
    val head: HeadState,
    val hero: HeroLook,
    private val appearance: MutableState<Boolean>,
    /** 挂在画出来的那份问好上，称呼面板从它长出来。 */
    val greetingAnchor: ElementAnchor,
) {
    var showAppearance by appearance

    /** 问好那几行的高度：下拉的刷新圈从它下面出来。 */
    var greetingPx by mutableIntStateOf(0)

    /** 正文里那份问好有多宽（像素）：顶栏里那份照着它排，两份才会选中同一种写法。 */
    var greetingWidth by mutableIntStateOf(0)

    /** 「怎么称呼你」开没开，从哪儿长出来。 */
    var naming by mutableStateOf(false)
    var nameAnchor: ElementAnchor? = null
        private set

    /** 从大卡那一行点开的：面板收完之前那一行先留着，好缩回去。 */
    var holdsNameLine by mutableStateOf(false)
        private set

    fun editName(from: ElementAnchor) {
        nameAnchor = from
        holdsNameLine = from !== greetingAnchor
        naming = true
    }

    fun nameSheetClosed() {
        holdsNameLine = false
    }
}

// 宿主通常从整张统计表里取最近一场考试。更新其他卡片时，头图和下一项安排无需跟着重组。
@Composable
internal fun rememberHomeExam(host: HomeHost): HomeExam? {
    val exam by remember(host) { derivedStateOf(structuralEqualityPolicy()) { host.exam } }
    return exam
}

/** [refraction] 是用户的「液态折射」开关；[page] 是整页背景的取样源，没有头图时大卡用它。 */
@Composable
internal fun rememberHomeHead(host: HomeHost, scroll: ScrollState, refraction: Boolean, page: BoardLook? = null): HomeHeadState {
    val hero = rememberHeroLook()
    val image = rememberHeadImage(hero.appearance, hero.skin, host.nextUp?.startAt, examSoon = rememberHomeExam(host) != null)
    val head = rememberHead(scroll, image, refraction, page)
    // 设置里裁剪头图时照首页此刻的样子画示意
    LaunchedEffect(head) { snapshotFlow { head.frame }.collect { if (it != null) HeroFrames.current = it } }
    val appearance = remember { mutableStateOf(false) }
    val greeting = rememberElementAnchor()
    return remember(head, hero, appearance, greeting) { HomeHeadState(head, hero, appearance, greeting) }
}

/** 「设置首页头图」弹窗，长按大卡打开。 */
@Composable
internal fun HomeHeadAppearance(host: HomeHost, head: HomeHeadState) {
    if (!head.showAppearance) return
    HeroAppearanceDialogHost(
        host, head.hero, host.nextUp?.startAt, examSoon = rememberHomeExam(host) != null,
        onDismiss = { head.showAppearance = false },
    )
}

/**
 * 网络状态和版本一行小字，下面是问好大字，再下面是日期和天气。第一行和右上角按钮同一排，其余落在头图上。
 *
 * 有顶栏时画两份：顶栏里那份只管看（[touchable] = false），下拉时不动；滚动内容里同一位置放一份透明的，
 * 只管摸——从问好上起手照样能下拉、能滚，左右划切页、点网络状态也由它接。
 */
@Composable
internal fun HomeGreeting(
    host: HomeHost,
    head: HomeHeadState,
    modifier: Modifier = Modifier,
    touchable: Boolean = true,
    /** 第一行的高度，和顶栏等高才对得上按钮的中线。 */
    lineHeight: Dp = BOARD_BAR_HEIGHT,
    /** 第一行右边让给按钮的宽度。 */
    lineEnd: Dp = 0.dp,
    /** 只占位置、不画出来的那一份传 false，不白跑出场。 */
    drawn: Boolean = true,
) {
    val strings = HomeStrings.current
    val name = host.greetingName
    val greeting = AppSkins.greeting()
    val bright = head.head.lightInk || LocalIsDarkTheme.current
    val status = host.statusLine
    val badge = host.channelBadge
    val firstLine = Modifier.heightIn(min = lineHeight).padding(end = lineEnd)
    Column(modifier.then(if (touchable) Modifier.tabSwipeZone() else Modifier.clearAndSetSemantics {})) {
        val statusRow = status != null || badge != null
        if (statusRow) Row(firstLine, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            status?.let { HeroStatusLine(it, head.head.muted, Modifier.weight(1f, fill = false), bright = bright, busy = host.pullRefreshing, touchable = touchable) }
            badge?.let { HomeChannelBadgePill(it, host.onChannelBadgeTap.takeIf { touchable }, compact = true) }
        }
        // 锚点要录下字的样子，挂在画出来的那份上；点击由能摸的那份接
        val source = if (drawn) Modifier.morphSource(head.greetingAnchor) else Modifier
        val rename = if (touchable && host.studySeatAccount != null) {
            source.clickable(null, null, onClickLabel = CommonStrings.current.callNameEdit, role = Role.Button) { head.editName(head.greetingAnchor) }
        } else source
        // 没有状态那一排的端，问好自己和右上角按钮同一排
        Box(if (statusRow) Modifier else firstLine, Alignment.CenterStart) { GreetingText(greeting, name, head.head.ink, rename, drawn) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val today = todayOnCampus()
            val week = host.weekNumber.takeIf { HomeCard.WEEK_NUMBER in host.honoredCards && it in 1..MAX_TEACHING_WEEK }
            // 节气只有中文名，英文界面不显示
            val date = if (week != null) strings.weekWithWeekday(week, L10nFormat.weekdayShort(today.dayOfWeek)) else host.dateLabel
            Text(
                listOfNotNull(date, SolarTerms.today().takeIf { AppLocale.current == ResolvedLanguage.ZH_CN }).joinToString(" · "),
                fontSize = TextSizes.Note,
                color = head.head.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            GreetingWeather(host, head.head.muted, touchable)
        }
    }
}

/** 滚动内容最上面那一段：让出状态栏和问好那一行，下面是大卡。 */
@Composable
internal fun HeadSection(
    host: HomeHost,
    state: HomeHeadState,
    contentTopPadding: Dp,
    /** 有折叠顶栏：问好画在顶栏里，这里只留出一栏的高度；没有顶栏的端问好就画在这里。 */
    hasBar: Boolean,
    contentMaxWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val headline = rememberHeadline(host, state.holdsNameLine)
    // 放在大卡外面：选完那一行就没了，卡片可能跟着收走
    CallNameSheet(
        state.naming, host.studySeatAccount, host.fullName, state.nameAnchor,
        onDismissed = state::nameSheetClosed,
    ) { state.naming = false }
    HeadContent(state.head, contentMaxWidth, modifier) {
        Spacer(Modifier.height(contentTopPadding))
        when {
            HomeCard.GREETING !in host.honoredCards -> if (hasBar) Spacer(Modifier.height(BOARD_BAR_HEIGHT))
            hasBar -> HomeGreeting(
                host, state,
                Modifier.fillMaxWidth().onSizeChanged { state.greetingPx = it.height }.padding(horizontal = 20.dp).onSizeChanged { state.greetingWidth = it.width }
                    // 只是不画。用透明度的话读屏会把它当成隐藏的，而画出来的那份又不给读屏，结果两份都读不到
                    .drawWithContent { },
                lineEnd = GREETING_END - 20.dp,
                drawn = false,
            )
            else -> HomeGreeting(host, state, Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 10.dp), lineHeight = 26.dp)
        }
        // 有事才有大卡：来的时候撑开、走的时候合上，下面的内容一直连着动。走的途中还画着刚才那件事
        val now = headline.takeIf { it.head.lead != null || it.head.line != null }
        val kept = remember { arrayOfNulls<Headline>(1) }
        if (now != null) kept[0] = now
        AnimatedVisibility(
            now != null, enter = expandVertically(spring(1f, 320f), Alignment.Top) + fadeIn(tween(200)), exit = shrinkVertically(spring(1f, 320f), Alignment.Top) + fadeOut(tween(140)),
        ) {
            kept[0]?.let { HomeHeadCard(host, state, it.head, it.tip, it.now, Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) }
        }
    }
}

private class Headline(val head: HomeHeadline, val tip: Tip?, val now: LocalDateTime)

@Composable
private fun rememberHeadline(host: HomeHost, holdsNameLine: Boolean): Headline {
    val honored = host.honoredCards
    // 倒计时按分钟走：跨过截止、开课的那一刻自己换下一件
    val now = com.xjtu.toolbox.ui.rememberCampusNow()
    val notices = host.bulletins.takeIf { HomeCard.BULLETIN_BAR in honored }.orEmpty()
    val tip = if (HomeCard.TIPS in honored) {
        remember(com.xjtu.toolbox.tips.TipsStore.revision, host.openableRouteIds, host.agentEnabled, com.xjtu.toolbox.l10n.AppLocale.current) {
            com.xjtu.toolbox.tips.TipsStore.today(openableRouteIds = host.openableRouteIds, agentEnabled = host.agentEnabled)
        }
    } else null
    val scheduled = host.nextUp.takeIf { HomeCard.NEXT_UP in honored }
    val todos = host.inbox.takeIf { HomeCard.INBOX in honored }?.todos.orEmpty()
    // 冷启动先用上次存的那场，可能已经考完了
    val exam = rememberHomeExam(host)?.takeIf { HomeCard.GLANCE in honored && it.startAt.date >= now.date }
    val weather = if (host.showsCampusWeather) rememberCampusForecast(host) else null
    val examWithWeather = remember(exam, weather, now, AppLocale.current) { exam?.withWeather(weather, now) }
    val hint = host.hint
    val seat = remember(com.xjtu.toolbox.emptyroom.StudySeatStore.revision, host.studySeatAccount, now) {
        com.xjtu.toolbox.emptyroom.StudySeatStore.current(host.studySeatAccount, now)
    }
    val account = host.studySeatAccount
    val askName = if (HomeCard.GREETING in honored && (holdsNameLine || CallNames.shouldAsk(account, now.date))) {
        HeadItem.AskName(callNameOf(host.fullName).takeIf { it != host.fullName.trim() })
    } else null
    val care = rememberCare(host, weather, todos, exam, now)
    val head = remember(scheduled, todos, examWithWeather, notices, hint, tip, now, seat, askName, care, AppLocale.current) {
        HomeHeadlines.of(scheduled, todos, examWithWeather, notices, hint, hasTip = tip != null, now = now, seat = seat, askName = askName, care = care)
    }
    (head.line as? HeadItem.Hint)?.care?.let { kind ->
        VisiblePageEffect(Triple(account, now.date, kind)) { HomeCare.said(account, now.date, kind) }
    }
    if (head.line is HeadItem.AskName && !holdsNameLine) VisiblePageEffect(account to now.date) { CallNames.asked(account, now.date) }
    return Headline(head, tip, now)
}

/** 此刻该说的那句关心的话，没有是 null。 */
@Composable
private fun rememberCare(host: HomeHost, weather: CampusWeather?, todos: List<InboxItem>, exam: HomeExam?, now: LocalDateTime): CareKind? {
    val account = host.studySeatAccount
    if (account == DEMO_ACCOUNT_ID) return null
    val on = SettingsStore().homeCare
    LaunchedEffect(account, on, now.date, now.hour) { if (on) HomeCare.sweep(account, now) else HomeCare.forget(account) }
    if (!on) return null
    val meals = host.meals
    val late = remember(HomeCare.revision, account, now) { HomeCare.lateNight(account, now) }
    // 只有吃饭、熬夜那几句要看课表；网页端取课表要多问一次账号，用不上就不取
    val day = if (meals != null || late != null) host.weatherDay()?.takeIf { it.date == now.date } else null
    return remember(HomeCare.revision, account, day, meals, late, weather, todos, exam, now) {
        HomeCareRules.pick(
            CareFacts(
                now = now,
                meals = meals,
                busy = day?.busy,
                due = todos.mapNotNull { it.deadline() } + listOfNotNull(exam?.startAt),
                drop = weather?.morningDrop(now.date),
                lateNight = late,
            ),
            HomeCare.shown(account),
        )
    }
}

/** 常用校区此刻可用的天气；刚换校区、新的还没取到时是 null。 */
@Composable
private fun rememberCampusForecast(host: HomeHost): CampusWeather? {
    val weather by CampusWeatherStore.snapshots.collectAsState()
    val minute = rememberCampusNow()
    val account = host.studySeatAccount
    // 自动推算要读课表，不在组合里算；换了账号先清空，别拿上一个账号的校区去对
    var campus by remember(account) { mutableStateOf<String?>(null) }
    // 档案晚到时校区也会变，那时没有别的信号，换了校区的天气到了就再算一次
    LaunchedEffect(account, UsualCampus.revision, weather?.campus) { campus = withContext(Dispatchers.Default) { UsualCampus.of(account).campus } }
    return remember(weather, minute, campus) { weather?.takeIf { it.isUsable(Clock.System.now()) && it.campus == campus } }
}

/** 大卡加小行：同一块玻璃，小行没有内容时不占高度。 */
@Composable
private fun HomeHeadCard(host: HomeHost, state: HomeHeadState, headline: HomeHeadline, tip: Tip?, now: LocalDateTime, modifier: Modifier) {
    val strings = HomeStrings.current
    val anchor = rememberElementAnchor()
    var sheet by remember { mutableStateOf(false) }
    var sheetShown by remember { mutableStateOf(false) }
    val openSheet = { sheet = true; sheetShown = true }
    val configure = { state.showAppearance = true }
    val head = state.head
    HeadCard(head, modifier) {
        headline.lead?.let { lead ->
            HeadLead(
                head, lead.title,
                onClick = { lead.route?.let(host::onRoute) ?: host.onProfile() },
                time = lead.timeLabel, timeNote = lead.timeCaption, detail = lead.detail,
                detailIcon = Icons.Outlined.Place.takeIf { lead.timeLabel != null && lead.route == AppRoute.Schedule },
                eta = lead.eta,
                trailing = if (!lead.quiet) null else ({
                    Spacer(Modifier.width(5.dp))
                    Icon(Icons.Default.DarkMode, contentDescription = strings.headDndEnabled, tint = head.muted, modifier = Modifier.size(12.dp))
                }),
                arrow = lead.timeLabel == null && lead.route != null,
                onLongClick = configure, onLongClickLabel = strings.headConfigureHero,
            )
        }
        // 没有带时间的事时，最要紧的那件自己当主角：标题加一句来源；提示、贴士、「什么都没有」只占一行
        headline.line?.let { line ->
            val solo = headline.lead == null
            val from = if (solo) line.from(now, strings) else null
            val editName = { state.editName(anchor) }
            HeadLine(
                head, if (from != null) line.title() else line.text(tip, now, strings),
                modifier = Modifier.morphSource(anchor),
                note = from, urgent = line.urgentAt(now), solo = solo, more = headline.more,
                onClick = when (line) {
                    is HeadItem.Todo -> ({ host.openTodo(line) })
                    is HeadItem.Exam -> ({ host.onRoute(AppRoute.Schedule) })
                    is HeadItem.AskName -> editName
                    // 公告、小贴士要看正文、要能关掉，都在弹层里做
                    is HeadItem.Notice, HeadItem.Tip -> openSheet
                    is HeadItem.Hint, HeadItem.Empty -> if (solo) ({ host.onRoute(AppRoute.Schedule) }) else null
                },
                onMore = openSheet,
                onLongClick = configure.takeIf { solo }, onLongClickLabel = strings.headConfigureHero,
            )
        }
    }
    if (sheetShown) HeadSheet(
        host, headline, tip, now,
        visible = sheet,
        anchor = anchor,
        onClose = { sheet = false },
        onGone = { sheetShown = false },
    )
}

private fun HomeHost.openTodo(todo: HeadItem.Todo) {
    val target = todo.item.route?.let(::appRouteOf)
        ?.takeIf { openableRouteIds?.contains(it.id) != false }
        ?.takeUnless { it == AppRoute.Agent && !agentEnabled }
    onRoute(target ?: AppRoute.Inbox)
}

/** 小行前面画不画那道暖色：重要公告、今天就到点的事。 */
private fun HeadItem.urgentAt(now: LocalDateTime): Boolean = when (this) {
    is HeadItem.Notice -> urgent
    is HeadItem.Todo -> at != null && at.date <= now.date
    is HeadItem.Exam -> exam.startAt.date.toEpochDays() - now.date.toEpochDays() <= 1
    else -> false
}

private fun HeadItem.text(tip: Tip?, now: LocalDateTime, strings: HomeStringsTable): String = when (this) {
    is HeadItem.Todo -> {
        val prefix = when {
            at == null -> strings.headTodoPrefix
            at <= now -> strings.headTodoOverdue
            at.date == now.date -> if (at.hour >= 18) strings.headTodoDueTonight else strings.headTodoDueToday
            else -> strings.headTodoDueOn(HomeHero.dateLabel(at.date, now.date))
        }
        strings.headLineItem(prefix, item.title)
    }
    is HeadItem.Exam -> {
        val label = when (val days = (exam.startAt.date.toEpochDays() - now.date.toEpochDays()).toInt()) {
            0, 1, 2 -> strings.headExamSoon(HomeHero.dateLabel(exam.startAt.date, now.date), exam.title)
            else -> strings.headExamDaysLater(days, exam.title)
        }
        label + exam.weather?.let { " · $it" }.orEmpty()
    }
    is HeadItem.Notice -> {
        val prefix = if (bulletin.isPoll) strings.bulletinKindPoll else if (urgent) bulletinLevelLabel(bulletin.level, strings) else strings.headNoticePrefix
        strings.headLineItem(prefix, bulletin.title)
    }
    is HeadItem.Hint -> text
    is HeadItem.AskName -> suggestion?.let(strings::headAskNameSuggest) ?: strings.headAskName
    HeadItem.Tip -> strings.headTipLine(tip?.title.orEmpty())
    HeadItem.Empty -> strings.headEmptySchedule
}

/** 自己当主角时的标题：不带「公告：」「今晚截止：」这类前缀，那些写在下一行。 */
private fun HeadItem.title(): String = when (this) {
    is HeadItem.Todo -> item.title
    is HeadItem.Exam -> exam.title
    is HeadItem.Notice -> bulletin.title
    is HeadItem.Hint -> text
    is HeadItem.AskName, HeadItem.Tip, HeadItem.Empty -> ""
}

/** 正在考的那场还没结束，不能说「已逾期」：当天的用考试自己的说法。 */
private fun HomeExam.whenText(now: LocalDateTime): String? =
    if (startAt.date <= now.date) label else HomeHeadlines.whenText(startAt, now, hasClock)

/** 自己当主角时标题下面那句：从哪来、什么时候。null = 这一条只占一行。 */
private fun HeadItem.from(now: LocalDateTime, strings: HomeStringsTable): String? = when (this) {
    is HeadItem.Todo -> HomeHeadlines.todoNote(this, now)
    is HeadItem.Exam -> listOfNotNull(strings.headExamLabel, exam.whenText(now), exam.place, exam.weather).joinToString(" · ")
    is HeadItem.Notice -> when {
        bulletin.isPoll -> strings.bulletinKindPoll
        urgent -> strings.headUrgentNoticeLabel(bulletinLevelLabel(bulletin.level, strings))
        else -> strings.headNoticePrefix
    }
    is HeadItem.Hint, is HeadItem.AskName, HeadItem.Tip, HeadItem.Empty -> null
}

/** 「还有 N 件」点开的弹层：待办和考试按时间排，公告在它们后面（重要的在最前），最后进收纳。 */
@Composable
private fun HeadSheet(
    host: HomeHost,
    head: HomeHeadline,
    tip: Tip?,
    now: LocalDateTime,
    visible: Boolean,
    anchor: io.github.dzhz.ui.overlay.ElementAnchor,
    onClose: () -> Unit,
    onGone: () -> Unit,
) {
    val strings = HomeStrings.current
    val leave: (() -> Unit) -> Unit = { action -> onGone(); action() }
    val notices = head.rest.filterIsInstance<HeadItem.Notice>()
    val dated = head.rest.filter { it is HeadItem.Todo || it is HeadItem.Exam }
    val panel: @Composable (List<HeadItem.Notice>) -> Unit = { list ->
        BulletinNoticePanel(
            bulletins = list.map { it.bulletin },
            onTap = { leave { host.onBulletinTap(it) } },
            onDetail = { bulletin, _ -> leave { host.onBulletinDetail(bulletin, null) } },
            onDismiss = host::onBulletinDismiss,
        )
    }
    ElementSheet(
        visible = visible,
        onDismissRequest = onClose,
        onDismissed = onGone,
        anchor = anchor,
        title = if (head.rest.isEmpty()) strings.headSheetTitleTip else strings.headSheetTitleUpcoming(head.rest.size),
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            notices.filter { it.urgent }.takeIf { it.isNotEmpty() }?.let { panel(it) }
            if (dated.isNotEmpty()) {
                SolidCard(Modifier.fillMaxWidth()) {
                    dated.forEach { item ->
                        DatedRow(item, now) {
                            leave {
                                if (item is HeadItem.Todo) host.openTodo(item) else host.onRoute(AppRoute.Schedule)
                            }
                        }
                    }
                }
            }
            notices.filterNot { it.urgent }.takeIf { it.isNotEmpty() }?.let { panel(it) }
            if (head.line == HeadItem.Tip && tip != null) {
                HomeTipPanel(
                    onRoute = { leave { host.onRoute(it) } },
                    bottomGap = 0.dp,
                    openableRouteIds = host.openableRouteIds,
                    agentEnabled = host.agentEnabled,
                )
            }
            if (HomeCard.INBOX in host.honoredCards) {
                TextLink(
                    text = strings.headOpenInbox,
                    chevron = true,
                    onClick = { leave { host.onRoute(AppRoute.Inbox) } },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        }
    }
}

@Composable
private fun DatedRow(item: HeadItem, now: LocalDateTime, onClick: () -> Unit) {
    val strings = HomeStrings.current
    val colors = DzhzTheme.colors
    val bar: Color
    val title: String
    val from: String
    val time: String?
    when (item) {
        is HeadItem.Todo -> {
            bar = Color(item.item.colorArgb ?: InboxCategories.argb(item.item.category))
            title = item.item.title
            from = item.item.source
            time = HomeHeadlines.whenText(item.at, now)
        }
        is HeadItem.Exam -> {
            bar = colors.danger
            title = item.exam.title
            from = listOfNotNull(strings.headExamLabel, item.exam.place, item.exam.weather).joinToString(" · ")
            time = item.exam.whenText(now)
        }
        else -> return
    }
    // 「明天 23:59」拆开：钟点放左边，哪天放右边；只有一截的（已逾期、12月30日、Oct 19）放左边
    val rawTime = time.orEmpty()
    val spaceIdx = rawTime.lastIndexOf(' ')
    val hasTrailingClock = spaceIdx > 0 && rawTime.substring(spaceIdx + 1).contains(':')
    AgendaRow(
        title = title,
        time = if (hasTrailingClock) rawTime.substring(spaceIdx + 1) else rawTime,
        color = if (item.urgentAt(now)) colors.danger else bar,
        note = from,
        hint = if (hasTrailingClock) rawTime.substring(0, spaceIdx) else "",
        onClick = onClick,
    )
}

@Composable
private fun GreetingWeather(host: HomeHost, tint: Color, touchable: Boolean) {
    if (!host.showsCampusWeather) return
    val strings = HomeStrings.current
    val forecast = rememberCampusForecast(host) ?: return
    val label = forecast.current.shownLabel ?: return
    var open by remember { mutableStateOf(false) }
    if (touchable && open) {
        HomeWeatherSheet(forecast, host.weatherDay()) { open = false }
    }
    Row(
        modifier = if (touchable) Modifier.clickable(
            onClickLabel = strings.weatherOpenSheetA11y,
            role = androidx.compose.ui.semantics.Role.Button,
        ) { open = true } else Modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(" · $label", fontSize = TextSizes.Note, color = tint, maxLines = 1)
        Icon(Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(14.dp), tint = tint)
    }
}
