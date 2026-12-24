package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.TermAgenda
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1036：落在考试、学期、课表、节气、陪伴这些真事上的闲话。 */
class ChatterFactLinesTest {

    private fun texts(now: LocalDateTime, facts: ChatterFacts) =
        ChatterPool.situational(now, null, null, facts).map { it.text }

    private fun at(m: Int, d: Int, h: Int, min: Int = 0, y: Int = 2027) = LocalDateTime(y, m, d, h, min)

    private val gaoshu = ChatterFacts.Exam("高数", LocalDate(2027, 1, 8), LocalTime(9, 0), LocalTime(11, 0), "主楼A")
    private val dawu = ChatterFacts.Exam("大物", LocalDate(2027, 1, 12), LocalTime(14, 0), LocalTime(16, 0), "")

    @Test
    fun `考试当天开考前报时间和考场，开考后不再说`() {
        val facts = ChatterFacts(exams = listOf(gaoshu, dawu))
        assertTrue(texts(at(1, 8, 7, 30), facts).contains("高数九点开考，主楼A"))
        assertTrue(texts(at(1, 8, 9, 10), facts).none { "开考" in it })
    }

    @Test
    fun `课名放不下就换成不带课名的说法`() {
        val long = ChatterFacts.Exam("工程热力学与传热学（双语）", LocalDate(2027, 1, 8), LocalTime(14, 0), null, "创新港涵英楼")
        val lines = texts(at(1, 8, 8), ChatterFacts(exams = listOf(long)))
        assertTrue(lines.toString(), lines.contains("今天下午两点有考试"))
        assertTrue(lines.all { it.length <= ChatterPool.MAX_CHARS })
    }

    @Test
    fun `一门考完、后面还有，说下一门哪天`() {
        val facts = ChatterFacts(exams = listOf(gaoshu, dawu))
        assertTrue(texts(at(1, 8, 15), facts).contains("高数考完了，下一门周二"))
        // 考完第二天还说，第三天不说了
        assertTrue(texts(at(1, 9, 10), facts).contains("高数考完了，下一门周二"))
        assertTrue(texts(at(1, 10, 10), facts).none { "下一门" in it })
    }

    @Test
    fun `最后一门考完两天内说全结束了`() {
        val facts = ChatterFacts(exams = listOf(gaoshu, dawu), termFinalFrom = LocalDate(2026, 12, 28))
        assertFalse(texts(at(1, 12, 15), facts).contains("这学期的考试，全结束了"))
        assertTrue(texts(at(1, 12, 17), facts).contains("这学期的考试，全结束了"))
        assertTrue(texts(at(1, 14, 10), facts).contains("这学期的考试，全结束了"))
        assertFalse(texts(at(1, 15, 10), facts).contains("这学期的考试，全结束了"))
        // 还有没排日期的场次就不算全结束
        assertFalse(texts(at(1, 13, 10), facts.copy(undatedExams = true)).contains("这学期的考试，全结束了"))
    }

    @Test
    fun `学期中间考完只说排好的考完了`() {
        // 只有一门半学期课，期中就考完：不说「这学期」，后面再排出考试也不算说错
        val mid = ChatterFacts.Exam("创新实践", LocalDate(2026, 10, 30), LocalTime(9, 0), LocalTime(11, 0), "")
        val lines = texts(at(10, 31, 10, y = 2026), ChatterFacts(exams = listOf(mid), termFinalFrom = LocalDate(2026, 12, 28)))
        assertTrue(lines.contains("排好的考试，都考完了"))
        assertFalse(lines.contains("这学期的考试，全结束了"))
        // 不知道学期什么时候结束，也用稳妥的说法
        assertTrue(texts(at(1, 13, 10), ChatterFacts(exams = listOf(gaoshu, dawu))).contains("排好的考试，都考完了"))
    }

    @Test
    fun `上满一天傍晚下课才说收工，只有一节早八的不说`() {
        val full = ChatterFacts(today = listOf(ChatterFacts.Slot("a", 1, 2), ChatterFacts.Slot("b", 3, 4), ChatterFacts.Slot("c", 7, 8)))
        assertTrue(texts(at(3, 3, 19), full).contains("最后一节下了，今天收工"))
        val one = ChatterFacts(today = listOf(ChatterFacts.Slot("a", 1, 2)))
        val lines = texts(at(3, 3, 13), one)
        assertTrue(lines.contains("今天的课上完了"))
        assertFalse(lines.contains("最后一节下了，今天收工"))
    }

    @Test
    fun `学期头一天、最后一节、早八多`() {
        val facts = ChatterFacts(termFirstCourse = "线性代数", lastSessionToday = listOf("大物"), earlyEightsThisWeek = 4)
        val lines = texts(at(3, 1, 9), facts) // 周一
        assertTrue(lines.contains("新学期第一节：线性代数"))
        assertTrue(lines.contains("大物这学期最后一节了"))
        assertTrue(lines.contains("这周早八有四个"))
        assertTrue(texts(at(3, 6, 9), facts).none { "早八有" in it }) // 周六
        assertTrue(texts(at(3, 1, 9), facts.copy(earlyEightsThisWeek = 3)).none { "早八有" in it })
    }

