package com.xjtu.toolbox.home

import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.widget.BalanceCard
import com.xjtu.toolbox.notification.NoticeCard
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.yellowpage.*
import kotlinx.coroutines.test.runTest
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

    @Test fun previewUsesExistingCachesWithoutWritingAndLiveDataTakesOver() = runTest {
        val store = KeyValueScheduleCacheStore(keyValueStore("test_home_first_frame"))
        store.visitCache(true)
        try {
            ScheduleCache.writeCurrentTerm(store, "term")
            ScheduleCache.writeStartDate(store, "term", now.date)
            ScheduleCache.writeExams(store, "term", listOf(ExamItem("数学", examDate = "2026-03-03")))
            val revision = store.revision.value
            val preview = HomePreview.read("owner", store, now.date, revision, { true }) { account ->
                assertEquals("owner", account)
                BalanceCard(-1f, todaySpend = 20f, cacheTime = 10L)
            }
            assertEquals(revision, store.revision.value)
            val public = mapOf(
                AppRoute.CampusBus.id to HomeStat("09:30"),
                AppRoute.SchoolCalendar.id to HomeStat("第 4 周", "另一校历"),
            )
            val first = preview.display(public, null, now.date, revision, 11L)
            assertEquals("数学", first.initialStats()[EXAM_KEY]?.value)
            assertEquals("第 1 周", first.initialStats()[AppRoute.SchoolCalendar.id]?.value)
            val full = MobileHomeSummaries.dashboard(
                store, "term", null, emptyList(), emptyList(), null, emptyMap(), now, public, games = null,
            )
            assertEquals(full[AppRoute.SchoolCalendar.id], first.initialStats()[AppRoute.SchoolCalendar.id])
            assertEquals("09:30", first.initialStats()[AppRoute.CampusBus.id]?.value)
            assertEquals("上次余额", first.initialStats()[AppRoute.CampusCard.id]?.detail)
            assertTrue(first.card.hasBalance)
            assertEquals(-1f, first.card.balance)
            assertEquals(-1f, first.card.dailyRate)
            val snapshot = CampusCardSnapshot(CardInfo(balance = 80.0))
            val live = preview.display(emptyMap(), snapshot, now.date, revision, 12L)
            assertEquals(80f, live.card.balance)
            assertEquals(MobileHomeSummary.cardStat(snapshot), live.initialStats()[AppRoute.CampusCard.id])
            assertTrue(live.publicStats.isEmpty())
            assertNull(live.initialStats()[AppRoute.CampusBus.id])
            store.visitCache(true)
            val cleared = preview.display(emptyMap(), null, now.date, store.revision.value, 13L)
            assertNull(cleared.initialStats()[EXAM_KEY])
            assertNull(cleared.initialStats()[AppRoute.SchoolCalendar.id])
        } finally { store.visitCache(true) }
    }

    @Test fun localWeekKeepsCalendarEventsOnTheFirstFrameAndFullDashboardWithoutRevivingClearedLines() = runTest {
        val store = KeyValueScheduleCacheStore(keyValueStore("test_home_week_events"))
        store.visitCache(true)
        try {
            ScheduleCache.writeCurrentTerm(store, "term")
            ScheduleCache.writeStartDate(store, "term", now.date)
            val revision = store.revision.value
            val preview = HomePreview.read("owner", store, now.date, revision, { true }) { BalanceCard(0f, cacheTime = 0) }
            val key = AppRoute.SchoolCalendar.id
            val events = listOf(HomeLine("3/3 · 校庆"), HomeLine("3/4 · 运动会"))
            val public = mapOf(key to HomeStat("第 2 周", "校历学期", events))
            val expected = HomeStat("第 1 周", "term 学期", events)
            val holidays = mapOf(LocalDate(2026, 3, 3) to "假期")
            val full = MobileHomeSummaries.dashboard(
                store, "term", null, emptyList(), emptyList(), null, holidays, now, public, games = null,
            )
            assertEquals(expected, full[key])
            assertEquals(expected, preview.display(public, null, now.date, revision).initialStats()[key])
            assertEquals(expected.copy(lines = emptyList()),
                preview.display(emptyMap(), null, now.date, revision).initialStats()[key])
            assertEquals(revision, store.revision.value)
        } finally { store.visitCache(true) }
    }

    @Test fun previewSkipsGuestsRejectsSwitchedOwnersAndExpiresSavedBalances() = runTest {
        for (guest in listOf("", com.xjtu.toolbox.account.DEMO_ACCOUNT_ID)) {
            assertSame(HomePreview.Empty, HomePreview.read(guest, cache, now.date, 0, { true }) { fail("guest") })
        }
        var current = true
        val switched = HomePreview.read("a", cache, now.date, 0, { current }) {
            current = false
            BalanceCard(2f, cacheTime = 10L)
        }
        assertSame(HomePreview.Empty, switched)
        val preview = HomePreview.read("b", cache, now.date, 0, { true }) { BalanceCard(3f, cacheTime = 10L) }
        for (at in listOf(9L, 11L + MobileHomeSummaries.PUSHED_TTL_MS)) {
            val display = preview.display(emptyMap(), null, now.date, 0, at)
            assertFalse(display.card.hasBalance)
            assertNull(display.initialStats()[AppRoute.CampusCard.id])
        }
    }

    @Test fun firstFrameUsesAvailableGamesAndShelfWithoutReplacingTheTermCount() {
        val textbook = AppRoute.Jiaocai.id
        val games = AppRoute.Games.id
        val initial = mapOf(textbook to HomeStat("8 本", "本学期教材"), games to HomeStat("旧记录"))
        val latest = HomeStat("继续玩")
        val pending = MobileHomeSummaries.firstFrame(initial, latest, null)
        assertEquals(latest, pending[games])
        assertEquals(initial[textbook], pending[textbook])
        val books = (1..5).map {
            Jiaocai1ShelfRecord("$it", "书$it", "", "", 50, it, it.toLong(), if (it == 2) 9L else 0L)
        }
        val ready = MobileHomeSummaries.firstFrame(initial, null, books)
        assertNull(ready[games])
        assertEquals("8 本", ready[textbook]?.value)
        assertEquals(stats()[textbook]?.lines, ready[textbook]?.lines)
        assertEquals(latest, MobileHomeSummaries.firstFrame(initial, latest, books)[games])
    }

    @Test fun cachedNoticeLinksCanArriveBeforeTheScheduleAndShelfWithoutReplacingThePublicHeadline() {
        val key = AppRoute.Notification.id
        val rows = (1..5).map { NoticeCard.Entry("公告$it", null, "https://example.org/$it") }
        val full = stats().getValue(key)
        fun first(initial: Map<String, HomeStat>, entries: List<NoticeCard.Entry>?) =
            MobileHomeSummaries.firstFrame(initial, games = null, shelf = null, notices = entries)[key]
        assertNull(first(emptyMap(), null))
        assertNull(first(emptyMap(), emptyList()))
        assertEquals(full, first(emptyMap(), rows))
        val headline = HomeStat("最新标题", "选定栏目")
        val incoming = mapOf(key to headline)
        assertEquals(headline, first(incoming, null))
        assertEquals(headline.copy(lines = full.lines), first(incoming, rows))
        assertEquals(stats(publicStats = incoming)[key], first(incoming, rows))
        assertEquals(headline, first(incoming, emptyList()))
    }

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

    @Test fun guestCalendarUsesTheSameFallbackAndPreservesPublicEvents() {
        val key = AppRoute.SchoolCalendar.id
        val guest = MobileHomeSummaries.publicDashboard(now, emptyMap(), null)
        assertEquals(mapOf(key to stats().getValue(key)), guest)
        assertEquals("3月2日", guest.getValue(key).value)
        val events = HomeStat("第 1 周", "春季", listOf(HomeLine("校庆")))
        val games = HomeStat("最近玩过")
        val public = mapOf(key to events)
        assertEquals(public + (AppRoute.Games.id to games), MobileHomeSummaries.publicDashboard(now, public, games))
    }

    @Test fun departmentPriorityAndFirstNumberMatchTheDialer() = runTest {
        val data = YellowPageData(departments = listOf(
            YellowPageDepartment(name = "其他", phone = "82660000"),
            YellowPageDepartment(name = "校医院", phone = "82661111/82662222"),
            YellowPageDepartment(name = "保卫处", phone = "82663333"),
        ))
        cache.writeAs(YellowPageApi.CACHE_KEY, data)
        val lines = stats().getValue(AppRoute.YellowPage.id).lines
        val source = object : YellowPageSource {
            override suspend fun getData(forceRefresh: Boolean) = data
        }
        val card = PublicHomeCards().yellowPage(source)
        val guest = MobileHomeSummaries.publicDashboard(now, mapOf(AppRoute.YellowPage.id to card), null)
        assertEquals("3 个机构", card.value)
        assertEquals(lines, guest.getValue(AppRoute.YellowPage.id).lines)
        assertEquals(listOf("保卫处", "校医院"), lines.map { it.text })
        assertEquals("tel:02982661111", lines.last().link)
        assertEquals("029-82661111", lines.last().detail)
    }

    @Test fun firstFrameCalendarUsesCachedHolidayBlocksUntilPublishedEventsAreAvailable() {
        val days = mapOf(
            now.date to "进行中", LocalDate(2026, 3, 3) to "进行中",
            LocalDate(2026, 3, 5) to "假期", LocalDate(2026, 3, 6) to "假期",
            LocalDate(2026, 3, 8) to "休息日",
        )
        val key = AppRoute.SchoolCalendar.id
        fun first(initial: Map<String, HomeStat>) = MobileHomeSummaries.firstFrame(
            initial, games = null, shelf = null, now = now, holidays = days,
        ).getValue(key)
        val date = first(emptyMap())
        assertEquals(stats(holidays = days)[key], date)
        assertEquals("3月2日", date.value)
        assertEquals(listOf("假期  3-5 · 3 天后", "休息日  3-8 · 6 天后"), date.lines.map { it.text })
        val week = HomeStat("第 1 周", "本学期")
        assertEquals(week.copy(lines = date.lines), first(mapOf(key to week)))
        val published = week.copy(lines = listOf(HomeLine("校庆")))
        assertEquals(published, first(mapOf(key to published)))
    }

    @Test fun heroDistinguishesTermDatesFromAnEmptyTimetableAndKeepsCustomPlans() = runTest {
        val store = KeyValueScheduleCacheStore(keyValueStore("test_home_hero_sync"))
        fun focus(own: List<CustomCourse> = emptyList()) = HomeHero.mobileFocus(
            ScheduleCache.readCurrentTermSchedule(store, rememberCourseNames = false),
            own, emptyList(), emptySet(), now,
        )
        fun title(schedule: MobileHomeSchedule) = schedule.next?.title
            ?: HomeHero.mobilePlaceholder(true, schedule.loaded, schedule.missing).title
        store.visitCache(true)
        try {
            ScheduleCache.writeCurrentTerm(store, "term")
            ScheduleCache.writeStartDate(store, "term", now.date)
            val partial = focus()
            assertEquals(1, partial.weekNumber)
            assertEquals("课表还没同步", title(partial))
            val own = listOf(CustomCourse(
                id = 1, courseName = "自习", location = "主楼A-101", weekBits = "1", dayOfWeek = 1, termCode = "term",
                startSection = 0, endSection = 0, startMinuteOfDay = 690, endMinuteOfDay = 720,
            ))
            val customOnly = focus(own)
            assertEquals("自习", title(customOnly))
            assertNull(customOnly.freeGap)

            ScheduleCache.writeRawCourses(store, "term", emptyList())
            assertEquals(HomeHero.NOTHING_TITLE, title(focus()))
            assertNotNull(focus(own).freeGap)
            store.visitCache(true)
            ScheduleCache.writeCurrentTerm(store, "term")
            ScheduleCache.writeStartDate(store, "term", now.date)
            ScheduleCache.writeOptimizedCourses(store, "term", emptyList())
            assertEquals(HomeHero.NOTHING_TITLE, title(focus()))
        } finally { store.visitCache(true) }
    }

    @Test fun missingTimetableDoesNotClaimThatClassesAreOverOrHideCustomEvents() {
        val key = AppRoute.Schedule.id
        fun today(synced: Boolean, courses: List<CourseItem> = emptyList()) =
            stats(TermAgenda("term", courses, now.date, 16, synced = synced))[key]
        assertNull(today(false))
        assertEquals("今天没课", today(true)?.lines?.single()?.text)
        val own = CourseItem(courseName = "自习", dayOfWeek = 1, weekBits = "1", courseCode = "custom_1",
            startMinuteOfDay = 660, endMinuteOfDay = 720)
        val ended = own.copy(startMinuteOfDay = 480, endMinuteOfDay = 540)
        assertEquals("今天的课都上完了", today(true, listOf(ended))?.lines?.single()?.text)
        assertEquals("11:00  自习", today(false, listOf(own))?.lines?.single()?.text)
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

    @Test fun dashboardPreviewLoadedDefaultsFalseAndAcceptsTrue() {
        assertFalse(MobileDashboard().previewLoaded)
        assertTrue(MobileDashboard(previewLoaded = true).previewLoaded)
    }

    @Test fun appSkinsReloadPicksUpPersistedSkinSelection() {
        val settings = com.xjtu.toolbox.settings.SettingsStore()
        val previousSkin = settings.skinId
        val previousHero = settings.skinHero
        try {
            com.xjtu.toolbox.ui.skin.AppSkins.select(null)
            assertNull(com.xjtu.toolbox.ui.skin.AppSkins.current)
            val before = com.xjtu.toolbox.ui.components.HeroAppearanceRevision.current
            settings.skinId = "cat"
            assertNull(com.xjtu.toolbox.ui.skin.AppSkins.current)
            com.xjtu.toolbox.ui.skin.AppSkins.reload()
            assertEquals("cat", com.xjtu.toolbox.ui.skin.AppSkins.current?.id)
            assertTrue(com.xjtu.toolbox.ui.components.HeroAppearanceRevision.current > before)
            settings.skinId = ""
            com.xjtu.toolbox.ui.skin.AppSkins.reload()
            assertNull(com.xjtu.toolbox.ui.skin.AppSkins.current)
        } finally {
            settings.skinId = previousSkin
            settings.skinHero = previousHero
            com.xjtu.toolbox.ui.skin.AppSkins.reload()
        }
    }
}
