package com.xjtu.toolbox.widget.smart

import com.xjtu.toolbox.navigation.l10n.NavigationStrings
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.widget.WidgetCourse

/**
 * 这一屏到底画什么：**纯函数**，输入是已经读好的事实，输出是 1–2 个块 + 底部一条提示。
 *
 * 两件事在这里定：
 * 1. **哪些事够格上屏、谁在前** —— 就是下面 [candidates] 那张有序清单，逐条按
 *    `docs/smart-widget.md` §3.1 的仲裁表取块，靠前的是「更重要」。
 * 2. **一屏放一个还是两个块** —— 只有前两件事**都算要紧**（都不是 P2 的背景信息）时才放两个，
 *    各占一半；其余情况一个块占满，把细节也给它（见 [SmartCard]）。
 *
 * 每条结论都带着它的「依据」（[SmartEvidence]）与时效，渲染时按依据决定措辞 ——
 * 按时钟推出来的话不许说成确定的事。
 */
object SmartArbiter {

    /** 课前多少分钟开始把「下一节」当成「这一堂」。 */
    const val CLASS_LEAD_MIN = 20

    /**
     * 把一次刷卡算进这节课的时间窗时往前放宽多少分钟。
     *
     * 人在上课前几分钟就在楼里刷了，这条刷卡当然属于这堂课 —— 卡得太死会把「提前刷的」
     * 判成没刷，那正是这张卡片最不该犯的错。
     */
    const val SWIPE_WINDOW_BEFORE_MIN = 25

    /**
     * 「未查到刷卡」还算新鲜的分界线（分钟）：过了十分钟还没再问，中间完全可能补刷了，要再问一次。
     */
    const val VERIFY_WINDOW_MIN = 10

    /** 待办离截止不到这么久就是 P0（过期即作废）。 */
    const val TODO_P0_MIN = 120

    /** 待办离截止不到这么久算「此刻该知道」。 */
    const val TODO_P1_MIN = 360

    /** 下一节课在这个范围内就值得占一块。 */
    const val NEXT_CLASS_HORIZON_MIN = 120

    /** 下一节还有这么久以上，才算「空档期」。 */
    const val GAP_MIN = 45

    // 考勤状态的语义色：和课表格子上的角标同一套（缺勤红、迟到黄、请假灰、正常蓝）
    private const val COLOR_NORMAL = 0xFF2E6BE6.toInt()
    private const val COLOR_LATE = 0xFFF5A524.toInt()
    private const val COLOR_ABSENT = 0xFFE5484D.toInt()
    private const val COLOR_LEAVE = 0xFF8A9099.toInt()
    private const val COLOR_PENDING = 0xFF8A9099.toInt()

    /** 早、午、晚饭的窗口（距 00:00 的分钟）。 */
    private val MEALS: List<Triple<String, Int, Int>>
        get() = listOf(
            Triple(NavigationStrings.current.smartMealBreakfast, 6 * 60 + 30, 9 * 60),
            Triple(NavigationStrings.current.smartMealLunch, 11 * 60, 13 * 60 + 30),
            Triple(NavigationStrings.current.smartMealDinner, 17 * 60, 19 * 60 + 30),
        )

    /** 座位动作的紧急程度（越靠前越该占块）。 */
    private val SEAT_ACTION_ORDER = listOf("入馆签到", "中途返回", "中途离开", "取消预约") // l10n-ignore

    /**
     * 判出这一屏。
     *
     * `docs/smart-widget.md` 的仲裁表在这里落成一张**候选清单**（[candidates]，顺序即优先级），
     * 然后按「前两件事都算要紧吗」决定一个块还是两个块。
     */
    fun card(facts: SmartFacts): SmartCard {
        val cands = candidates(facts)
        val first = cands.first()
        val second = cands.getOrNull(1)
        // 两个块的条件：第二件的**重要程度和第一件相近**（级差不超过一档）。
        // 「远不如」的（查过没刷上卡 vs 余额）就只占一个块，把细节给它，而不是把半张卡
        // 让给一件可有可无的事。
        val two = second != null && second.rank.ordinal - first.rank.ordinal <= 1
        val blocks = if (two) listOf(first, second) else listOf(first)
        return SmartCard(blocks = blocks, hints = hints(facts, blocks))
    }