    @Test
    fun `节气日期与公历对得上`() {
        assertEquals(LocalDate(2026, 1, 20), ChatterPool.solarTermDate(2026, ChatterPool.SolarTerm.DAHAN))
        assertEquals(LocalDate(2026, 2, 4), ChatterPool.solarTermDate(2026, ChatterPool.SolarTerm.LICHUN))
        assertEquals(LocalDate(2026, 4, 5), ChatterPool.solarTermDate(2026, ChatterPool.SolarTerm.QINGMING))
        assertEquals(LocalDate(2026, 6, 21), ChatterPool.solarTermDate(2026, ChatterPool.SolarTerm.XIAZHI))
        assertEquals(LocalDate(2027, 2, 4), ChatterPool.solarTermDate(2027, ChatterPool.SolarTerm.LICHUN))
        assertEquals(LocalDate(2027, 4, 5), ChatterPool.solarTermDate(2027, ChatterPool.SolarTerm.QINGMING))
    }

    @Test
    fun `立春前三天说快立春了，当天不说`() {
        assertTrue(texts(at(2, 1, 10), ChatterFacts()).contains("快立春了"))
        assertFalse(texts(at(2, 4, 10), ChatterFacts()).contains("快立春了"))
        assertTrue(texts(at(1, 21, 10), ChatterFacts()).contains("大寒前后，一年最冷"))
        assertFalse(texts(at(1, 22, 10), ChatterFacts()).contains("大寒前后，一年最冷"))
    }

    @Test
    fun `不介绍手机功能的端，别的都说过了也有话说`() {
        val now = at(12, 17, 10)
        val said = generateSequence { ChatterPool.pick(now, emptyList(), null, null, promos = false) }.take(400).map { it.id }.toSet()
        assertTrue(said.isNotEmpty() && said.none { it.startsWith("app_") })
        // 平常的句子最近都说过：带宣传的端这时只剩宣传句可抽
        repeat(20) { assertFalse(ChatterPool.pick(now, said.toList(), null, null, promos = false)!!.id.startsWith("app_")) }
    }

    @Test
    fun `初次见面、安装周年、隔一周再见优先说，说过不再说`() {
        val now = at(12, 17, 10)
        assertEquals("初次见面，我是小岱", ChatterPool.pick(now, emptyList(), null, null, ChatterFacts(firstChatter = true))?.text)
        assertNotEquals("me_intro", ChatterPool.pick(now, emptyList(), null, null, ChatterFacts(firstChatter = true, onceShown = setOf("intro")))?.id)
        assertEquals(
            "装上岱宗盒子两年了",
            ChatterPool.pick(now, emptyList(), null, null, ChatterFacts(installedOn = LocalDate(2025, 12, 17)))?.text,
        )
        assertTrue(texts(now, ChatterFacts(daysSinceLastOpen = 6)).none { "上次见" in it })

        // 本进程里说过一次（首屏问候的快照还是旧的）也不再说
        val away = ChatterFacts(daysSinceLastOpen = 10)
        val line = ChatterPool.pick(at(5, 9, 10, y = 2031), emptyList(), null, null, away)
        assertEquals("上次见还是十天前", line?.text)
        ChatterPool.reportShown(line!!)
        assertNotEquals("me_absent", ChatterPool.pick(at(5, 9, 10, y = 2031), emptyList(), null, null, away)?.id)
    }

    @Test
    fun `学期第一个有课的日子、某门课最后一次、本周早八天数`() {
        fun course(name: String, day: Int, section: Int, weeks: Int) =
            CourseItem(courseName = name, weekBits = "1".repeat(weeks), dayOfWeek = day, startSection = section, endSection = section + 1)
        val agenda = TermAgenda(
            termCode = "2026-2027-1",
            courses = listOf(
                course("线性代数", 1, 1, 16),
                course("体育", 2, 1, 16),
                course("大物", 3, 3, 10),
                course("英语", 4, 1, 16),
                course("写作", 5, 1, 16),
            ),
            start = LocalDate(2026, 8, 24),
            totalWeeks = 18,
        )
        val day1 = ChatterFactsLoader.termFacts(agenda, LocalDate(2026, 8, 24))
        assertEquals("线性代数", day1.firstCourse)
        assertEquals(4, day1.earlyEights)
        assertNull(ChatterFactsLoader.termFacts(agenda, LocalDate(2026, 8, 25)).firstCourse)
        // 第 10 周周三：大物最后一次
        assertEquals(listOf("大物"), ChatterFactsLoader.termFacts(agenda, LocalDate(2026, 10, 28)).lastToday)
        assertEquals(emptyList<String>(), ChatterFactsLoader.termFacts(agenda, LocalDate(2026, 10, 21)).lastToday)

        // 没有开学日期时每天都会拿到同星期的全部课，三样都不说
        val noStart = TermAgenda(agenda.termCode, agenda.courses, start = null, totalWeeks = 18)
        assertEquals(ChatterFactsLoader.TermFacts(null, emptyList(), 0), ChatterFactsLoader.termFacts(noStart, LocalDate(2027, 1, 25)))
        // 18 周的学期，最后三周从第 16 周周一起
        assertEquals(LocalDate(2026, 12, 7), ChatterFactsLoader.finalWeeksFrom(agenda))
        assertNull(ChatterFactsLoader.finalWeeksFrom(noStart))
    }
}
