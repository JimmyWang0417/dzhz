package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.demo.DemoScheduleHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.assertFailsWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.datetime.LocalDate

class ScheduleExportTest {

    /** 开学日期给的是周三：导出要按所在周的周一算，不能从周三起算。 */
    private val start = LocalDate(2026, 9, 16)

    private val course = CourseItem(
        courseName = "高等数学", teacher = "张三", location = "主楼A-101", weekBits = "11",
        dayOfWeek = 1, startSection = 1, endSection = 2, courseCode = "MATH1001",
    )

    private fun ics(vararg courses: CourseItem) = ScheduleExport.generateIcs(courses.toList(), start, "2026-2027-1")

    @Test
    fun `提醒文案里的课名被展开`() {
        val text = ics(course)
        assertTrue(text.contains("DESCRIPTION:高等数学 即将上课"))
        assertFalse(text.contains("\${"))
        assertFalse(text.contains("\\\$"))
    }

    @Test
    fun `日期锚定到开学那周的周一`() {
        val text = ics(course)
        // 第 1 周周一是 9 月 14 日，第 2 周周一是 9 月 21 日
        assertTrue(text.contains("DTSTART;TZID=Asia/Shanghai:20260914T"))
        assertTrue(text.contains("DTSTART;TZID=Asia/Shanghai:20260921T"))
    }

    @Test
    fun `重复导出得到同样的事件 UID`() {
        assertEquals(uids(ics(course)), uids(ics(course)))
        assertEquals(2, uids(ics(course)).toSet().size)
    }

    @Test
    fun `描述里的逗号被转义`() {
        val text = ics(course.copy(teacher = "张三,李四"))
        assertTrue(text.contains("教师: 张三\\,李四"))
    }

    @Test
    fun `没存钟点的老自建日程：导出的时间和日程页画的一致（按整点，不按节次表）`() {
        // 第 3-4 节的老自建日程：日程页画成 10:00–12:00，节次表是 10:10–12:00
        val legacy = course.copy(courseCode = "${CUSTOM_COURSE_CODE_PREFIX}1", startSection = 3, endSection = 4, weekBits = "1")
        val text = ics(legacy)
        assertTrue(text, text.contains("DTSTART;TZID=Asia/Shanghai:20260914T100000"))
        assertTrue(text, text.contains("DTEND;TZID=Asia/Shanghai:20260914T120000"))
    }

    private class ShareHost(val expectedName: String = "秋季_日程.ics") : ScheduleHost by DemoScheduleHost() {
        val sent = mutableListOf<String>()
        var online = false
        var failShare = false
        var beforePanel: suspend () -> Unit = {}
        var refresh: suspend () -> Map<LocalDate, String> = { error("unexpected refresh") }
        override fun isOnline() = online
        override val holidays = object : HolidaySource {
            override fun peekCached(cache: ScheduleCacheStore) = mapOf(LocalDate(2026, 9, 14) to "假期")
            override suspend fun refresh(cache: ScheduleCacheStore, force: Boolean) = this@ShareHost.refresh()
        }
        override suspend fun shareFile(content: String, fileName: String, mimeType: String, current: () -> Boolean): Boolean {
            beforePanel()
            if (!current()) return false
            assertEquals(expectedName, fileName)
            assertEquals("text/calendar", mimeType)
            sent += content
            if (failShare) error("share failed")
            return true
        }
    }

    @Test fun termSeparatorsAreSafeInTheSuggestedFileNameButPreservedInCalendarText() = runTest {
        val host = ShareHost("2026_27_秋季_日程.ics")
        shareScheduleIcs(host, listOf(course), start, "2026/27:秋季", { true }) { error(it) }
        assertTrue(host.sent.single().contains("X-WR-CALNAME:2026/27:秋季 日程"))
    }

    @Test fun offlineExportKeepsHolidayAgendaAndNextDayMidnightWithoutRefreshing() = runTest {
        val host = ShareHost()
        var calls = 0
        host.refresh = { calls++; emptyMap() }
        val agenda = course.copy(courseCode = "${CUSTOM_COURSE_CODE_PREFIX}7", courseType = "日程",
            courseName = "读书会", teacher = "", weekBits = "1", startMinuteOfDay = 1365, endMinuteOfDay = 1440)
        shareScheduleIcs(host, listOf(course, agenda), start, "秋季", { true }) { error(it) }
        assertEquals(0, calls)
        val text = host.sent.single()
        assertEquals(2, uids(text).size)
        assertTrue(text.contains("DTSTART;TZID=Asia/Shanghai:20260914T224500"))
        assertTrue(text.contains("DTEND;TZID=Asia/Shanghai:20260915T000000"))
        assertTrue(text.contains("DESCRIPTION:读书会 即将开始"))
        assertTrue(text.contains("DESCRIPTION:高等数学 即将上课"))
        assertEquals(2, text.lines().count { it == "TRIGGER:-PT15M" })
        assertFalse(text.substringAfter("SUMMARY:读书会").contains("节次:"))
    }

    @Test fun cancellationOrChangedOwnerNeverSharesAndShareFailureIsNotRetried() = runTest {
        val host = ShareHost().apply { online = true }
        var current = true
        suspend fun export() = shareScheduleIcs(host, listOf(course), start, "秋季", { current }) { error(it) }
        host.refresh = { throw CancellationException("left page") }
        assertFailsWith<CancellationException> { export() }
        host.refresh = { current = false; emptyMap() }
        export()
        assertTrue(host.sent.isEmpty())
        current = true
        host.refresh = { error("use cached holiday") }
        host.failShare = true
        assertFailsWith<IllegalStateException> { export() }
        assertEquals(1, uids(host.sent.single()).size)
    }

    @Test fun pageCancellationOrTermChangeDuringHandoffNeverOpensPanel() = runTest {
        val host = ShareHost()
        var current = true
        suspend fun export() = shareScheduleIcs(host, listOf(course), start, "秋季", { current }) { error(it) }
        val entered = CompletableDeferred<Unit>()
        host.beforePanel = { entered.complete(Unit); awaitCancellation() }
        val job = launch { export() }
        entered.await()
        job.cancelAndJoin()
        assertTrue(host.sent.isEmpty())

        host.beforePanel = { current = false }
        export()
        assertTrue(host.sent.isEmpty())
    }

    @Test fun lineBreaksInEventLabelsStayInsideOneCalendarField() {
        val text = ics(course.copy(courseName = "读书会\r\n第二场\r报名,入场;"))
        assertTrue(text.contains("SUMMARY:读书会\\n第二场\\n报名\\,入场\\;"))
        assertFalse(text.lines().any { it.startsWith("报名") || it.startsWith("第二场") })
    }

    private fun uids(text: String) = text.lines().filter { it.startsWith("UID:") }
}
