package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.Transaction
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YearSeasonsTest {
    private val day = LocalDate(2026, 4, 8)

    private fun meal(d: LocalDate, hm: String, where: String = "康桥苑一楼") =
        Transaction(time = "$d $hm:00", merchant = where, amount = -12.0)

    private fun traces(
        courses: Map<LocalDate, List<String>> = emptyMap(),
        txs: List<Transaction> = emptyList(),
        hours: Map<LocalDate, Set<Int>> = emptyMap(),
        library: Map<LocalDate, String> = emptyMap(),
    ) = DayTraces(
        courses = courses,
        sections = courses.mapValues { it.value.size * 2 },
        txs = txs.groupBy { LocalDate.parse(it.time.take(10)) },
        hours = hours,
        launches = emptyMap(),
        agent = emptyMap(),
        library = library,
    )

    @Test
    fun mealIsTheLastResort() {
        val t = traces(courses = mapOf(day to listOf("高等数学")), txs = listOf(meal(day, "12:00")))
        val line = t.line(day, mutableSetOf())!!
        assertTrue(line.startsWith("上了「高等数学」"), line)
        assertFalse("吃了" in line, "有课可说就不说吃饭：$line")
        assertEquals("在康桥苑吃了一顿", traces(txs = listOf(meal(day, "12:00"))).line(day, mutableSetOf()))
    }

    @Test
    fun samePageDoesNotRepeatTheSameKind() {
        val other = day.plusDays(1)
        val t = traces(
            courses = mapOf(day to listOf("高等数学"), other to listOf("大学物理")),
            library = mapOf(other to "二楼南"),
        )
        val used = mutableSetOf<String>()
        assertTrue(t.line(day, used)!!.startsWith("上了"))
        assertTrue(t.line(other, used)!!.startsWith("约了图书馆二楼南"), "第二天换一类说")
    }

    @Test
    fun lateNightAndEarlyMorningStandOut() {
        val t = traces(hours = mapOf(day to setOf(2, 14)), txs = listOf(meal(day, "07:05"), meal(day, "21:40")))
        val line = t.line(day, mutableSetOf())!!
        assertTrue(line.startsWith("凌晨 2 点还开着盒子"), line)
    }

    @Test
    fun swipeAfterMidnightIsNotEarlyRising() {
        val line = traces(txs = listOf(meal(day, "00:20"))).line(day, mutableSetOf())!!
        assertFalse("天大概刚亮" in line, line)
        assertTrue(line.startsWith("凌晨 0 点还在刷卡"), line)
        assertTrue(traces(txs = listOf(meal(day, "07:05"))).line(day, mutableSetOf())!!.contains("天大概刚亮"))
    }

    @Test
    fun nothingRecordedIsNull() {
        assertNull(traces().line(day, mutableSetOf()))
    }

    @Test
    fun seasonsStopAtTodayAndCarryTheMoment() {
        val list = seasons(
            year = 2026, until = LocalDate(2026, 4, 2), courses = null, card = null, txs = emptyList(),
            traces = traces(), specialDays = emptyList(),
            termEnds = listOf(Triple(LocalDate(2026, 1, 18), "秋季学期", "早八战士")),
        )
        assertEquals(listOf(SeasonKey.WINTER_START, SeasonKey.SPRING), list.map { it.key }, "还没到的季节不出")
        val spring = list.last()
        assertEquals("第五届春见樱花节", spring.moment?.title)
        assertEquals(LocalDate(2026, 4, 2), spring.moment?.end, "樱花节还没办完时只算到今天")
        val winter = list.first()
        assertEquals("那学期你是「早八战士」", winter.items.first { it.title == "秋季学期结束" }.you, "称号挂在学期结束那天")
    }

    @Test
    fun firstClassBeatsFestivalsForASlot() {
        val days = listOf(LocalDate(2026, 3, 3), LocalDate(2026, 5, 1), LocalDate(2026, 3, 30))
        val courses = YearCourses(
            courses = 1, sections = 2, perMonth = List(12) { 0 }, early = 0,
            topTeacher = null, topBuilding = null, topCourse = null, firstClass = LocalDate(2026, 3, 2) to "大学物理",
        )
        val list = seasons(
            year = 2026, until = LocalDate(2026, 5, 31), courses = courses, card = null, txs = emptyList(),
            traces = traces(txs = days.map { meal(it, "12:00") }), specialDays = emptyList(),
        )
        val spring = list.first { it.key == SeasonKey.SPRING }
        assertTrue(spring.items.any { it.title == "今年第一节课" }, "节日再多也不能把第一节课挤掉：${spring.items.map { it.title }}")
        assertTrue(spring.items.first { it.title == "今年第一节课" }.priority > spring.items.filter { it.title == "元宵" }.maxOf { it.priority })
    }

    @Test
    fun kaoyanOnlyShownForGraduatingCohort() {
        val dec = LocalDate(2026, 12, 26)
        val kaoyanDay = LocalDate(2026, 12, 19)
        val nonGrad = seasons(
            year = 2026, until = dec, courses = null, card = null, txs = emptyList(),
            traces = traces(txs = listOf(meal(kaoyanDay, "12:00"))), specialDays = emptyList(),
            includeKaoyan = false,
        ).first { it.key == SeasonKey.WINTER_END }
        assertFalse(nonGrad.items.any { it.title == "考研" }, "非毕业年级不展示考研")

        val grad = seasons(
            year = 2026, until = dec, courses = null, card = null, txs = emptyList(),
            traces = traces(txs = listOf(meal(kaoyanDay, "12:00"))), specialDays = emptyList(),
            includeKaoyan = true,
        ).first { it.key == SeasonKey.WINTER_END }
        assertTrue(grad.items.any { it.title == "考研" }, "毕业年级展示考研")

        val gaokaoDay = LocalDate(2026, 6, 7)
        val nonFresh = seasons(
            year = 2026, until = dec, courses = null, card = null, txs = emptyList(),
            traces = traces(txs = listOf(meal(gaokaoDay, "12:00"))), specialDays = emptyList(),
            includeGaokao = false,
        ).first { it.key == SeasonKey.SUMMER }
        assertFalse(nonFresh.items.any { it.title == "高考" }, "非大一新生不展示高考")

        val fresh = seasons(
            year = 2026, until = dec, courses = null, card = null, txs = emptyList(),
            traces = traces(txs = listOf(meal(gaokaoDay, "12:00"))), specialDays = emptyList(),
            includeGaokao = true, isNewIntake = true,
        )
        assertTrue(fresh.first { it.key == SeasonKey.SUMMER }.items.any { it.title == "高考" }, "大一新生展示高考")
        val freshOpening = fresh.first { it.key == SeasonKey.AUTUMN }.items.first { it.title == "开学典礼" }.line
        assertTrue("7101 个人里的一个" in freshOpening, "大一新生开学典礼不串辈：$freshOpening")
        val seniorOpening = nonFresh.let {
            seasons(
                year = 2026, until = dec, courses = null, card = null, txs = emptyList(),
                traces = traces(), specialDays = emptyList(),
            ).first { s -> s.key == SeasonKey.AUTUMN }.items.first { item -> item.title == "开学典礼" }.line
        }
        assertTrue("学号又老了一届" in seniorOpening, "老生展示学号老了一届：$seniorOpening")
    }

    @Test
    fun momentsCarrySources() {
        assertTrue(YearEvents.moments(2026).all { it.source.startsWith("http") && it.start <= it.end })
        assertTrue(YearEvents.moments(2031).isEmpty(), "没写到的年份不编")
    }

    private fun LocalDate.plusDays(n: Int) = LocalDate.fromEpochDays(toEpochDays() + n)
}

