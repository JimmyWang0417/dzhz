package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinLevel
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.CUSTOM_COURSE_CODE_PREFIX
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.util.CampusTimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant

/** Hero 的两项本地推算（[HomeHero]）。 */
class HomeHeroTest {
    @Test
    fun mobileGreetingUsesCurrentIdentityOnly() {
        assertEquals("昵称", HomeHero.mobileGreetingName("昵称", "姓名", "id"))
        assertEquals("姓名", HomeHero.mobileGreetingName("  ", "姓名", "id"))
        assertEquals("id", HomeHero.mobileGreetingName(null, "", "id"))
        assertEquals("", HomeHero.mobileGreetingName(null, null, null))
    }


    /** 2026 秋季学期开学日：周一（教务下发的 XQKSRQ 就是周一）。 */
    private val termStart = LocalDate(2026, 9, 14)

    @Test
    fun `手机首页区分未登录、正在载入、缺课表和近期没有安排`() {
        val guest = HomeHero.mobilePlaceholder(loggedIn = false, loaded = false, scheduleMissing = true)
        assertEquals("登录后查看课表和余额", guest.title)
        assertEquals(HomeHero.LOGIN_ICON, guest.icon)
        assertNull(guest.route, "无路由的头卡会打开「我的」")
        assertEquals("正在读取今日安排…", HomeHero.mobilePlaceholder(true, false, true).title)
        val missing = HomeHero.mobilePlaceholder(true, true, true)
        assertEquals("课表还没同步", missing.title)
        assertEquals(AppRoute.Schedule, missing.route)
        val empty = HomeHero.mobilePlaceholder(true, true, false)
        assertEquals(HomeHero.NOTHING_TITLE, empty.title)
        assertEquals("问问小岱怎么安排", empty.detail)
        assertEquals("9月14日 星期一", HomeHero.mobileDateLabel(termStart))
        assertEquals("9月20日 星期日", HomeHero.mobileDateLabel(termStart.plusDays(6)))
    }

    @Test
    fun `手机首页过滤不可用入口并保留置顶顺序、空列表和开关`() {
        val preferences = SettingsStore(keyValueStore("mobile_home_test").apply { clear() })
        fun host() = object : MobileHomeHost(today = { termStart }, preferences = preferences) {
            override val audience = AccountType.UNDERGRADUATE
            override val weekNumber = 0
            override val openableRouteIds = setOf(AppRoute.EmptyRoom.id, AppRoute.CampusCard.id)
        }
        val first = host()
        assertEquals("", first.greetingName)
        assertEquals(listOf(AppRoute.CampusCard, AppRoute.EmptyRoom), first.quickRoutes)
        first.onQuickRoutesChange(listOf(AppRoute.EmptyRoom, AppRoute.PaymentCode, AppRoute.CampusCard))
        val reopened = host()
        assertEquals(listOf(AppRoute.EmptyRoom, AppRoute.CampusCard), reopened.quickRoutes)
        preferences.showQuickActions = false
        assertEquals(false, reopened.quickEditable)
        assertEquals(emptyList(), reopened.quickRoutes)
        preferences.showQuickActions = true
        assertEquals(listOf(AppRoute.EmptyRoom, AppRoute.CampusCard), reopened.quickRoutes)
        reopened.onQuickRoutesChange(emptyList())
        assertEquals(emptyList(), host().quickRoutes)
    }

    /** 高等数学：周一第 1-2 节、1-16 周、主楼A-101 —— 与 `:testkit` 的夹具同形。 */
    private val math = CourseItem(
        courseName = "高等数学（上）",
        teacher = "示例甲",
        location = "主楼A-101",
        weekBits = "1111111111111111",
        dayOfWeek = 1,
        startSection = 1,
        endSection = 2,
    )

    private fun custom(startMinute: Int, endMinute: Int, name: String = "自修", location: String = "图书馆") = CourseItem(
        courseName = name,
        location = location,
        weekBits = "1111111111111111",
        dayOfWeek = 1,
        startSection = 0,
        endSection = 0,
        courseCode = CUSTOM_COURSE_CODE_PREFIX + "self-study",
        startMinuteOfDay = startMinute,
        endMinuteOfDay = endMinute,
    )