    /**
     * 按仲裁表排出所有「够格上屏」的块，靠前的更重要。
     *
     * 顺序就是 `docs/smart-widget.md` §3.1：打卡窗口关了却没刷上 → 两小时内截止的待办 →
     * 待入馆签到 → 当前课 → 六小时内的待办 → 中途返回 → 该出发了 → 下一节 → 饭点 →
     * 课表变动 → 空档期的座位 → 三天内考试 → 放假/没课 → 余额兜底。
     *
     * 每个模块最多出现一次；同一件事不会既占块又当提示。
     */
    fun candidates(facts: SmartFacts): List<SmartBlock> {
        val now = facts.nowMinute
        // 自建日程和真课重叠时先显示真课：要刷卡的是它
        val current = facts.courses.filter { now >= it.startMinute - CLASS_LEAD_MIN && now < it.endMinute }
            .let { live -> live.firstOrNull { it.startSection > 0 } ?: live.firstOrNull() }
        val next = facts.courses.firstOrNull { it.startMinute > now }
        val todo = earliestTodo(facts)
        val todoLeft = todo?.let { minutesLeft(facts, it) } ?: Int.MAX_VALUE
        val outcome = current?.let { attendanceOf(facts, it) }
        val out = mutableListOf<SmartBlock>()

        addUrgentBlocks(out, facts, current, outcome, todo, todoLeft)
        addScheduledBlocks(out, facts, current, outcome, todo, todoLeft, next)
        addContextBlocks(out, facts, now)
        if (out.isEmpty()) out += balanceBlock(facts)

        // 一个模块只占一个块（保留最先出现、也就是更重要的那个）；顺手挂上它自己的快捷键。
        return out.distinctBy { it.module }.map { it.copy(keys = keysOf(it, facts)) }
    }

    /** 最先截止的待办。已经逾期的排在没过期的后面，不然一条逾期的会一直挡着快截止的那条。 */
    private fun earliestTodo(facts: SmartFacts): InboxItem? {
        val (overdue, pending) = facts.todos.partition { it.expiresAt in 1..facts.nowMs }
        return pending.ifEmpty { overdue }.minByOrNull { it.expiresAt.takeIf { e -> e > 0 } ?: Long.MAX_VALUE }
    }

    private fun addUrgentBlocks(
        out: MutableList<SmartBlock>,
        facts: SmartFacts,
        current: WidgetCourse?,
        outcome: AttendanceOutcome?,
        todo: InboxItem?,
        todoLeft: Int,
    ) {
        // 1 打卡窗口已关而且本机没记录：唯一一个 P0 的「此刻不做就出事」。
        if (current != null && outcome != null && outcome.closed && !outcome.recorded && !outcome.swiped) {
            out += classBlock(facts, current, outcome).copy(rank = SmartRank.P0)
        }
        // 2 两小时内截止的待办：过期即作废。
        if (todo != null && todoLeft in 0..TODO_P0_MIN) {
            out += todoBlock(facts, todo).copy(rank = SmartRank.P0)
        }
        // 3 座位「待入馆签到」：硬窗口，丢了就是丢了 —— 排在课前面。
        facts.library?.takeIf { it.active && it.has("入馆签到") }?.let { out += libraryBlock(facts, it) } // l10n-ignore
    }

    private fun addScheduledBlocks(
        out: MutableList<SmartBlock>,
        facts: SmartFacts,
        current: WidgetCourse?,
        outcome: AttendanceOutcome?,
        todo: InboxItem?,
        todoLeft: Int,
        next: WidgetCourse?,
    ) {
        // 4 当前课进行中（含课前二十分钟）。
        if (current != null && outcome != null) out += classBlock(facts, current, outcome)
        // 5 六小时内截止的待办。
        if (todo != null && todoLeft in 0..TODO_P1_MIN) out += todoBlock(facts, todo)
        // 6 其它座位状态。
        facts.library?.takeIf { it.active }?.let { out += libraryBlock(facts, it) }
        // 7 / 8 下一节课：到了该出发的时刻就染黄，两小时内就占一块。
        if (next != null) addNextClassBlock(out, facts, next)
    }

    private fun addNextClassBlock(out: MutableList<SmartBlock>, facts: SmartFacts, next: WidgetCourse) {
        val lead = next.startMinute - facts.nowMinute
        val walk = facts.walkMinutesTo(next)
        if (walk != null && lead <= walk) {
            out += nextClassBlock(facts, next, walk, leaving = true)
        } else if (lead in 0..NEXT_CLASS_HORIZON_MIN) {
            out += nextClassBlock(facts, next, walk, leaving = false)
        }
    }