class JourneyTest {
    private fun item(name: String, score: Double, credit: Double = 2.0) =
        com.xjtu.toolbox.jwapp.ScoreItem(courseName = name, score = score.toInt().toString(), scoreValue = score, coursePoint = credit)

    private fun term(code: String, vararg items: com.xjtu.toolbox.jwapp.ScoreItem) =
        com.xjtu.toolbox.jwapp.TermScore(termCode = code, scoreList = items.toList())

    @Test
    fun labelsTermsByGradeAndCountsMadeUpCourses() {
        val j = journeyOf(listOf(
            term("2023-2024-1", item("高等数学", 52.0, 6.0), item("体育", 90.0, 1.0)),
            term("2023-2024-2", item("高等数学", 75.0, 6.0)),
            term("2023-2024-3", item("金工实习", 96.0, 2.0)),
            term("2024-2025-1", item("数据结构", 88.0, 4.0)),
        ), enrollYear = 2023)!!
        assertEquals(listOf("大一上", "大一下", "大二上"), j.terms.map { it.first }, "小学期不进曲线")
        assertEquals(4, j.courses, "同名课只算一门")
        assertEquals(13.0, j.credits, "通过的课的学分，补考过的只算一次")
        assertEquals(1, j.madeUp)
        assertEquals("金工实习", j.best?.courseName)
    }

