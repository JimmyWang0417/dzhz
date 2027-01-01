package com.xjtu.toolbox.notification

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.campusEpochMsOf
import kotlinx.datetime.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExamReminderPlanTest {
    private val prefs = keyValueStore("test_exam_reminder_plan")
    private val state = ReminderState(prefs)
    private val term = "2026-2027-1"

    private class Cache : ScheduleCacheStore {
        private val values = mutableMapOf<String, String>()
        override fun readJson(key: String, ttlMs: Long) = values[key]
        override fun writeJson(key: String, json: String) { values[key] = json }
        override fun readJsonStale(key: String) = values[key]
        override fun dropJson(key: String) { values.remove(key) }
        override fun ageMsOfJson(key: String): Long? = null
    }

    @BeforeTest
    fun setUp() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        prefs.clear()
    }

    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
        prefs.clear()
    }

    private fun exam(name: String, date: String, time: String, place: String = "主楼A-101") = ExamItem(name, name, date, time, place, "12")

    private fun at(text: String) = campusEpochMsOf(LocalDateTime.parse(text))

    private fun times(vararg exams: ExamItem) =
        ExamReminderPlan.rings(exams.toList()).map { campusDateTimeOf(it.at).toString() }

    private fun cacheOf(vararg exams: ExamItem, term: String = this.term) = Cache().also {
        ScheduleCache.writeCurrentTerm(it, term, confirmed = true)
        ScheduleCache.writeExams(it, term, exams.toList())
    }

    /** 像安卓那样走一轮：到点的当作发出去，返回响了的标题。 */
    private fun ExamReminders.round(now: String, cache: ScheduleCacheStore? = null): List<String> {
        cache?.let { refresh(it, at(now)) }
        return notices(at(now)).filter { it.due.isNotEmpty() }.onEach { delivered(it, at(now)) }.map { it.message.title }
    }

    @Test
    fun `考前三天早上、前一晚、开考前一小时各一次，文字按当时远近写`() {
        val math = exam("高等数学", "2026-12-22", "09:00-11:00")
        assertEquals(listOf("2026-12-19T09:00", "2026-12-21T20:00", "2026-12-22T08:00"), times(math))
        val messages = ExamReminderPlan.rings(listOf(math)).map { ExamReminderPlan.messageOn(listOf(math), it.date, it.at)!! }
        assertEquals(setOf("12月22日 9:00 考试：高等数学"), messages.map { it.title }.toSet())
        assertEquals(
            listOf("3 天内", "1 天内", "1 小时内").map { "12月22日 · 主楼A-101 · 座位 12 · $it" },
            messages.map { it.text },
        )
    }

    @Test
    fun `实际剩余超过三天不写远近，超过一天不写一天内`() {
        val evening = exam("高等数学", "2026-12-22", "21:00-23:00")
        fun textAt(time: String) = ExamReminderPlan.message(listOf(evening), at(time))!!.text
        assertEquals("12月22日 · 主楼A-101 · 座位 12", textAt("2026-12-19T09:00"))
        assertTrue(textAt("2026-12-21T20:00").endsWith("3 天内"))
        assertTrue(textAt("2026-12-21T21:00").endsWith("1 天内"))
        // 没有钟点的不知道几点开考，按当天结束算才不会说近了
        val undecided = exam("体育", "2026-12-22", "")
        assertTrue(ExamReminderPlan.message(listOf(undecided), at("2026-12-21T20:00"))!!.text.endsWith("3 天内"))
    }

    @Test
    fun `深夜要响的挪到早上七点，来不及的提前到头天晚上`() {
        assertEquals("2026-12-22T07:00", times(exam("早考", "2026-12-22", "07:30-09:00")).last())
        assertEquals("2026-12-21T22:00", times(exam("更早", "2026-12-22", "07:20-09:00")).last())
        assertEquals("2026-12-21T22:00", times(exam("半夜", "2026-12-22", "00:20-02:00")).last())
    }

    @Test
    fun `没有钟点的只有早晚两次，标题写日期，当天结束后不再提醒`() {
        val undecided = exam("体育", "2026-12-22", "待定")
        assertEquals(listOf("2026-12-19T09:00", "2026-12-21T20:00"), times(undecided))
        assertEquals("12月22日 考试：体育", ExamReminderPlan.message(listOf(undecided), at("2026-12-22T18:00"))?.title)
        assertNull(ExamReminderPlan.message(listOf(undecided), at("2026-12-23T00:00")))
    }

    @Test
    fun `同一天两场的早晚两次合成一条，开考前一小时各说各的`() {
        val math = exam("高等数学", "2026-12-22", "09:00-11:00")
        val physics = exam("大学物理", "2026-12-22", "14:00-16:00")
        val day = listOf(physics, math)
        assertEquals(listOf("2026-12-19T09:00", "2026-12-21T20:00", "2026-12-22T08:00", "2026-12-22T13:00"), times(physics, math))
        val evening = ExamReminderPlan.notices(day, emptySet(), at("2026-12-21T20:00")).single()
        assertEquals("12月22日 9:00 考试：高等数学 等 2 场", evening.message.title)
        assertEquals(listOf("12月22日 9:00 高等数学", "12月22日 14:00 大学物理"), evening.message.lines.map { it.substringBefore(" · ") })
        assertEquals(at("2026-12-22T09:00"), evening.until)
        assertEquals("12月22日 9:00 考试：高等数学", ExamReminderPlan.notices(day, emptySet(), at("2026-12-22T08:00")).single().message.title)
        assertEquals("12月22日 14:00 考试：大学物理", ExamReminderPlan.notices(day, emptySet(), at("2026-12-22T13:00")).single().message.title)
    }

    @Test
    fun `晚到只响一次并写当时的远近，半小时时只换文字，开考后不补`() {
        val reminders = ExamReminders("late", state)
        reminders.observe(term, listOf(exam("高等数学", "2026-12-22", "09:00-11:00")), confirmed = true, now = at("2026-12-22T08:10"))
        val late = reminders.notices(at("2026-12-22T08:10")).single()
        assertTrue(late.message.text.endsWith("1 小时内"))
        assertEquals(1, reminders.round("2026-12-22T08:10").size)
        assertEquals(at("2026-12-22T08:30"), reminders.nextAt(at("2026-12-22T08:10")))
        val half = reminders.notices(at("2026-12-22T08:30")).single()
        assertTrue(half.message.text.endsWith("半小时内"))
        assertTrue(half.due.isEmpty())
        assertTrue(reminders.notices(at("2026-12-22T09:00")).isEmpty())
        assertNull(reminders.nextAt(at("2026-12-22T09:00")))
    }

    @Test
    fun `深夜才查到的留到早上七点再响`() {
        val reminders = ExamReminders("night", state)
        reminders.observe(term, listOf(exam("高等数学", "2026-12-23", "09:00-11:00")), confirmed = true, now = at("2026-12-21T23:30"))
        assertTrue(reminders.round("2026-12-21T23:30").isEmpty())
        assertEquals(at("2026-12-22T07:00"), reminders.nextAt(at("2026-12-21T23:30")))
        assertEquals(1, reminders.round("2026-12-22T07:00").size)
    }

    @Test
    fun `改期算新的一场，换考场只改文字，表里少了的那场不再提醒`() {
        val reminders = ExamReminders("change", state)
        val math = exam("高等数学", "2026-12-22", "09:00-11:00")
        assertEquals(1, reminders.round("2026-12-21T20:00", cacheOf(math)).size)

        val moved = cacheOf(math.copy(location = "主楼B-202"))
        assertTrue(reminders.round("2026-12-21T20:30", moved).isEmpty())
        assertTrue("主楼B-202" in reminders.notices(at("2026-12-21T20:30")).single().message.text)

        // 提前提醒过之后改到下午：原来的时刻不响，新的时刻再响
        val afternoon = cacheOf(math.copy(examTime = "14:00-16:00"))
        assertEquals(1, reminders.round("2026-12-22T08:00", moved).size)
        assertTrue(reminders.round("2026-12-22T08:20", afternoon).isEmpty())
        assertEquals(listOf("12月22日 14:00 考试：高等数学"), reminders.round("2026-12-22T13:00", afternoon))

        val nextDay = cacheOf(math.copy(examDate = "2026-12-24"))
        assertEquals(listOf("2026-12-24"), reminders.also { it.refresh(nextDay, at("2026-12-22T13:10")) }.notices(at("2026-12-22T13:10")).map { it.date.toString() })
        assertEquals(1, reminders.round("2026-12-22T13:10").size)

        val other = exam("大学物理", "2027-01-08", "09:00-11:00")
        reminders.refresh(cacheOf(other), at("2026-12-22T13:20"))
        assertEquals(listOf("2027-01-08"), reminders.notices(at("2026-12-22T13:20")).map { it.date.toString() })
        assertEquals(at("2027-01-05T09:00"), reminders.nextAt(at("2026-12-22T13:20")))
    }

    @Test
    fun `没取到或取到空表时照旧，教务换了学期才清掉旧学期的`() {
        val reminders = ExamReminders("keep", state)
        val now = at("2026-12-18T10:00")
        reminders.refresh(cacheOf(exam("高等数学", "2026-12-22", "09:00-11:00")), now)
        reminders.refresh(Cache(), now)
        // 学校返回空表，页面缓存随之写成空的
        reminders.refresh(cacheOf(), now)
        reminders.observe(term, emptyList(), confirmed = true, now = now)
        reminders.observe("2026-2027-2", emptyList(), confirmed = false, now = now)
        assertEquals(at("2026-12-19T09:00"), reminders.nextAt(now))

        reminders.observe("2026-2027-2", emptyList(), confirmed = true, now = now)
        assertNull(reminders.nextAt(now))
        // 日程页的缓存还停在旧学期，也不能把旧的带回来
        reminders.refresh(cacheOf(exam("高等数学", "2026-12-22", "09:00-11:00")), now)
        assertNull(reminders.nextAt(now))
    }

    @Test
    fun `教务切到下学期又切回来，本学期的提醒恢复，响过的不重复`() {
        val reminders = ExamReminders("rollback", state)
        val now = at("2026-12-19T10:00")
        val math = exam("高等数学", "2026-12-22", "09:00-11:00")
        assertEquals(1, reminders.round("2026-12-19T10:00", cacheOf(math)).size)
        val ahead = cacheOf(term = "2026-2027-2")
        reminders.observe("2026-2027-2", emptyList(), confirmed = true, now = now)
        reminders.refresh(ahead, now)
        assertNull(reminders.nextAt(now))

        reminders.observe(term, listOf(math), confirmed = true, now = now)
        // 页面缓存还停在下学期，每次重排都会读到，不能又清掉
        repeat(2) {
            reminders.refresh(ahead, now)
            assertEquals(at("2026-12-21T20:00"), reminders.nextAt(now))
            reminders.observe(term, listOf(math), confirmed = true, now = now)
        }
        assertTrue(reminders.round("2026-12-19T10:10").isEmpty())
    }

    @Test
    fun `同一场考试在两个账号里各提醒各的，删掉一个不影响另一个`() {
        val first = ExamReminders("schedule-a", state)
        val other = ExamReminders("schedule_a", state)
        val cache = cacheOf(exam("高等数学", "2026-12-22", "09:00-11:00"))
        assertEquals(1, first.round("2026-12-21T20:00", cache).size)
        assertTrue(other.notices(at("2026-12-21T20:00")).isEmpty())
        assertEquals(1, other.round("2026-12-21T20:00", cache).size)
        state.clearExamAndBalance("schedule-a")
        assertTrue(first.notices(at("2026-12-21T20:10")).isEmpty())
        assertTrue(other.round("2026-12-21T20:10").isEmpty())
        assertEquals(1, other.round("2026-12-22T08:00").size)
    }

    @Test
    fun `升级前提醒过的不再马上响，后面几次照常`() {
        val math = exam("高等数学", "2026-12-22", "09:00-11:00")
        val physics = exam("大学物理", "2026-12-23", "09:00-11:00")
        state.markExamDelivered(state.pendingExamKey("upgrade", listOf(ReminderRules.examId(math)))!!)
        val reminders = ExamReminders("upgrade", state)
        assertEquals(listOf("12月23日 9:00 考试：大学物理"), reminders.round("2026-12-20T10:00", cacheOf(math, physics)))
        assertTrue(reminders.round("2026-12-20T14:00").isEmpty())
        assertEquals(listOf("12月22日 9:00 考试：高等数学"), reminders.round("2026-12-21T20:00"))
    }
}