    private fun addContextBlocks(out: MutableList<SmartBlock>, facts: SmartFacts, now: Int) {
        // 9 饭点：有课时它只配当底部那条提示，所以按 P2 排（文档的「课 > 饭点」）。
        MEALS.firstOrNull { (_, start, end) -> now in start until end }?.let { (label, _, _) ->
            out += mealBlock(facts, label).copy(rank = SmartRank.P2)
        }
        // 10 课表变动：学校改课不通知，白跑一趟。
        facts.scheduleDiff?.takeIf { it.isNotBlank() }?.let { diff ->
            out += SmartBlock(
                module = SmartModule.SCHEDULE_DIFF,
                label = NavigationStrings.current.smartScheduleDiff,
                title = diff,
                rank = SmartRank.P1,
                anchor = now,
                route = AppRoute.Schedule,
            )
        }
        // 11 三天内有考试。
        facts.exam?.takeIf { it.daysLeft <= 3 }?.let { e ->
            out += SmartBlock(
                module = SmartModule.EXAM,
                label = NavigationStrings.current.smartExam,
                title = e.exam.courseName.ifBlank { NavigationStrings.current.smartExam },
                detail = examDetail(e),
                status = e.label,
                rank = SmartRank.P2,
                anchor = e.daysLeft,
                route = AppRoute.Schedule,
            )
        }
        // 12 放假 / 今天没课 / 今天的课上完了。
        val holiday = facts.holiday
        if (holiday != null || facts.courses.isEmpty() || facts.courses.all { it.endMinute <= now }) {
            out += holidayBlock(facts, holiday, balanceShown = out.any { it.module == SmartModule.CAMPUS_CARD })
        }
    }

    // ══════ 各模块的块 ══════

    /**
     * M1 这一堂课 + 考勤。
     *
     * 细节**随情境变**（§2.4 规则②）：课前要地点（得赶过去），上课中不要（人已经在里面了），
     * 换成「还剩多久」。
     */
    private fun classBlock(facts: SmartFacts, course: WidgetCourse, outcome: AttendanceOutcome): SmartBlock {
        val started = facts.nowMinute >= course.startMinute
        // 自建日程、系统日历没有节次，不说「上课」，也不给考勤入口
        val isClass = course.startSection > 0
        val label = when {
            started -> if (isClass) NavigationStrings.current.smartInClass else NavigationStrings.current.smartInProgress
            else -> {
                val mins = course.startMinute - facts.nowMinute
                if (isClass) NavigationStrings.current.smartStartsClassIn(mins) else NavigationStrings.current.smartStartsIn(mins)
            }
        }
        val detail = if (started) {
            NavigationStrings.current.smartRemainingMin((course.endMinute - facts.nowMinute).coerceAtLeast(1))
        } else {
            course.location.ifBlank { timeRange(course) }
        }
        // 第二行细节：上课时间区间（课前那行已经给了地点，上课中那行已经给了还剩多久）
        val detail2 = timeRange(course).takeIf { it.isNotBlank() && it != detail }
            ?: course.location.takeIf { it.isNotBlank() && it != detail }
        return SmartBlock(
            module = SmartModule.ATTENDANCE,
            label = label,
            title = course.name,
            detail = detail,
            detail2 = detail2,
            status = outcome.status.ifBlank { null },
            statusColor = outcome.color,
            evidence = outcome.evidence,
            meta = outcome.meta,
            rank = SmartRank.P1,
            anchor = course.startMinute,
            route = if (isClass) AppRoute.Attendance else AppRoute.Schedule,
        )
    }

    /** M2 下一节课 / 该出发了。课表是学期数据不用标时刻；步行是本地推算，写明「步行 X 分钟」。 */
    private fun nextClassBlock(
        facts: SmartFacts,
        course: WidgetCourse,
        walk: Int?,
        leaving: Boolean,
    ): SmartBlock = SmartBlock(
        module = SmartModule.NEXT_CLASS,
        label = NavigationStrings.current.smartNextClassAt(minuteOfDayText(course.startMinute)),
        title = course.name,
        detail = course.location.ifBlank { timeRange(course) },
        status = if (leaving && walk != null) NavigationStrings.current.smartTimeToLeaveWalk(walk) else null,
        statusColor = if (leaving) COLOR_LATE else null,
        evidence = if (leaving) SmartEvidence.INFERRED else SmartEvidence.RECORDED,
        meta = if (leaving) NavigationStrings.current.smartWalkEstimatedMeta else null,
        rank = SmartRank.P1,
        anchor = course.startMinute,
        route = AppRoute.Schedule,
    )

    /**
     * M3 校园卡。饭点与兜底用的是同一个块，**route 一律是校园卡页**，键一律是「付款码」——
     * 块的文字点开就是校园卡，再放一颗「校园卡」图标就是重复入口（这条是真机反馈踩过的）。
     */
    private fun mealBlock(facts: SmartFacts, label: String): SmartBlock = SmartBlock(
        module = SmartModule.CAMPUS_CARD,
        label = label,
        title = facts.balance ?: "--",
        detail = facts.todaySpend?.let { NavigationStrings.current.smartTodaySpend(it) },
        detail2 = facts.balanceClock?.let { NavigationStrings.current.smartUpdatedAt(it) },
        rank = SmartRank.P1,
        anchor = facts.nowMinute,
        route = AppRoute.CampusCard,
    )

