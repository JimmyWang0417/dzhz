package com.xjtu.toolbox.home

import com.xjtu.toolbox.lms.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class LmsHomeCacheTest {
    private val owner = "home-lms-offline-fixture"
    private val id = AppRoute.Lms().id
    private var tick = 900_000_000L
    private val fixture = keyValueStore("home-lms-fixture")
    private val store = KeyValueScheduleCacheStore(fixture) { tick }
    private val lms = StoreLmsCache(store)
    private fun course(id: Int, term: String = "2026-1") =
        LmsCourseSummary(id = id, name = "课程$id", semester = LmsSemester(code = term))

    @BeforeTest @AfterTest fun clear() {
        // JVM 键枚举隐藏时间戳。直接清空本测试专用的分区，避免上一用例的课表或课纲残留。
        fixture.clear()
        HomeRefreshState.clearAccount(owner)
    }

    @Test fun cacheUsesLatestTermOutlineAndLegacyActivitiesWithoutRenewingOrDroppingThem() = runTest {
        lms.writeCourses(listOf(course(1, "2025-2"), course(2), course(3)))
        val start = tick
        tick += 100
        lms.writeActivities(1, listOf(LmsActivity(1, type = LmsActivityType.MATERIAL, updatedAt = "2026-09-01")))
        val first = LmsActivity(7, type = LmsActivityType.HOMEWORK, title = "作业甲", deadline = "2026-04-08")
        val second = LmsActivity(8, type = LmsActivityType.MATERIAL, title = "资料乙", startTime = "2026-03-02")
        lms.writeOutline(2, LmsCourseOutline(activities = listOf(first)))
        lms.writeActivities(2, emptyList())
        lms.writeActivities(3, listOf(second))
        val version = store.revision.value
        val cached = assertNotNull(cachedLmsHome(store) { tick })
        assertEquals(start + MobileHomeSummaries.PUSHED_TTL_MS, cached.validThrough)
        assertEquals("作业甲", cached.stat.value)
        assertEquals(listOf("课程2 · 作业甲", "课程3 · 资料乙"), cached.stat.lines.map { it.text })
        assertEquals(first.deadlineInstant()?.toEpochMilliseconds(), cached.stat.dueAt)
        assertEquals(listOf(2 to 7, 3 to 8).map { (c, a) -> "app:" + AppRoute.Lms(c, a).id },
            cached.stat.lines.map { it.link })
        tick = cached.validThrough + 1
        assertNull(cachedLmsHome(store) { tick })
        assertEquals(3, lms.readCourses()?.size)
        assertEquals(version, store.revision.value)
    }

    @Test fun missingOrIncompleteOutlinesCannotProveThatNoHomeworkExists() = runTest {
        lms.writeCourses(listOf(course(1)))
        suspend fun detail() = cachedLmsHome(store) { tick }?.stat?.detail
        assertEquals("部分课程活动未缓存", detail())
        lms.writeOutline(1, LmsCourseOutline(homeworkComplete = false))
        assertEquals("部分课程活动未缓存", detail())
        lms.writeOutline(1, LmsCourseOutline())
        assertEquals("本学期暂无作业或资料", detail())
    }

    @Test fun offlineReturnCanFillMissingCoursesThenReplaceAnIncompletePreview() = runTest {
        val state = HomeRefreshState(owner, clock = { tick }, learningCache = store)
        val feed = HomeFeed(HomeFeedSpec.LMS) { error("network") }
        val round = PublicHomeRound(listOf(feed), { true }, { false }, { tick }, state)
        round.refresh(false)
        assertNull(round.stats[id])
        lms.writeCourses(listOf(course(1)))
        round.refresh(false)
        assertEquals("部分课程活动未缓存", round.stats[id]?.detail)
        val homework = LmsActivity(7, type = LmsActivityType.HOMEWORK, title = "新作业")
        lms.writeOutline(1, LmsCourseOutline(activities = listOf(homework)))
        val version = store.revision.value
        round.refresh(false, AppRoute.Lms())
        assertEquals("新作业", round.stats[id]?.value)
        assertEquals(version, store.revision.value)
        assertNull(state.last(id))
    }

    @Test fun offlinePreviewCannotOverrideAnEmptyLiveResultOrSurviveCacheClear() = runTest {
        lms.writeCourses(listOf(course(1)))
        var queries = 0
        var online = false
        fun state() = HomeRefreshState(owner, clock = { tick }, learningCache = store)
        fun round(state: HomeRefreshState) = PublicHomeRound(
            listOf(HomeFeed(HomeFeedSpec.LMS) { queries++; null }), { true }, { online }, { tick }, state,
        )
        val first = state()
        first.mark(id, tick)
        val active = round(state())
        active.refresh(false)
        assertEquals(0, queries)
        assertEquals("1 门课程", active.stats[id]?.value)
        assertEquals(0L, HomeRefreshState.visitCache(owner, false))
        online = true
        active.refresh(false)
        assertEquals(1, queries)
        online = false
        active.refresh(false, AppRoute.Lms())
        assertNull(active.stats[id])
        val stale = round(HomeRefreshState(owner, publishIfCurrent = {}, clock = { tick }, learningCache = store))
        stale.refresh(false)
        assertTrue(stale.stats.isEmpty())
        val cleared = round(state())
        cleared.refresh(false)
        assertNotNull(cleared.stats[id])
        HomeRefreshState.visitCache(owner, true)
        assertNull(cleared.stats[id])
        cleared.refresh(false, AppRoute.Lms())
        assertNull(cleared.stats[id])
    }
}
