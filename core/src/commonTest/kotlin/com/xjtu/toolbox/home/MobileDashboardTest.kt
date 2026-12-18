package com.xjtu.toolbox.home

import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NoticeCard
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.yellowpage.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.*

class MobileDashboardTest {
    private val now = LocalDateTime(2026, 3, 2, 10, 0)
    private val cache = KeyValueScheduleCacheStore(keyValueStore("test_dashboard")) { 1L }
    private fun stats(
        agenda: TermAgenda? = null,
        holidays: Map<LocalDate, String> = emptyMap(),
        publicStats: Map<String, HomeStat> = emptyMap(),
    ) = MobileHomeSummaries.dashboard(
        cache, null, null,
        (1..5).map { NoticeCard.Entry("公告$it", null, "https://example.org/$it") },
        (1..5).map { Jiaocai1ShelfRecord("$it", "书$it", "", "", 50, it, it.toLong(), if (it == 2) 9L else 0L) },
        agenda, holidays, now, publicStats, games = null,
    )

    @Test fun noticesKeepLinksAndShelfUsesLatestAdditionOrReading() {
        val result = stats()
        val notices = result.getValue(AppRoute.Notification.id).lines
        assertEquals(4, notices.size)
        assertEquals(HomeLine("公告1", "https://example.org/1"), notices.first())
        val books = result.getValue(AppRoute.Jiaocai.id).lines
        assertEquals(4, books.size)
        assertEquals("书2  3/50 页", books.first().text)
        assertEquals("书5  6/50 页", books[1].text)
    }

    @Test fun departmentPriorityAndFirstNumberMatchTheDialer() {
        cache.writeAs(YellowPageApi.CACHE_KEY, YellowPageData(departments = listOf(
            YellowPageDepartment(name = "其他", phone = "82660000"),
            YellowPageDepartment(name = "校医院", phone = "82661111/82662222"),
            YellowPageDepartment(name = "保卫处", phone = "82663333"),
        )))
        val lines = stats().getValue(AppRoute.YellowPage.id).lines
        assertEquals(listOf("保卫处", "校医院"), lines.map { it.text })
        assertEquals("tel:02982661111", lines.last().link)
        assertEquals("029-82661111", lines.last().detail)
    }

    @Test fun holidayBlocksAndExistingCalendarLines() {
        val days = mapOf(LocalDate(2026, 3, 3) to "假期", LocalDate(2026, 3, 4) to "假期")
        val key = AppRoute.SchoolCalendar.id
        assertEquals("假期  3-3 · 1 天后", stats(holidays = days).getValue(key).lines.single().text)
        val existing = HomeStat("校历", null, listOf(HomeLine("校庆")))
        assertEquals(existing, stats(holidays = days, publicStats = mapOf(key to existing)).getValue(key))
    }

    @Test fun finishedClassesAreExcludedAndCustomEventsSurviveHolidays() {
        fun item(name: String, end: Int, code: String = "") = CourseItem(
            courseName = name, dayOfWeek = 1, weekBits = "1", courseCode = code,
            startMinuteOfDay = end - 60, endMinuteOfDay = end,
        )
        val courses = listOf(item("已结束", 600), item("教务课", 610), item("自建", 720, "custom_1"))
        fun lines(days: Map<LocalDate, String>) = stats(TermAgenda("term", courses, now.date, 16, days), days)
            .getValue(AppRoute.Schedule.id).lines.map { it.text }
        assertEquals(listOf("09:10  教务课", "11:00  自建"), lines(emptyMap()))
        assertEquals(listOf("11:00  自建"), lines(mapOf(now.date to "放假")))
    }
}