    /** 兜底：课上完了 / 没课可报时，报余额。 */
    private fun balanceBlock(facts: SmartFacts): SmartBlock = SmartBlock(
        module = SmartModule.CAMPUS_CARD,
        label = NavigationStrings.current.smartCampusCard,
        title = facts.balance ?: NavigationStrings.current.smartBalanceUnsynced,
        detail = facts.balanceClock?.let { NavigationStrings.current.smartUpdatedAt(it) },
        detail2 = facts.todaySpend?.let { NavigationStrings.current.smartTodaySpend(it) },
        rank = SmartRank.P2,
        anchor = facts.nowMinute,
        route = AppRoute.CampusCard,
    )

    /** M4 待办。 */
    private fun todoBlock(facts: SmartFacts, todo: InboxItem): SmartBlock {
        val left = minutesLeft(facts, todo)
        return SmartBlock(
            module = SmartModule.TODO,
            label = if (left <= TODO_P0_MIN) NavigationStrings.current.smartTodoDueSoon else NavigationStrings.current.smartTodo,
            title = todo.title.ifBlank { todo.source.ifBlank { NavigationStrings.current.smartTodo } },
            detail = todo.source.ifBlank { null },
            // 状态已经写了「还有多久」，第二行给「截止时刻」这类补充事实
            detail2 = if (todo.expiresAt > 0L && left < 24 * 60) {
                NavigationStrings.current.smartDueAt(minuteOfDayText(facts.minuteOf(todo.expiresAt)))
            } else {
                null
            },
            status = deadlineText(facts, todo),
            statusColor = if (left <= TODO_P0_MIN) COLOR_ABSENT else null,
            rank = if (left <= TODO_P0_MIN) SmartRank.P0 else SmartRank.P1,
            anchor = deadlineMinute(facts, todo),
            route = routeOf(todo),
        )
    }

    /** M5 图书馆：只报**查到过的事实**（座位号 + 区域 + 状态），并说清是何时查到的。 */
    private fun libraryBlock(facts: SmartFacts, lib: LibrarySeatFact): SmartBlock = SmartBlock(
        module = SmartModule.LIBRARY,
        label = NavigationStrings.current.smartLibrary,
        title = NavigationStrings.current.smartSeat(lib.seat),
        detail = lib.area.ifBlank { null },
        detail2 = lib.actions.takeIf { it.isNotEmpty() }?.let { NavigationStrings.current.smartActionAvailable(it.first()) },
        status = lib.status.ifBlank { null },
        statusColor = when (lib.status) {
            "使用中" -> COLOR_NORMAL // l10n-ignore
            "已预约", "暂离" -> COLOR_LATE // l10n-ignore
            else -> COLOR_PENDING
        },
        evidence = SmartEvidence.OBSERVED,
        meta = lib.at.takeIf { it > 0L }?.let { NavigationStrings.current.smartLastCheckedAt(minuteOfDayText(facts.minuteOf(it))) },
        rank = SmartRank.P1,
        anchor = facts.minuteOf(lib.at),
        route = AppRoute.Library,
    )

    /**
     * M8 放假 / 今天没课 / 今天的课上完了：三种都是「今天没事」，说法必须分开。
     * 后两种先报下一节课；没有下一节、且卡上还没有校园卡块时才报余额——同一个金额不出现两次。
     */
    private fun holidayBlock(facts: SmartFacts, holiday: String?, balanceShown: Boolean): SmartBlock {
        val idle = if (facts.courses.isEmpty()) NavigationStrings.current.smartNoClassToday else NavigationStrings.current.smartClassesDoneToday
        val next = facts.nextClass
        val (label, title, detail, route) = when {
            holiday != null ->
                Four(NavigationStrings.current.smartHoliday, holiday, next?.let { NavigationStrings.current.smartNextClassName(it.first) } ?: NavigationStrings.current.smartNoClassHoliday, AppRoute.SchoolCalendar)
            next != null ->
                Four(idle, next.first, next.second, AppRoute.Schedule)
            // 课表还没同步：说不准有没有课，不说「近两周都没有课」；余额已在卡上就不再报
            !facts.scheduleSynced && balanceShown ->
                Four(idle, NavigationStrings.current.smartScheduleUnsynced, NavigationStrings.current.smartOpenAppSyncSchedule, AppRoute.Schedule)
            !facts.scheduleSynced ->
                Four(idle, facts.balance ?: NavigationStrings.current.smartBalanceUnsynced, NavigationStrings.current.smartOpenAppSyncSchedule, AppRoute.CampusCard)
            !balanceShown ->
                Four(idle, facts.balance ?: NavigationStrings.current.smartBalanceUnsynced, NavigationStrings.current.smartNoClassesTwoWeeks, AppRoute.CampusCard)
            else ->
                Four(idle, NavigationStrings.current.smartNoClassesTwoWeeksShort, "", AppRoute.Schedule)
        }
        return SmartBlock(
            module = SmartModule.HOLIDAY,
            label = label,
            title = title,
            detail = detail.ifEmpty { null },
            rank = SmartRank.P2,
            anchor = facts.nowMinute,
            route = route,
        )
    }