    @Test
    fun mobileScheduleKeepsHolidaysAndTheScheduleRoute() {
        val now = LocalDateTime(2026, 9, 14, 7, 30)
        val selfStudy = custom(12 * 60, 13 * 60)
        val focus = HomeHero.mobileSchedule(
            courses = listOf(math, selfStudy),
            startOfTerm = termStart,
            today = now.date,
            holidayDates = setOf(now.date),
            now = now,
        )
        assertEquals(1, focus.weekNumber)
        assertEquals(true, focus.loaded)
        assertEquals(false, focus.missing)
        assertEquals("自修", focus.next?.title)
        assertEquals("12:00", focus.next?.timeLabel)
        assertEquals("至 13:00", focus.next?.timeCaption)
        assertEquals(AppRoute.Schedule, focus.next?.route)

        val missing = HomeHero.mobileSchedule(listOf(math), null, now.date, now = now)
        assertEquals(0, missing.weekNumber)
        assertEquals(true, missing.loaded)
        assertEquals(true, missing.missing)
        assertNull(missing.next)
    }

    @Test
    fun `今天那节课已经上过就跳到下周一`() {
        val next = HomeHero.find(
            courses = listOf(math),
            startOfTerm = termStart,
            now = LocalDateTime(2026, 10, 12, 10, 0),
        )
        assertEquals("高等数学（上）", next?.title)
        assertEquals("08:00", next?.timeLabel)
        assertEquals("至 09:50", next?.timeCaption, "第 2 节结束在 09:50（10 月是冬季作息）")
        assertEquals("6天22小时后", next?.eta)
        assertEquals("10月19日 · 主楼A-101", next?.detail, "今天那节已经过了 ⇒ 报的是下周一那节")
        assertEquals(LocalDateTime(2026, 10, 19, 8, 0), next?.startAt)
    }

    @Test
    fun `今天还没上的那节就是下一项`() {
        val next = HomeHero.find(
            courses = listOf(math),
            startOfTerm = termStart,
            now = LocalDateTime(2026, 10, 12, 7, 0),
        )
        assertEquals("08:00", next?.timeLabel)
        assertEquals("1小时后", next?.eta)
        assertEquals("主楼A-101", next?.detail, "当天不出日期前缀")
        assertEquals(LocalDateTime(2026, 10, 12, 8, 0), next?.startAt)
    }

    /** 放假停的是教务排的课；自建日程不受节假日表影响。 */
    @Test
    fun `节假日停教务的课，自建日程照常提醒`() {
        val holiday = setOf(LocalDate(2026, 10, 19))
        val apiOnly = HomeHero.find(
            courses = listOf(math),
            startOfTerm = termStart,
            holidayDates = holiday,
            now = LocalDateTime(2026, 10, 12, 10, 0),
        )
        assertEquals("10月26日 · 主楼A-101", apiOnly?.detail, "10-19 放假 ⇒ 教务的课顺延一周")

        val withCustom = HomeHero.find(
            courses = listOf(math, custom(startMinute = 630, endMinute = 660, name = "自修", location = "图书馆")),
            startOfTerm = termStart,
            holidayDates = holiday,
            now = LocalDateTime(2026, 10, 12, 11, 0),
        )
        assertEquals("自修", withCustom?.title, "自建日程在假日里照常，而且排在教务那节之后")
        assertEquals("10:30", withCustom?.timeLabel)
        assertEquals("至 11:00", withCustom?.timeCaption)
        assertEquals("10月19日 · 图书馆", withCustom?.detail)
    }

    @Test
    fun `一天里按开始时间排序`() {
        // 两条都在今天：教务 08:00、自建 10:30 ⇒ 早的那一条是下一项（与列表顺序无关）
        val next = HomeHero.find(
            courses = listOf(custom(startMinute = 630, endMinute = 660), math),
            startOfTerm = termStart,
            now = LocalDateTime(2026, 10, 12, 7, 0),
        )
        assertEquals("高等数学（上）", next?.title)
        assertEquals("08:00", next?.timeLabel)
        assertNull(
            HomeHero.find(
                courses = listOf(custom(startMinute = 630, endMinute = 660)),
                startOfTerm = termStart,
                now = LocalDateTime(2026, 10, 12, 11, 0),
                days = 1,
            ),
            "窗口只有今天，而今天那一条已经开始了",
        )
    }

    @Test
    fun `开学日期算不出来时返回 null —— 那不是「真没课」`() {
        assertNull(
            HomeHero.find(
                courses = listOf(math),
                startOfTerm = null,
                now = LocalDateTime(2026, 10, 12, 10, 0),
            )
        )
    }

    @Test
    fun `这两周真的都没课`() {
        assertNull(
            HomeHero.find(
                courses = listOf(math.copy(weekBits = "1000000000000000")),
                startOfTerm = termStart,
                now = LocalDateTime(2026, 10, 12, 10, 0),
            )
        )
    }

    private fun due(at: LocalDateTime, title: String = "交实验报告") = InboxItem(
        id = "todo",
        category = "todo",
        source = "思源学堂",
        title = title,
        expiresAt = at.toInstant(CampusTimeZone).toEpochMilliseconds(),
    )

