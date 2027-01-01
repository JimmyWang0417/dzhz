package com.xjtu.toolbox.home

import com.xjtu.toolbox.card.MealFacts
import com.xjtu.toolbox.schedule.CUSTOM_COURSE_CODE_PREFIX
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.weather.CampusWeather
import com.xjtu.toolbox.weather.WeatherReading
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeCareTest {
    private val day = LocalDate(2026, 12, 28)
    private fun at(hour: Int, minute: Int = 0) = LocalDateTime(day, LocalTime(hour, minute))
    private fun meals(now: LocalDateTime, breakfasts: Int = 2, breakfast: Boolean = false, dinner: Boolean = false, checked: LocalDateTime? = now) =
        MealFacts(cardDays = 15, breakfastDays = breakfasts, usualDinner = 18 * 60, hadBreakfast = breakfast, hadDinner = dinner, lastUsed = day, checkedAt = checked)

    private fun pick(facts: CareFacts, shown: Map<LocalDate, CareKind> = emptyMap()) = HomeCareRules.pick(facts, shown)
    private val eight = listOf(8 * 60 until 10 * 60)

    @Test
    fun `早饭：有早课要来得及，没早课说到十点半`() {
        fun say(now: LocalDateTime, busy: List<IntRange>?) = pick(CareFacts(now, meals(now), busy))
        assertEquals(CareKind.BREAKFAST, say(at(7, 20), eight))
        assertNull(say(at(7, 40), eight))
        assertNull(say(at(8, 30), eight), "正在上课")
        assertNull(say(at(10, 10), eight), "早课上完了")
        assertEquals(CareKind.BREAKFAST, say(at(10, 20), listOf(14 * 60 until 16 * 60)))
        assertNull(say(at(10, 30), emptyList()))
        assertNull(say(at(7, 20), null), "课表还没同步")
    }

    @Test
    fun `早饭：平时常吃、今天吃过、流水没刷新过、不在学校都不说`() {
        val now = at(7, 20)
        for (meals in listOf(
            meals(now, breakfasts = 5), meals(now, breakfast = true), meals(now, checked = null),
            meals(now, checked = LocalDateTime(day.minus(1, DateTimeUnit.DAY), LocalTime(7, 20))), meals(now, checked = at(7, 5)), meals(now).copy(lastUsed = day.minus(2, DateTimeUnit.DAY)), meals(now).copy(lastUsed = null),
            meals(now).copy(cardDays = 4, breakfastDays = 0),
        )) assertNull(pick(CareFacts(now, meals, emptyList())), meals.toString())
    }

    @Test
    fun `晚饭：比平时晚一小时还没吃才说，上课时不说`() {
        fun say(now: LocalDateTime, meals: MealFacts = meals(now), busy: List<IntRange> = emptyList()) = pick(CareFacts(now, meals, busy))
        assertNull(say(at(18, 50)))
        assertEquals(CareKind.DINNER, say(at(19, 0)))
        assertNull(say(at(19, 0), meals(at(19, 0), dinner = true)))
        assertNull(say(at(19, 30), busy = listOf(19 * 60 until 21 * 60)))
        assertNull(say(at(19, 0), meals(at(19, 0)).copy(usualDinner = null)))
        assertNull(say(at(22, 0)))
    }

    @Test
    fun `降温：前一晚才说，只低几度不说`() {
        assertEquals(CareKind.COLDER, pick(CareFacts(at(20), drop = 8.0)))
        assertNull(pick(CareFacts(at(15), drop = 12.0)))
        assertNull(pick(CareFacts(at(20), drop = 7.9)))

        val midnight = LocalDateTime(day, LocalTime(0, 0)).toInstant(CampusTimeZone).epochSeconds
        fun hour(h: Int, t: Double) = WeatherReading(midnight + h * 3600L, 0, t)
        val weather = CampusWeather(midnight, hour(20, 3.0), hourly = listOf(hour(21, 2.0), hour(32, -4.0)), morning = hour(8, 5.0))
        assertEquals(9.0, weather.morningDrop(day))
        assertNull(weather.copy(morning = null).morningDrop(day))
    }

    @Test
    fun `熬夜之后：上午没事才说，还在熬着不说`() {
        fun say(now: LocalDateTime, busy: List<IntRange> = emptyList(), due: List<LocalDateTime> = emptyList(), late: LocalDateTime = at(2, 10)) =
            pick(CareFacts(now, busy = busy, due = due, lateNight = late))
        assertEquals(CareKind.LATE_NIGHT, say(at(8)))
        assertEquals(CareKind.LATE_NIGHT, say(at(8), busy = listOf(14 * 60 until 16 * 60)))
        assertNull(say(at(8), busy = eight))
        assertNull(say(at(8), due = listOf(at(11, 30))))
        assertNull(say(at(6, 30), late = at(4, 50)))
        assertNull(say(at(11)))
    }

    @Test
    fun `一天只说一种，条件没了就不说，同一种七天最多三天`() {
        val evening = CareFacts(at(20), meals(at(20)), emptyList(), drop = 10.0)
        assertEquals(CareKind.DINNER, pick(evening))
        assertEquals(CareKind.COLDER, pick(evening, mapOf(day to CareKind.COLDER)), "今天说过的接着说")
        assertNull(pick(evening, mapOf(day to CareKind.BREAKFAST)), "今天已经说过别的")
        val later = evening.copy(now = at(20, 25))
        assertEquals(CareKind.DINNER, pick(later, mapOf(day to CareKind.DINNER)), "说着的不因流水没再刷新就收回")
        assertEquals(CareKind.COLDER, pick(later))
        val hidden = evening.copy(meals = meals(at(20), checked = at(20, 5)))
        assertEquals(CareKind.DINNER, pick(hidden, mapOf(day to CareKind.DINNER)), "首页藏着时流水刷新了也不收回")
        fun dinners(vararg ago: Int) = ago.associate { day.minus(it, DateTimeUnit.DAY) to CareKind.DINNER }
        assertEquals(CareKind.DINNER, pick(evening, dinners(1, 2, 7)))
        assertEquals(CareKind.COLDER, pick(evening, dinners(1, 3, 6)))
    }

    @Test
    fun `记录按账号分开，深夜时刻过了上午就清掉`() {
        HomeCare.said("care-a", day, CareKind.DINNER)
        assertEquals(mapOf(day to CareKind.DINNER), HomeCare.shown("care-a"))
        assertEquals(emptyMap(), HomeCare.shown("care-b"))
        HomeCare.usedAt("care-a", at(0, 30))
        assertNull(HomeCare.lateNight("care-a", at(8)), "不到一点不算")
        HomeCare.usedAt("care-a", at(1, 30))
        assertEquals(at(1, 30), HomeCare.lateNight("care-a", at(8)))
        assertNull(HomeCare.lateNight("care-b", at(8)))
        assertNull(HomeCare.lateNight("care-a", at(12)))

        // 藏着的首页时间还停在零点前，不能把刚记下的清掉
        val stopped = LocalDateTime(day.minus(1, DateTimeUnit.DAY), LocalTime(23, 40))
        assertNull(HomeCare.lateNight("care-a", stopped))
        HomeCare.sweep("care-a", stopped)
        assertEquals(at(1, 30), HomeCare.lateNight("care-a", at(8)))
        HomeCare.sweep("care-a", at(12))
        assertNull(HomeCare.lateNight("care-a", at(8)), "已经清掉了")
    }

    @Test
    fun `关掉开关后不再记深夜时刻`() {
        val settings = com.xjtu.toolbox.settings.SettingsStore()
        try {
            settings.homeCare = false
            HomeCare.usedAt("care-off", at(2))
            assertNull(HomeCare.lateNight("care-off", at(8)))
        } finally {
            settings.homeCare = true
        }
    }

    @Test
    fun `自建日程也占时间`() {
        val course = CourseItem(courseName = "数学", location = "", weekBits = "1", dayOfWeek = 1, startSection = 1, endSection = 2)
        val event = course.copy(
            courseName = "组会", courseCode = CUSTOM_COURSE_CODE_PREFIX + "1", courseType = "日程",
            startMinuteOfDay = 19 * 60, endMinuteOfDay = 20 * 60,
        )
        val today = HomeWeatherDay.from(day, day, listOf(course, event), emptySet())
        assertEquals(listOf("数学"), today?.courses?.map { it.courseName })
        assertEquals(2, today?.busy?.size)
        assertEquals(true, today?.busy?.any { 19 * 60 + 30 in it })
        // 系统日历里的只占时间，不当成课；别的日子的不算
        val meeting = event.copy(startMinuteOfDay = 14 * 60, endMinuteOfDay = 15 * 60)
        val withCalendar = today?.alsoBusy(listOf(meeting, meeting.copy(dayOfWeek = 2)), day)
        assertEquals(3, withCalendar?.busy?.size)
        assertEquals(1, withCalendar?.courses?.size)
    }
}