    private data class Four(
        val label: String,
        val title: String,
        val detail: String,
        val route: AppRoute,
    )

    // ══════ 底部的次要提示 ══════

    /**
     * 卡片最底下那一条：**只写最短的事实**（地点 + 数字），不与块同源。
     *
     * 位置是「底部条里、刷新图标左边」——那里本来就是空白，正好用来把卡片填满，
     * 而不是像以前那样在块和底栏之间留一大片空。
     *
     * 按级排、级内按时间早的排；真正能放几条由布局按宽度定（[SmartLayout.plan]）。
     */
    fun hints(facts: SmartFacts, blocks: List<SmartBlock>): List<SmartHint> {
        val used = blocks.map { it.module }.toSet()
        val out = mutableListOf<SmartHint>()
        addTodoHint(out, facts, used)
        addLibraryHint(out, facts, used)
        addExamHint(out, facts, used)
        addBalanceHint(out, facts, blocks, used)
        facts.notice?.takeIf { SmartModule.NOTICE !in used }?.let {
            out += SmartHint(SmartModule.NOTICE, it)
        }
        return out.sortedBy { it.module.ordinal }.take(3)
    }

    private fun addTodoHint(out: MutableList<SmartHint>, facts: SmartFacts, used: Set<SmartModule>) {
        if (SmartModule.TODO in used) return
        earliestTodo(facts)?.let { out += SmartHint(SmartModule.TODO, deadlineText(facts, it) ?: it.title) }
    }

    private fun addLibraryHint(out: MutableList<SmartHint>, facts: SmartFacts, used: Set<SmartModule>) {
        if (SmartModule.LIBRARY in used) return
        facts.library?.takeIf { it.active }?.let { out += SmartHint(SmartModule.LIBRARY, NavigationStrings.current.smartSeat(it.seat)) }
    }

    private fun addExamHint(out: MutableList<SmartHint>, facts: SmartFacts, used: Set<SmartModule>) {
        if (SmartModule.EXAM in used) return
        facts.exam?.takeIf { it.daysLeft <= 7 }?.let {
            val text = if (it.daysLeft == 0) NavigationStrings.current.smartExamToday else NavigationStrings.current.smartExamDaysLeft(it.daysLeft)
            out += SmartHint(SmartModule.EXAM, text)
        }
    }

    private fun addBalanceHint(
        out: MutableList<SmartHint>,
        facts: SmartFacts,
        blocks: List<SmartBlock>,
        used: Set<SmartModule>,
    ) {
        // 「今天没事」那块兜底报了余额时，提示行不再报一遍
        if (SmartModule.CAMPUS_CARD in used || blocks.any { it.title == facts.balance }) return
        facts.balance?.let { out += SmartHint(SmartModule.CAMPUS_CARD, NavigationStrings.current.smartBalanceHint(it)) }
    }

    // ══════ 块里的快捷键 ══════

    /**
     * 一个块里的键：**只放这个块到不了的地方，或一个动作**。
     *
     * 一条结构性保证写在最后：**任何导航键都不许指向这个块自己打开的那个页面** ——
     * 那正是「点文字能到、还多摆一个图标」的重复入口。以前靠约定，现在靠这行过滤。
     *
     * 最多两个（块内那一行只排得下两个 18dp 图标 + 间距）。刷新不在这里 —— 它在底部条右侧。
     */
    fun keysOf(block: SmartBlock, facts: SmartFacts): List<SmartKey> =
        rawKeysOf(block, facts).filterNot { it is NavKey && it.route == block.route }

    private fun rawKeysOf(block: SmartBlock, facts: SmartFacts): List<SmartKey> = when (block.module) {
        SmartModule.ATTENDANCE -> listOf(NavKey(SmartKeyKind.QR, NavigationStrings.current.smartKeyQr, AppRoute.QrScan))
        SmartModule.NEXT_CLASS -> listOf(NavKey(SmartKeyKind.ATTENDANCE, NavigationStrings.current.smartKeyAttendance, AppRoute.Attendance))
        SmartModule.TODO -> todoKeys(block.route)
        SmartModule.LIBRARY -> libraryKeys(facts.library)
        SmartModule.CAMPUS_CARD -> listOf(NavKey(SmartKeyKind.PAYMENT, NavigationStrings.current.smartKeyPayment, AppRoute.PaymentCode))
        SmartModule.HOLIDAY -> holidayKeys(block.route)
        SmartModule.EXAM, SmartModule.SCHEDULE_DIFF, SmartModule.NOTICE -> emptyList()
    }

    private fun todoKeys(route: AppRoute): List<SmartKey> =
        if (route == AppRoute.Inbox) emptyList() else listOf(NavKey(SmartKeyKind.INBOX, NavigationStrings.current.smartKeyInbox, AppRoute.Inbox))

