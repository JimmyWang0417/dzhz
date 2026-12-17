package com.xjtu.toolbox.termreport

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学期总结文案的措辞底线：按多个种子、好坏两组数据把每个槽位的候选句都渲染一遍。
 * 拦两类句子：煽情空泛的套话；拿个人状况开玩笑、同情或居高临下的说法。
 */
class TermReportCopyTest {

    private val cliches = listOf(
        "旅程", "温柔", "致敬", "闪闪发光", "新的自己", "值得", "珍贵", "稀缺品",
        "被看见", "写满了", "最大的天赋", "人间烟火", "运气都不会太差", "会感谢你",
        "也是一种自律", "这不是运气", "长在身上", "意志力满分", "身体是本钱",
        "朝夕相处", "主旋律", "一段熬过的夜", "记得你的努力", "每一次起床都算数",
        "选课的胜利", "懂得生活", "从胃开始", "一种本事", "生活就在哪",
        "泰山不让土壤", "这座山上的土", "由同学做给同学", "说一句话也算", "谢谢你", "挺乐意",
        "一整个学期的投入", "忙着生活", "收获了别的", "不止绩点", "你做到了",
        "陪你温暖前行", "都替你记着呢", "多多关照", "一门一门", "一顿一顿", "一场一场",
        "稳稳当当", "踏踏实实", "桩桩件件", "安安静静", "明明白白", "顺顺利利", "忙忙碌碌", "痛痛快快", "平平安安",
    )

    /** 同情口吻，或拿出勤、成绩、花钱戳痛处的说法。摸鱼、修仙、续命这类自嘲式的俏皮话不在此列。 */
    private val hurtful = listOf(
        "可怜", "心疼", "惨", "又挂", "吃土", "面子", "佛系", "掉线", "掉链子",
        "失手", "滑坡", "捡来", "扛不住", "有点稀", "工具人",
    )

    /** 示例数据之外再造一组「数据不好」的：出勤低、成绩下滑有挂科、待办完成少、夜宵多、游戏久。 */
    private fun variants(): List<TermReport> {
        val good = demoTermReport()
        val bad = good.copy(
            attendance = good.attendance?.copy(rate = 0.62f, late = 9, absent = 6, normal = 20),
            grades = good.grades?.copy(gpa = 2.41, previousGpa = 3.02, failed = 2, top95 = 0, average = 68.0),
            todos = good.todos?.copy(created = 30, done = 6, overdue = 9),
            card = good.card?.copy(spend = 9800.0, meal = good.card?.meal?.copy(lateNights = 40, breakfastDays = 3)),
            games = good.games?.copy(minutes = 3000),
            usage = good.usage?.copy(lateLaunches = 60),
            agent = good.agent?.copy(lateNight = 80),
        )
        return listOf(good, bad)
    }

    private fun texts(report: TermReport): String {
        val next = report.nextTerm()
        return buildString {
            append(report.toHtml())
            report.titleCandidates().forEach { append(it.name).append(it.reason) }
            report.eggs().forEach { append(it.second) }
            report.advice().forEach(::append)
            (next.keep + next.tries).forEach(::append)
            next.goals.forEach { append(it.second) }
            report.persona()?.let { append(it.desc) }
        }
    }

    private fun hits(words: List<String>): List<String> =
        variants().flatMap { base ->
            // 文案不再按种子随机挑：每种数据形态只有一种读法，逐个变体查一遍就够
            words.filter { it in texts(base) }
        }.distinct()

    @Test
    fun `各槽位候选句不含套话`() {
        val found = hits(cliches)
        assertTrue("文案里还有套话：$found", found.isEmpty())
    }

    @Test
    fun `不拿个人状况开玩笑也不同情`() {
        val found = hits(hurtful)
        assertTrue("文案里还有带刺或怜悯的说法：$found", found.isEmpty())
    }

