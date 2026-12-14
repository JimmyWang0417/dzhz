package com.xjtu.toolbox.termreport

import kotlinx.datetime.LocalDate

/**
 * 年度总结里「这一年，交大和你」「你和这些同学」两页用的外部事实：只收和交大、和学生直接相关、有官方来源的。
 * 不收政治、灾难、争议话题，也不收还没定论的消息（比如推迟没推迟说法不一的发射）。
 *
 * 每条都配上来源，以后核对或加新的一年照这个格式写。人数口径打架的年份写约数，不写假精确。
 * 写死在源码里，跟版本走；新的一年在年底前补一份。
 */
internal object YearEvents {

    enum class Kind { XJTU, STUDENT }

    /**
     * 一个有日期的事件。[line] 是事件本身怎么说；页面上会在后面接一句「那天你……」（本机有那天的记录才放）。
     */
    data class Event(val date: LocalDate, val title: String, val line: String, val kind: Kind, val source: String)

    /** 一届本科新生的人数（文案里直接用的说法）和开学典礼日期（知道的话）。 */
    data class Intake(val people: String, val opening: LocalDate? = null, val note: String? = null)

    data class Graduation(val undergrad: Int, val undergradDay: LocalDate, val postgrad: Int, val postgradDay: LocalDate)

    /** 本科各届入学人数。 */
    val undergradIntake: Map<Int, Intake> = mapOf(
        // 教学质量报告 5995，录取数据汇总 6137，口径不一：写约数
        2022 to Intake("6000 名左右"),
        // 教学质量报告 6098，次年新生大数据里的同比 6238
        2023 to Intake("6000 多名"),
        // https://news.qq.com/rain/a/20240826A029P300（2024 级本科新生大数据：6229 人）
        2024 to Intake("6229 名"),
        // https://zhuanlan.zhihu.com/p/1951674811081298782（2025 级本科新生大数据：6464 人）
        2025 to Intake("6464 名"),
        // http://news.xjtu.edu.cn/info/1219/234730.htm（校长讲话：7101 名，含 372 名国际学生；新生大数据的 6729 是不含国际学生的数）
        2026 to Intake("7101 名", LocalDate(2026, 9, 13), "其中 372 名国际学生，来自 38 个国家和地区"),
    )

    /** 研究生各届入学人数（只收到有官方数的）。 */
    val postgradIntake: Map<Int, Intake> = mapOf(
        // http://news.xjtu.edu.cn/info/1033/234728.htm
        2026 to Intake("11482 名", LocalDate(2026, 9, 12)),
    )

    val graduation: Map<Int, Graduation> = mapOf(
        // http://news.xjtu.edu.cn/info/1002/233172.htm（本科 4849 名）· https://news.xjtu.edu.cn/info/1033/233193.htm（研究生 7796 名）
        2026 to Graduation(4849, LocalDate(2026, 6, 24), 7796, LocalDate(2026, 6, 25)),
    )

    /** 全国这一年的高校毕业生人数（万人）。https://www.news.cn/20251120/ead0f25dff2948dfa7f01fa78f207882/c.html */
    val nationalGraduates: Map<Int, Int> = mapOf(2026 to 1270)

    /** 全国高考报名人数（万人）。https://news.bjd.com.cn/2026/06/03/11783530.shtml */
    val gaokao: Map<Int, Pair<LocalDate, Int>> = mapOf(2026 to (LocalDate(2026, 6, 7) to 1290))

    /** 年度流行语第一名和一句解释（《咬文嚼字》）。https://m.thepaper.cn/newsDetail_forward_34599888 */
    val wordOfYear: Map<Int, Pair<String, String>> = mapOf(
        2026 to ("词元" to "人工智能计量和定价的最小单位；这一年的十大流行语里有 5 个和 AI 有关"),
    )