    private fun holidayKeys(route: AppRoute): List<SmartKey> = when (route) {
        AppRoute.SchoolCalendar -> listOf(NavKey(SmartKeyKind.CALENDAR, NavigationStrings.current.smartKeySchedule, AppRoute.Schedule))
        AppRoute.CampusCard -> listOf(NavKey(SmartKeyKind.PAYMENT, NavigationStrings.current.smartKeyPayment, AppRoute.PaymentCode))
        else -> emptyList()
    }

    /**
     * 图书馆那个块的键：**动作键只能执行「预约当前真的有这个按钮」的那个动作**。
     *
     * 按钮集合来自最近一次查到的 `actionUrls.keys`（落盘见 `LibrarySeatStore`），
     * 查不到就不出现 —— 绝不写死一个学校那边已经没了的按钮。
     */
    private fun libraryKeys(lib: LibrarySeatFact?): List<SmartKey> {
        val fact = lib ?: return emptyList()
        if (!fact.active) return listOf(NavKey(SmartKeyKind.QR, NavigationStrings.current.smartKeyQr, AppRoute.QrScan))
        val first = SEAT_ACTION_ORDER.firstOrNull { fact.has(it) } ?: return emptyList()
        val keys = mutableListOf<SmartKey>(seatKey(first))
        if (first != "取消预约" && fact.has("取消预约")) keys += seatKey("取消预约") // l10n-ignore
        return keys
    }

    private fun seatKey(action: String): SmartKey = SeatKey(
        kind = when (action) {
            "入馆签到" -> SmartKeyKind.CHECKIN // l10n-ignore
            "中途离开" -> SmartKeyKind.LEAVE // l10n-ignore
            "中途返回" -> SmartKeyKind.RETURN // l10n-ignore
            else -> SmartKeyKind.CANCEL
        },
        label = action,
        action = action,
    )

    // ══════ 考勤结论 ══════

    /** 本堂考勤的结论 + 它是什么时候的事实。 */
    data class AttendanceOutcome(
        val status: String,
        val color: Int,
        val evidence: SmartEvidence,
        val meta: String?,
        /** 学校已经写下结论（正常/迟到/缺勤/请假）：这条不会再变了。 */
        val recorded: Boolean = false,
        /** 本机见到刷了卡，只是学校还没结算。 */
        val swiped: Boolean = false,
        /** 官方打卡窗口已经关了（`XjtuTime` 的 `attendanceEnd`）。 */
        val closed: Boolean = false,
    )

    /**
     * 这节课的考勤：一句话 + 该染的颜色 + **这条结论的依据**。
     *
     * 四条来源，优先级就是它们可信的程度：
     * 1. 学校写下的记录（[SmartEvidence.RECORDED]）——照实报，不标时刻；
     * 2. 本机见到的刷卡（[SmartEvidence.OBSERVED]）——「已刷卡 · 待结算」，标**刷卡时刻**；
     * 3. 窗口还没关（[SmartEvidence.INFERRED]）——「待考勤」，标查证时刻；
     * 4. 窗口已关且没记录——只说查到的事实「未查到刷卡」，标查证时刻；迟到没迟到由学校判。
     *    刚查过是 [SmartEvidence.VERIFIED]，太久没查是 [SmartEvidence.STALE]，没查过是 [SmartEvidence.INFERRED]。
     *
     * 学校标了「不考勤」的课和自建日程一样，不写考勤状态。
     *
     * 找记录用日期 + 节次 + 课程号，**不用周次**：两套系统的周次起始日未必同一天，
     * 差一天就整体错一周（见 `SlotAttendanceMarks.recordAt`）。
     */
    fun attendanceOf(facts: SmartFacts, course: WidgetCourse): AttendanceOutcome {
        recordedOutcome(facts, course)?.let { return it }
        if (!needsAttendance(facts, course)) return AttendanceOutcome(status = "", color = COLOR_PENDING, evidence = SmartEvidence.RECORDED, meta = null)
        swipedOutcome(facts, course)?.let { return it }
        val closed = facts.nowMinute >= attendanceEndMinute(course)
        if (!closed) {
            return AttendanceOutcome(
                status = NavigationStrings.current.smartAttendancePending,
                color = COLOR_PENDING,
                evidence = SmartEvidence.INFERRED,
                meta = freshness(facts),
                closed = false,
            )
        }
        return closedUnrecordedOutcome(facts)
    }

    /** 这节要不要考勤：自建日程、系统日历没有节次，不考勤；学校标了「不考勤」的课也不。 */
    private fun needsAttendance(facts: SmartFacts, course: WidgetCourse): Boolean =
        course.startSection > 0 &&
            facts.exempt?.recordAt(facts.date, course.startSection, course.endSection, course.name, course.courseCode) == null

