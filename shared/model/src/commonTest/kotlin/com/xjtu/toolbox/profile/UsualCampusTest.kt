package com.xjtu.toolbox.profile

import com.xjtu.toolbox.profile.UsualCampus.Basis
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.profile.UsualCampus.Choice
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UsualCampusTest {
    private val harbour = "创新港校区"

    @Test
    fun coursesComeBeforeTheProfile() {
        assertEquals(Choice(harbour, Basis.COURSES), UsualCampus.infer(listOf("1-2050", "涵英楼-3014", "主楼A-403"), "兴庆校区"))
        assertEquals(Choice("兴庆校区", Basis.COURSES), UsualCampus.infer(listOf("主楼A-403", "西二楼-305", "待定"), harbour))
    }

    @Test
    fun withoutAClearMajorityTheProfileDecides() {
        assertEquals(Choice(harbour, Basis.PROFILE), UsualCampus.infer(listOf("1-2050", "主楼A-403"), "中国西部科技创新港"))
        assertEquals(Choice("雁塔校区", Basis.PROFILE), UsualCampus.infer(listOf("", "线上"), "雁塔"))
        assertEquals(Choice("兴庆校区", Basis.DEFAULT), UsualCampus.infer(emptyList(), "不详"))
    }

    @Test
    fun placesFoundOnEveryCampusDoNotVote() {
        assertEquals(Basis.DEFAULT, UsualCampus.infer(listOf("足球场", "体育馆", "图书馆"), null).basis)
        assertEquals("兴庆校区", UsualCampus.infer(listOf("足球场", "羽毛球场", "主楼A-403"), harbour).campus)
    }

    @Test
    fun buildingsNamedAlikeOnTwoCampusesDoNotVote() {
        assertEquals(Choice("曲江校区", Basis.PROFILE), UsualCampus.infer(listOf("西二楼-305"), "曲江校区"))
        assertNull(UsualCampus.campusOf("西二楼-305"))
        assertEquals("曲江校区", UsualCampus.campusOf("曲江校区 西二楼-305"))
        assertEquals("兴庆校区", UsualCampus.campusOf("西2东-305"))
        assertEquals("兴庆校区", UsualCampus.campusOf("西2-305"))
    }

    /** 手动刷新课表不经过 storeFreshCourses，直接写剔除节假日的那份。 */
    @Test
    fun replacingTheTimetableRecomputesTheCampus() {
        val account = "campus_${Random.nextLong()}"
        val cache = DemoScheduleHost().cache(null)
        fun course(place: String) = CourseItem(courseName = "数学", location = place, weekBits = "1", dayOfWeek = 1, startSection = 1, endSection = 2)
        ScheduleCache.writeCurrentTerm(cache, "fixture")
        ScheduleCache.writeOptimizedCourses(cache, "fixture", listOf(course("主楼A-403")))
        assertEquals("兴庆校区", UsualCampus.of(account, cache).campus)
        ScheduleCache.writeOptimizedCourses(cache, "fixture", listOf(course("1-2050")))
        assertEquals(harbour, UsualCampus.of(account, cache).campus)
    }

    /** 读到旧课表以后、记住结果之前，别处换上了新课表。 */
    @Test
    fun aTimetableReplacedWhileReadingIsNotRemembered() {
        val account = "campus_${Random.nextLong()}"
        val base = DemoScheduleHost().cache(null)
        fun course(place: String) = CourseItem(courseName = "数学", location = place, weekBits = "1", dayOfWeek = 1, startSection = 1, endSection = 2)
        ScheduleCache.writeCurrentTerm(base, "fixture")
        ScheduleCache.writeOptimizedCourses(base, "fixture", listOf(course("主楼A-403")))
        var replaced = false
        val cache = object : ScheduleCacheStore by base {
            override fun readJson(key: String, ttlMs: Long): String? = base.readJson(key, ttlMs).also { old ->
                if (!replaced && old != null && "主楼A-403" in old) {
                    replaced = true
                    ScheduleCache.writeOptimizedCourses(base, "fixture", listOf(course("1-2050")))
                }
            }
        }
        UsualCampus.of(account, cache)
        assertEquals(true, replaced)
        assertEquals(harbour, UsualCampus.of(account, cache).campus)
    }

    @Test
    fun theUsersChoiceWinsUntilItIsCleared() {
        val account = "campus_${Random.nextLong()}"
        UsualCampus.choose(account, harbour)
        assertEquals(Choice(harbour, Basis.CHOSEN), UsualCampus.of(account))
        assertNull(UsualCampus.chosen("campus_${Random.nextLong()}"))
        UsualCampus.choose(account, null)
        assertEquals(Basis.DEFAULT, UsualCampus.of(account).basis)
    }
}