    @Test
    fun `待办截止比下一节课早就顶上下一项`() {
        val now = LocalDateTime(2026, 10, 12, 7, 0)
        val course = HomeHero.find(listOf(math), termStart, now = now)
        val lead = HomeHero.dueLead(course, due(LocalDateTime(2026, 10, 12, 7, 30)), now)
        assertEquals("交实验报告", lead?.title)
        assertEquals("07:30", lead?.timeLabel)
        assertEquals("截止", lead?.timeCaption)
        assertEquals("30分钟后", lead?.eta)
        assertEquals("思源学堂", lead?.detail)
        assertEquals(AppRoute.Inbox, lead?.route)

        assertNull(HomeHero.dueLead(course, due(LocalDateTime(2026, 10, 12, 9, 0)), now), "截止在上课之后 ⇒ 课仍是下一项")
        assertNull(HomeHero.dueLead(course, due(LocalDateTime(2026, 10, 12, 6, 0)), now), "已经过了截止")
    }

    @Test
    fun `两周没有安排时让给两周内的待办`() {
        val now = LocalDateTime(2026, 10, 12, 10, 0)
        val empty = HomeNextUp(icon = HomeHero.EMPTY_ICON, title = HomeHero.NOTHING_TITLE)
        assertEquals("明天 截止", HomeHero.dueLead(empty, due(LocalDateTime(2026, 10, 13, 23, 59)), now)?.timeCaption)
        assertNull(HomeHero.dueLead(empty, due(LocalDateTime(2026, 11, 30, 12, 0)), now), "超出两周窗口")
        val missing = HomeNextUp(icon = HomeHero.MISSING_ICON, title = "课表还没同步")
        assertNull(HomeHero.dueLead(missing, due(LocalDateTime(2026, 10, 12, 11, 0)), now), "同步提示不让")
    }

    @Test
    fun `教学周只在 1 到 25 之间才算数`() {
        assertEquals(5, HomeHero.weekNumber(termStart, LocalDate(2026, 10, 12)))
        assertEquals(1, HomeHero.weekNumber(termStart, termStart))
        assertEquals(0, HomeHero.weekNumber(termStart, LocalDate(2026, 9, 7)), "开学前一周")
        assertEquals(0, HomeHero.weekNumber(termStart, LocalDate(2027, 5, 1)), "学期早已结束")
        assertEquals(0, HomeHero.weekNumber(null, LocalDate(2026, 10, 12)))
    }

    @Test
    fun `时分与倒计时的说法`() {
        assertEquals("08:00", HomeHero.clock(8 * 60))
        assertEquals("00:00", HomeHero.clock(-1))
        assertEquals("24:00", HomeHero.clock(24 * 60))
        assertEquals("即将开始", HomeHero.eta(0))
        assertEquals("30分钟后", HomeHero.eta(30))
        assertEquals("1小时后", HomeHero.eta(60))
        assertEquals("1小时30分钟后", HomeHero.eta(90))
        assertEquals("1天后", HomeHero.eta(24 * 60))
        assertEquals("6天22小时后", HomeHero.eta(6 * 24 * 60 + 22 * 60))
    }

    @Test
    fun `日期那一行按远近改说法`() {
        val today = LocalDate(2026, 10, 12)
        assertEquals("今天", HomeHero.dateLabel(today, today))
        assertEquals("明天", HomeHero.dateLabel(today.plusDays(1), today))
        assertEquals("后天", HomeHero.dateLabel(today.plusDays(2), today))
        assertEquals("周六", HomeHero.dateLabel(LocalDate(2026, 10, 17), today), "3..6 天说星期几")
        assertEquals("10月19日", HomeHero.dateLabel(today.plusDays(7), today))
    }

    @Test
    fun `重要与必须更新公告置顶，其余垫底且都保持原顺序`() {
        fun bulletin(id: String, level: BulletinLevel) = Bulletin(
            id = id,
            level = level,
            title = id,
            body = "",
            mustAck = false,
            block = false,
        )
        val (urgent, routine) = HomeHero.splitNotices(
            listOf(
                bulletin("info", BulletinLevel.INFO),
                bulletin("critical", BulletinLevel.CRITICAL),
                bulletin("warn", BulletinLevel.WARN),
                bulletin("force", BulletinLevel.FORCE_UPDATE),
                bulletin("update", BulletinLevel.UPDATE),
            ),
        )
        assertEquals(listOf("critical", "force"), urgent.map { it.id })
        assertEquals(listOf("info", "warn", "update"), routine.map { it.id })
    }

    private fun LocalDate.plusDays(days: Int): LocalDate =
        com.xjtu.toolbox.schedule.civilFromEpochDay(toEpochDays().toLong() + days)
}