    private fun recordedOutcome(facts: SmartFacts, course: WidgetCourse): AttendanceOutcome? {
        val record = facts.attendance
            ?.takeIf { course.startSection > 0 && facts.date.isNotBlank() }
            ?.recordAt(facts.date, course.startSection, course.endSection, course.name, course.courseCode)
            ?: return null
        val (text, color) = when (record.status) {
            WaterType.NORMAL -> NavigationStrings.current.smartAttendanceNormal to COLOR_NORMAL
            WaterType.LATE -> NavigationStrings.current.smartAttendanceLate to COLOR_LATE
            WaterType.ABSENCE -> NavigationStrings.current.smartAttendanceAbsent to COLOR_ABSENT
            WaterType.LEAVE -> NavigationStrings.current.smartAttendanceLeave to COLOR_LEAVE
            WaterType.UNKNOWN -> NavigationStrings.current.smartAttendanceUnknown to COLOR_LEAVE
        }
        return AttendanceOutcome(text, color, SmartEvidence.RECORDED, meta = null, recorded = true)
    }

    private fun swipedOutcome(facts: SmartFacts, course: WidgetCourse): AttendanceOutcome? {
        val swipe = facts.swipe?.takeIf {
            it.minuteOfDay >= course.startMinute - SWIPE_WINDOW_BEFORE_MIN && it.minuteOfDay <= course.endMinute
        } ?: return null
        return AttendanceOutcome(
            status = NavigationStrings.current.smartAttendanceSwipedPending,
            color = COLOR_NORMAL,
            evidence = SmartEvidence.OBSERVED,
            meta = NavigationStrings.current.smartAttendanceSwipedAt(swipe.clock),
            swiped = true,
        )
    }

    private fun closedUnrecordedOutcome(facts: SmartFacts): AttendanceOutcome {
        val ago = facts.checkedAgoMin
        val at = facts.checkedAtClock ?: clockAgo(facts, ago ?: 0)
        return when {
            ago == null -> AttendanceOutcome(NavigationStrings.current.smartAttendanceUnchecked, COLOR_LATE, SmartEvidence.INFERRED, meta = null, closed = true)
            ago <= VERIFY_WINDOW_MIN -> AttendanceOutcome(NavigationStrings.current.smartAttendanceNotFound, COLOR_LATE, SmartEvidence.VERIFIED, at, closed = true)
            else -> AttendanceOutcome(NavigationStrings.current.smartAttendanceNotFound, COLOR_LATE, SmartEvidence.STALE, at, closed = true)
        }
    }

    /**
     * 官方打卡窗口关掉的时刻（距 00:00 的分钟）。
     *
     * 取值来自 [XjtuTime] 的 `attendanceEnd`，不是自己写死的 `start + 5`：核对过全部 11 节 ×
     * 冬夏两套表，`attendanceEnd` 恒等于上课时刻 + 5 分钟，正好对上旧的魔数 ——
     * 但学校真改了作息，卡片应当跟着那张表走。
     */
    fun attendanceEndMinute(course: WidgetCourse): Int {
        val t = XjtuTime.getClassTime(course.startSection)?.attendanceEnd
        return if (t != null) t.hour * 60 + t.minute else course.startMinute + 5
    }

    // ══════ 什么时候该联网 ══════

    /** 这一屏要不要在后台问一次学校。 */
    enum class CheckKind {
        /** 不用问：没有课，或者本堂该问的都问过了。 */
        NONE,

        /** **欠查**：本堂课的 Q1/Q2 已经到点，但上次问到的东西比它早 —— 立刻补一次。 */
        DUE,

        /** 保鲜：屏幕上写着「未查到刷卡」，而它已经超过 [VERIFY_WINDOW_MIN] 分钟。 */
        REFRESH,
    }

    /**
     * 判「此刻这一屏还欠不欠一次查询」。
     *
     * 一节课两个点（上课时刻 Q1、打卡窗口关 Q2），**一节课最多两次，没课一次都没有**。
     * 判据不是「隔多久查一次」，而是「这个点该问的东西，我手上有没有」：
     *
     * - Q2 到了但 `lastCheckAt` 比它早 ⇒ 手上那份是窗口关之前的事实，**必须补**；
     * - 闹钟会失约（关机、省电推迟），所以这个判断要在**每次重画**时都做一遍 ——
     *   即使一个闹钟都没响过，用户看一眼卡片也会把结论查清楚。
     */
    fun checkNeeded(facts: SmartFacts): CheckKind {
        val now = facts.nowMinute
        // 自建日程和不考勤的课不用查；和它们重叠的课照样要查
        val current = facts.courses.firstOrNull { now >= it.startMinute - CLASS_LEAD_MIN && now < it.endMinute && needsAttendance(facts, it) }
            ?: return CheckKind.NONE
        val dueMinutes = listOf(current.startMinute, attendanceEndMinute(current)).filter { now >= it }
        val latestDue = dueMinutes.maxOrNull()
        if (latestDue != null) {
            val dayStartMs = facts.nowMs - now * 60_000L
            val dueMs = dayStartMs + latestDue * 60_000L
            val last = facts.lastCheckAtMs
            if (last == null || last < dueMs) return CheckKind.DUE
        }
        val outcome = attendanceOf(facts, current)
        val age = facts.checkedAgoMin ?: Int.MAX_VALUE
        val inferred = outcome.evidence == SmartEvidence.VERIFIED ||
            outcome.evidence == SmartEvidence.STALE ||
            (outcome.evidence == SmartEvidence.INFERRED && outcome.closed)
        return if (inferred && age > VERIFY_WINDOW_MIN) CheckKind.REFRESH else CheckKind.NONE
    }