    @Test
    fun `兜底称号说明不含套话`() {
        val empty = demoTermReport().copy(courses = null, card = null, grades = null, attendance = null,
            todos = null, agent = null, games = null, usage = null, fitness = null, library = null, study = null, major = null)
        val title = empty.mainTitle()
        val text = title.name + title.reason
        assertTrue(text, (cliches + hurtful).none { it in text })
    }

    @Test
    fun `体测学年匹配准确`() {
        assertTrue(fitnessLabelMatchesTerm("2025-2026学年 · 良好", "2025-2026-1"))
        assertTrue(fitnessLabelMatchesTerm("2025-2026学年 · 良好", "2025-2026-2"))
        assertTrue(fitnessLabelMatchesTerm("2025 · 优秀", "2025-2026-1"))
        assertTrue(fitnessLabelMatchesTerm("2025学年 · 及格", "2025-2026-2"))
        assertTrue(!fitnessLabelMatchesTerm("2024-2025学年 · 优秀", "2025-2026-1"))
        assertTrue(!fitnessLabelMatchesTerm("2024 · 优秀", "2025-2026-1"))
    }

    @Test
    fun `按学期标的体测只归那个学期`() {
        assertTrue(fitnessLabelMatchesTerm("2026-2027第一学期 · 不及格", "2026-2027-1"))
        assertTrue(!fitnessLabelMatchesTerm("2026-2027第一学期 · 不及格", "2026-2027-2"))
        assertTrue(!fitnessLabelMatchesTerm("2026-2027第一学期 · 不及格", "2025-2026-2"))
        assertTrue(fitnessLabelMatchesTerm("2026-2027第二学期", "2026-2027-2"))
        assertTrue(fitnessLabelMatchesTerm("2026-2027-2", "2026-2027-2"))
        assertTrue(!fitnessLabelMatchesTerm("2026-2027-1", "2026-2027-2"))
        assertTrue(!fitnessLabelMatchesTerm("2026-2027学年", "2026-2027-3"))
    }

    @Test
    fun `新模块已接入称号且总结海报在致谢页之前`() {
        val report = demoTermReport()
        val titles = report.titleCandidates().map { it.name + it.reason }.joinToString("\n")
        assertTrue("缺少图书馆称号", "图书馆" in titles || "专属座位" in titles || "坐了" in titles)
        assertTrue("缺少作业考试称号", "截止前 3 小时" in titles || "学辅资料" in titles || "考了" in titles)
        // 转专业不再单独给称号（分流、转段、转专业一律只说事实），写在学期之最里
        assertTrue("学期之最缺少新专业", report.highlights().any { "来到新专业" in it })

        val html = report.toHtml()
        val posterIdx = html.indexOf("id=\"poster-slide\"")
        val projectIdx = html.indexOf("data-toc=\"关于岱宗盒子\"")
        assertTrue("总结海报应排在关于岱宗盒子之前", posterIdx in 0 until projectIdx)
        assertTrue("应包含进度条与章节目录", "id=\"pfill\"" in html && "id=\"drawer\"" in html)
        assertTrue("不应再有左下角页码胶囊", "id=\"pnav\"" !in html)
    }

    @Test
    fun `分享打码盖住 GPA 目标、均分和年度曲线上的金额`() {
        val term = demoTermReport().toHtml()
        assertTrue("写给下学期的 GPA 目标要能打码", ">GPA</div><div class=\"v sens\">" in term)
        assertTrue("均分要能打码", ">均分</div><div class=\"v sens\">" in term)
        val year = demoYearReport().toHtml()
        assertTrue("年度曲线最高点的金额要能打码", "class=\"pk sens\"" in year)
        assertTrue("SVG 里的数字靠 fill 藏", "body.private svg .sens{fill:transparent" in year)
    }

    @Test
    fun `残缺校园卡流水在 HTML 中显式提示`() {
        val partial = demoTermReport().let { it.copy(card = it.card?.copy(isPartial = true)) }
        val html = partial.toHtml()
        assertTrue("残缺流水应提示起始日期", "这台手机上的流水从" in html && "前面的没算进来" in html)
    }
}