    fun events(year: Int): List<Event> = when (year) {
        2026 -> listOf(
            Event(LocalDate(2026, 4, 8), "交大 130 岁", "西安交通大学建校 130 周年，也是西迁 70 周年", Kind.XJTU,
                "https://news.xjtu.edu.cn/info/1033/230676.htm"),
            Event(LocalDate(2026, 6, 7), "高考", "全国 1290 万人走进高考考场", Kind.STUDENT,
                "https://news.bjd.com.cn/2026/06/03/11783530.shtml"),
            Event(LocalDate(2026, 6, 13), "四六级", "上半年大学英语四六级笔试", Kind.STUDENT,
                "https://m.gmw.cn/2026-09/09/content_1304561777.htm"),
            Event(LocalDate(2026, 6, 14), "校园开放日", "第六届校园开放日，兴庆校区向社会敞开", Kind.XJTU,
                "https://www.eol.cn/shaanxi/shxgd/202606/t20260608_2742523.shtml"),
            Event(LocalDate(2026, 6, 24), "毕业典礼", "4849 名本科同学在兴庆校区毕业", Kind.XJTU,
                "http://news.xjtu.edu.cn/info/1002/233172.htm"),
            Event(LocalDate(2026, 9, 13), "开学典礼", "7101 名本科新同学在兴庆校区开学", Kind.XJTU,
                "http://news.xjtu.edu.cn/info/1219/234740.htm"),
            Event(LocalDate(2026, 12, 12), "四六级", "下半年大学英语四六级笔试", Kind.STUDENT,
                "https://m.gmw.cn/2026-09/09/content_1304561777.htm"),
            Event(LocalDate(2026, 12, 19), "考研", "2027 年研究生考试初试（12 月 19—20 日）", Kind.STUDENT,
                "https://m.gmw.cn/2026-09/24/content_1304567613.htm"),
        )
        else -> emptyList()
    }

    /**
     * 季节里校园的那件事：樱花节、梧桐节、第一场雪。年度总结的四季页以它开头，后面接一句「那几天你……」。
     * [title] 是页面上的小标题，[line] 是场景本身怎么说（本机那几天没记录时用）；
     * [span] 是接「你」那句的开头（「樱花开的那周，你……」）。只收有报道的；没写到的年份季节页用通用的开头。
     */
    data class Moment(val start: LocalDate, val end: LocalDate, val title: String, val line: String, val span: String, val source: String)

    fun moments(year: Int): List<Moment> = when (year) {
        2026 -> listOf(
            Moment(LocalDate(2026, 3, 28), LocalDate(2026, 4, 3), "第五届春见樱花节",
                "兴庆、雁塔、创新港的樱花一起开了", "樱花开的那周",
                "http://news.xjtu.edu.cn/info/1033/230262.htm"),
            Moment(LocalDate(2026, 11, 23), LocalDate(2026, 11, 29), "第八届金色梧桐节",
                "梧桐道一片金黄", "梧桐节那周",
                "https://www.chinanews.com.cn/sh/2026/11-29/10739488.shtml"),
            // 首场降雪的日期各家说法差一天（华商网写 7 日长安区，新浪写 8 日市区）：两天一起算，文案不写具体哪天
            Moment(LocalDate(2026, 12, 7), LocalDate(2026, 12, 8), "今冬第一场雪",
                "大雪节气前后，西安下了今冬第一场雪", "下雪那两天",
                "https://news.hsw.cn/system/2026/1207/1979651.shtml · https://www.sina.cn/weibo/detail/5373791699469763.html"),
        )
        else -> emptyList()
    }

    /** 世界杯决赛：哪天、北京时间几点开球。https://www.news.cn/sports/20251207/962a64773097449c9dc01477522fbed2/c.html */
    val worldCupFinal: Map<Int, Pair<LocalDate, Int>> = mapOf(2026 to (LocalDate(2026, 7, 20) to 3))

    /** 1956 年交大从上海西迁；到 [year] 是第几年。 */
    fun westMigrationYears(year: Int) = year - 1956

    /** 建校于 1896 年。 */
    fun schoolAge(year: Int) = year - 1896
}