    @Test
    fun termWithoutGpaCreditsIsLeftOffTheCurve() {
        val pf = com.xjtu.toolbox.jwapp.ScoreItem(courseName = "军训", score = "通过", passFlag = true, coursePoint = 2.0)
        val j = journeyOf(listOf(
            term("2023-2024-1", item("A", 80.0)),
            term("2023-2024-2", pf),
            term("2024-2025-1", item("B", 85.0)),
            term("2024-2025-2", item("C", 90.0)),
        ), enrollYear = 2023)!!
        assertEquals(listOf("大一上", "大二上", "大二下"), j.terms.map { it.first }, "只有通过制课的学期不画成 0.00")
    }

    @Test
    fun needsAtLeastThreeRegularTerms() {
        assertNull(journeyOf(listOf(term("2025-2026-1", item("A", 80.0)), term("2025-2026-2", item("B", 80.0))), 2025))
    }
}

class CompanionTest {
    private fun t(code: String, start: String, end: String) = KnownTerm(code, code, start, end, 18)
    private val terms = listOf(
        t("2024-2025-2", "2025-02-24", "2025-06-30"),
        t("2024-2025-3", "2025-07-01", "2025-08-01"),
        t("2025-2026-1", "2025-09-08", "2026-01-18"),
        t("2025-2026-2", "2026-03-02", "2026-07-05"),
    )

    @Test
    fun countsRegularTermsSinceInstall() {
        assertEquals(3, companionTermCount(terms, terms[3], LocalDate(2025, 4, 1)), "小学期不算")
        assertEquals(1, companionTermCount(terms, terms[3], LocalDate(2026, 3, 10)), "这学期才装")
        assertNull(companionTermCount(terms, terms[1], LocalDate(2025, 4, 1)), "小学期本身不数")
    }
}

class BuiltinTermsTest {
    @Test
    fun builtinTermsAreConsistent() {
        assertTrue(BUILTIN_TERMS.any { it.code == HISTORY_FLOOR }, "往期起点必须在内置表里")
        BUILTIN_TERMS.forEach { t ->
            assertTrue(Regex("""^\d{4}-\d{4}-[123]$""").matches(t.code), t.code)
            assertEquals(t.startDate.toEpochDays() + t.weeks * 7 - 1, t.endDate.toEpochDays(), "${t.code} 的结束日 = 开学 + 周数")
        }
        assertEquals(BUILTIN_TERMS.sortedBy { it.start }, BUILTIN_TERMS, "按时间排")
        assertEquals(LocalDate(2026, 7, 5), BUILTIN_TERMS.first { it.code == "2025-2026-2" }.endDate)
    }
}