    // ══════ 小工具 ══════

    private fun minutesLeft(facts: SmartFacts, todo: InboxItem): Int =
        if (todo.expiresAt <= 0L) Int.MAX_VALUE else ((todo.expiresAt - facts.nowMs) / 60_000L).toInt()

    private fun deadlineMinute(facts: SmartFacts, todo: InboxItem): Int =
        if (todo.expiresAt <= 0L) 24 * 60 else facts.minuteOf(todo.expiresAt)

    /**
     * 待办的截止距离，写成一句能被立刻看懂的话。
     *
     * 一小时以内给分钟（「还有 20 分钟」比「21:00 截止」更催人），当天给时刻，跨天给日期；过了截止报逾期多久，和收纳列表同一套措辞。
     * 没有截止时间的，自建待办照实说没设；学校和各系统的待办改不了截止，返回 null 不写。
     */
    fun deadlineText(facts: SmartFacts, todo: InboxItem): String? {
        if (todo.expiresAt <= 0L) return NavigationStrings.current.smartDeadlineNone.takeIf { todo.category == InboxCategories.SELF }
        val left = minutesLeft(facts, todo)
        return when {
            left <= 0 -> InboxRules.overdueText(-left * 60_000L)
            left < 60 -> NavigationStrings.current.smartDeadlineMinutesLeft(left)
            left < 24 * 60 -> NavigationStrings.current.smartDueAt(minuteOfDayText(facts.minuteOf(todo.expiresAt)))
            else -> NavigationStrings.current.smartDeadlineDaysLeft(left / (24 * 60))
        }
    }

    private fun examDetail(e: com.xjtu.toolbox.schedule.ExamCountdown.Next): String {
        val date = "${e.date.month.ordinal + 1}/${e.date.day}"
        val time = e.exam.examTime.substringBefore('-').substringBefore('~').substringBefore('至').trim()
        return listOf(date, time).filter { it.isNotBlank() }.joinToString(" ")
    }

    /** 待办的落点：学校那一条自己的路由；没有就退到收纳。 */
    private fun routeOf(todo: InboxItem?): AppRoute =
        todo?.route?.takeIf { it.isNotBlank() }?.let { com.xjtu.toolbox.nav.appRouteOf(it) } ?: AppRoute.Inbox

    private fun freshness(facts: SmartFacts): String {
        val ago = facts.checkedAgoMin ?: return NavigationStrings.current.smartFreshnessNever
        return if (ago <= 0) NavigationStrings.current.smartFreshnessJustNow else NavigationStrings.current.smartFreshnessAgo(ago)
    }

    private fun clockAgo(facts: SmartFacts, ago: Int): String =
        minuteOfDayText(((facts.nowMinute - ago) % 1440 + 1440) % 1440)

    private fun timeRange(c: WidgetCourse): String =
        "${minuteOfDayText(c.startMinute)}–${minuteOfDayText(c.endMinute)}".takeIf { c.startMinute != c.endMinute }.orEmpty()
}

/**
 * 「从上一节课的楼走到下一节课的楼要几分钟」，用打包在应用里的 OSM 简图（`CampusMaps`）本地算，
 * 零联网、零请求。算不出来（楼名对不上 OSM）返回 null —— 那就**不写步行时间**，绝不编一个数字。
 */
fun SmartFacts.walkMinutesTo(course: WidgetCourse): Int? {
    if (course.location.isBlank()) return null
    val from = courses.filter { it.endMinute <= nowMinute }.maxByOrNull { it.endMinute } ?: return null
    if (from.location.isBlank()) return null
    if (from.location == course.location) return 0
    val a = com.xjtu.toolbox.campusmap.CampusMaps.find(from.location)?.second ?: return null
    val b = com.xjtu.toolbox.campusmap.CampusMaps.find(course.location)?.second ?: return null
    return com.xjtu.toolbox.campusmap.CampusMaps.walkMinutes(a, b)
}
