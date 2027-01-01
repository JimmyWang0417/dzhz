package com.xjtu.toolbox.home

import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinLevel
import com.xjtu.toolbox.emptyroom.StudySeat
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HomeHeadlineTest {
    private val now = LocalDateTime(2026, 10, 12, 10, 0)
    private val course = HomeNextUp(
        icon = HomeHero.EMPTY_ICON, title = "大学物理", timeLabel = "14:00",
        startAt = LocalDateTime(2026, 10, 12, 14, 0), detail = "主楼 A-201",
    )
    private val nothing = HomeNextUp(icon = HomeHero.EMPTY_ICON, title = HomeHero.NOTHING_TITLE)

    private fun todo(id: String, at: LocalDateTime? = null) = InboxItem(
        id = id, category = "todo.lms", source = "思源学堂", title = id,
        expiresAt = at?.toInstant(CampusTimeZone)?.toEpochMilliseconds() ?: 0L,
    )

    private fun exam(at: LocalDateTime, clock: Boolean = true) =
        HomeExam("线性代数", at, clock, "还有几天", "主楼B-205 · 座 37")

    private fun notice(id: String, level: BulletinLevel = BulletinLevel.INFO) =
        Bulletin(id = id, level = level, title = id, body = "", mustAck = false, block = false)

    private fun of(
        scheduled: HomeNextUp? = course,
        todos: List<InboxItem> = emptyList(),
        exam: HomeExam? = null,
        notices: List<Bulletin> = emptyList(),
        hint: String? = null,
        tip: Boolean = true,
        seat: StudySeat? = null,
        ask: HeadItem.AskName? = null,
        care: CareKind? = null,
    ) = HomeHeadlines.of(scheduled, todos, exam, notices, hint, tip, now, seat, ask, care)

    /** 今天标的教室，[until] 是下一节有课的时刻。 */
    private fun seat(until: Int?, date: String = "2026-10-12", known: Boolean = true) =
        StudySeat("主楼A-101", date, scheduleKnown = known, untilMinute = until)

    @Test
    fun `关心的话让着要紧的事，排在饭点推荐前面`() {
        assertEquals(CareKind.DINNER, (of(hint = "午饭去哪", care = CareKind.DINNER).line as? HeadItem.Hint)?.care)
        assertIs<HeadItem.Todo>(of(todos = listOf(todo("今晚交", LocalDateTime(2026, 10, 12, 23, 59))), care = CareKind.DINNER).line)
        assertIs<HeadItem.Notice>(of(notices = listOf(notice("停电", BulletinLevel.CRITICAL)), care = CareKind.DINNER).line)
    }

    @Test
    fun `大卡给最先到的那一件`() {
        assertEquals("大学物理", of(todos = listOf(todo("晚上交", LocalDateTime(2026, 10, 12, 23, 59)))).lead?.title)
        assertEquals("中午交", of(todos = listOf(todo("中午交", LocalDateTime(2026, 10, 12, 12, 0)))).lead?.title)
        val byExam = of(todos = listOf(todo("中午交", LocalDateTime(2026, 10, 12, 12, 0))), exam = exam(LocalDateTime(2026, 10, 12, 11, 0)))
        assertEquals("线性代数", byExam.lead?.title)
        assertEquals("主楼B-205 · 座 37", byExam.lead?.detail)
        assertEquals("开考", byExam.lead?.timeCaption)
    }

    @Test
    fun `问称呼让着待办、考试和重要公告，排在普通公告和小贴士前面`() {
        val ask = HeadItem.AskName("建国")
        assertEquals(ask, of(ask = ask).line)
        assertEquals(ask, of(ask = ask, notices = listOf(notice("普通"))).line)
        assertIs<HeadItem.Notice>(of(ask = ask, notices = listOf(notice("重要", BulletinLevel.CRITICAL))).line)
        assertIs<HeadItem.Todo>(of(ask = ask, todos = listOf(todo("下周交", LocalDateTime(2026, 10, 19, 12, 0)))).line)
        assertIs<HeadItem.Exam>(of(ask = ask, exam = exam(LocalDateTime(2026, 10, 20, 9, 0))).line)
    }

    @Test
    fun `考试上了大卡，开考时的天气写在下面那一行`() {
        val soon = exam(LocalDateTime(2026, 10, 12, 11, 0)).copy(weather = "开考时有雨，-2°")
        val head = of(exam = soon, hint = "食堂")
        assertEquals("主楼B-205 · 座 37", head.lead?.detail)
        assertEquals(HeadItem.Hint("开考时有雨，-2°"), head.line)
    }

    @Test
    fun `没截止的待办只有自己建的才说没设，学校的不提`() {
        fun note(item: InboxItem, at: LocalDateTime? = null) = HomeHeadlines.todoNote(HeadItem.Todo(item, at), now)
        val coupon = todo("有 2 张加餐券没领").copy(category = InboxCategories.COUPON, source = "加餐券")
        assertEquals("加餐券", note(coupon))
        assertEquals("加餐券 · 明天 23:59 截止", note(coupon, LocalDateTime(2026, 10, 13, 23, 59)))
        assertEquals("加餐券 · 已逾期", note(coupon, LocalDateTime(2026, 10, 12, 9, 0)))
        assertNull(note(coupon.copy(source = "")))
        assertEquals("我的待办 · 没设截止时间", note(coupon.copy(category = InboxCategories.SELF, source = "我的待办")))
    }

    @Test
    fun `自习的教室先有课就上大卡，点开去空闲教室`() {
        val lead = assertNotNull(of(seat = seat(12 * 60)).lead)
        assertEquals("主楼A-101", lead.title)
        assertEquals("12:00" to "有课", lead.timeLabel to lead.timeCaption)
        assertEquals("2小时后", lead.eta)
        assertEquals(AppRoute.EmptyRoom, lead.route)
        assertEquals("主楼A-101", of(nothing, seat = seat(16 * 60 + 10)).lead?.title, "自己没课时也显示")
    }

    @Test
    fun `自己的课、待办、考试更早时教室不占大卡`() {
        assertEquals("大学物理", of(seat = seat(16 * 60 + 10)).lead?.title)
        assertEquals("大学物理", of(seat = seat(14 * 60)).lead?.title, "同时开始也是自己的课")
        val noon = todo("中午交", LocalDateTime(2026, 10, 12, 11, 30))
        val byTodo = of(todos = listOf(noon), seat = seat(12 * 60))
        assertEquals("中午交", byTodo.lead?.title)
        assertEquals("线性代数", of(exam = exam(LocalDateTime(2026, 10, 12, 11, 0)), seat = seat(12 * 60)).lead?.title)
        // 教室占了大卡，待办照样在小行里，不会丢
        val bySeat = of(todos = listOf(noon), seat = seat(11 * 60 + 10))
        assertEquals("主楼A-101", bySeat.lead?.title)
        assertEquals("中午交", assertIs<HeadItem.Todo>(bySeat.line).item.id)
    }

    @Test
    fun `后面没课、没课表、过期的教室不显示，登录提示也不让`() {
        assertNull(of(nothing, seat = seat(null)).lead)
        assertNull(of(nothing, seat = seat(null, known = false)).lead)
        assertNull(of(nothing, seat = seat(10 * 60)).lead, "到点了")
        assertNull(of(nothing, seat = seat(12 * 60, date = "2026-10-11")).lead, "昨天标的")
        val missing = HomeNextUp(icon = HomeHero.MISSING_ICON, title = "课表还没同步")
        assertEquals("课表还没同步", of(missing, seat = seat(12 * 60)).lead?.title)
    }

    @Test
    fun `登录和同步提示不让，只有日期的考试不顶大卡`() {
        val missing = HomeNextUp(icon = HomeHero.MISSING_ICON, title = "课表还没同步")
        assertEquals("课表还没同步", of(missing, exam = exam(LocalDateTime(2026, 10, 12, 11, 0))).lead?.title)
        val dayOnly = of(nothing, exam = exam(LocalDateTime(2026, 10, 13, 0, 0), clock = false))
        assertNull(dayOnly.lead)
        assertIs<HeadItem.Exam>(dayOnly.line)
        assertEquals("线性代数", of(nothing, exam = exam(LocalDateTime(2026, 10, 20, 9, 0))).lead?.title)
    }

    @Test
    fun `上了大卡的不再出现在小行和件数里`() {
        val head = of(todos = listOf(todo("中午交", LocalDateTime(2026, 10, 12, 12, 0)), todo("晚上交", LocalDateTime(2026, 10, 12, 23, 59))))
        assertEquals("晚上交", assertIs<HeadItem.Todo>(head.line).item.id)
        assertEquals(0, head.more)
        assertEquals(1, head.rest.size)
    }

    @Test
    fun `小行按轻重挑一条，其余计入件数`() {
        val later = todo("周五交", LocalDateTime(2026, 10, 16, 12, 0))
        val tonight = todo("晚上交", LocalDateTime(2026, 10, 12, 23, 59))
        val critical = notice("重要", BulletinLevel.CRITICAL)
        val info = notice("普通")
        val all = of(todos = listOf(tonight, later), notices = listOf(info, critical), hint = "去食堂")
        assertEquals("重要", assertIs<HeadItem.Notice>(all.line).bulletin.id)
        assertEquals(3, all.more, "提示和小贴士不算件数")

        assertEquals("晚上交", assertIs<HeadItem.Todo>(of(todos = listOf(tonight, later), notices = listOf(info), hint = "去食堂").line).item.id)
        assertIs<HeadItem.Hint>(of(todos = listOf(later), notices = listOf(info), hint = "去食堂").line)
        assertEquals("周五交", assertIs<HeadItem.Todo>(of(todos = listOf(later), notices = listOf(info)).line).item.id)
        assertIs<HeadItem.Notice>(of(notices = listOf(info)).line)
        assertIs<HeadItem.Tip>(of().line)
        assertNull(of(tip = false).line)
    }

    @Test
    fun `没有安排时不占大卡，最要紧的那件自己当主角`() {
        val notice = of(nothing, todos = listOf(todo("没定时间")), notices = listOf(notice("重要", BulletinLevel.CRITICAL)))
        assertNull(notice.lead)
        assertEquals("重要", assertIs<HeadItem.Notice>(notice.line).bulletin.id)
        assertEquals(1, notice.more)
        assertIs<HeadItem.Todo>(of(nothing, todos = listOf(todo("没定时间"))).line)
        assertIs<HeadItem.Tip>(of(nothing).line)
        assertIs<HeadItem.Empty>(of(nothing, tip = false).line)
        assertNull(of(null, tip = false).line, "这一端不画下一项")
    }

    @Test
    fun `明天的考试排在顺带提示前面，更远的不排`() {
        assertIs<HeadItem.Exam>(of(exam = exam(LocalDateTime(2026, 10, 13, 9, 0)), hint = "去食堂").line)
        assertIs<HeadItem.Hint>(of(exam = exam(LocalDateTime(2026, 10, 14, 9, 0)), hint = "去食堂").line)
    }

    @Test
    fun `没有截止时间的待办排在最后，逾期的排最前`() {
        val head = of(todos = listOf(todo("随便", null), todo("逾期", LocalDateTime(2026, 10, 11, 9, 0)), todo("周五交", LocalDateTime(2026, 10, 16, 12, 0))))
        assertEquals(listOf("逾期", "周五交", "随便"), head.rest.map { assertIs<HeadItem.Todo>(it).item.id })
    }

    @Test
    fun `右侧时间的说法`() {
        assertEquals("今天 23:59", HomeHeadlines.whenText(LocalDateTime(2026, 10, 12, 23, 59), now))
        assertEquals("明天 08:05", HomeHeadlines.whenText(LocalDateTime(2026, 10, 13, 8, 5), now))
        assertEquals("周五", HomeHeadlines.whenText(LocalDateTime(2026, 10, 16, 12, 0), now))
        assertEquals("已逾期", HomeHeadlines.whenText(LocalDateTime(2026, 10, 12, 9, 0), now))
        assertNull(HomeHeadlines.whenText(null, now))
    }

    @Test
    fun `考试格落盘再读回来还是同一场`() {
        val exams = listOf(
            ExamItem("大学物理", examDate = "2026-10-15", examTime = "14:30-16:30", location = "东2-301", seatNumber = "7"),
            ExamItem("线性代数", examDate = "2026-10-17"),
        )
        val back = assertNotNull(assertNotNull(examStat(exams, now)).toExam())
        assertEquals("大学物理", back.title)
        assertEquals(LocalDateTime(2026, 10, 15, 14, 30), back.startAt)
        assertEquals("近 7 天 2 场", back.label)
        assertEquals("东2-301 · 座 7", back.place)

        val dayOnly = assertNotNull(assertNotNull(examStat(listOf(ExamItem("线性代数", examDate = "2026-10-17", location = "主楼")), now)).toExam())
        assertEquals(false, dayOnly.hasClock)
        assertEquals("主楼", dayOnly.place)
    }
}
