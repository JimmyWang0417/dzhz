package com.xjtu.toolbox.notification

import kotlin.test.Test
import kotlin.test.assertEquals

/** 列表条目的标题、日期和链接，按各学院实际的模板写。 */
class NoticeListTitleTest {

    private fun items(source: NotificationSource, html: String) =
        CampusNoticeSite(source).page(1, { false }) { html }.items

    private fun check(source: NotificationSource, html: String, titles: List<String>, dates: List<String>) {
        val items = items(source, html)
        assertEquals(titles, items.map { it.title })
        assertEquals(dates, items.map { it.date.toString() }, "日期不受影响")
    }

    /** 已读、去重、收纳都按链接认同一条通知：同一篇从列表第一页、第二页看到，链接必须一样，不能带着 `..`。 */
    @Test
    fun `相对链接去掉两个点，各种写法落到同一个地址`() {
        fun links(vararg hrefs: String) =
            items(NotificationSource.JWC, list("list", *hrefs.map { """<a href="$it">关于开展课程建设的通知</a>""" }.toTypedArray())).map { it.link }
        assertEquals(
            listOf(
                "https://dean.xjtu.edu.cn/info/1175/1.htm",
                "https://dean.xjtu.edu.cn/info/1175/2.htm",
                "https://dean.xjtu.edu.cn/jxxx/info/1175/3.htm",
                "https://dean.xjtu.edu.cn/content.jsp?urltype=a.b&wbnewsid=4",
            ),
            links("../info/1175/1.htm", "/jxxx/jxtz2/../../info/1175/2.htm", "./info/1175/3.htm", "../../content.jsp?urltype=a.b&wbnewsid=4"),
        )
    }

    private fun list(container: String, vararg rows: String) =
        "<html><body><div class=\"$container\"><ul>${rows.joinToString("") { "<li>$it</li>" }}</ul></div>" +
            "<p>页脚文字，凑够页面长度，免得被当成空页面。页脚文字，凑够页面长度，免得被当成空页面。</p></body></html>"

    @Test
    fun `航天：标题在 h3，不拿正文摘要当标题`() {
        fun row(id: Int, monthDay: String, title: String) = """<a href="../info/1093/$id.htm">
            <div class="tz-date"><span>2026</span><b>$monthDay</b><div class="tz-arrow"></div></div>
            <div class="tz-tx"><h3>$title</h3><p>各位同学：这是正文摘要，$title 参见附件。</p></div>
            <div class="clear"></div></a>"""
        check(
            NotificationSource.AERO,
            list("tzgg", row(1, "12-14", "拟录取名单公示"), row(2, "11-09", "资格考核实施办法"), row(3, "10-30", "招生实施细则")),
            listOf("拟录取名单公示", "资格考核实施办法", "招生实施细则"),
            listOf("2026-12-14", "2026-11-09", "2026-10-30"),
        )
    }

    @Test
    fun `能动、机械：同一个链接里的日期不粘进标题`() {
        fun epe(id: Int, date: String, title: String) =
            """<a href="../info/1012/$id.htm"><span>$date</span><h3>$title</h3></a>"""
        check(
            NotificationSource.EPE,
            list("list", epe(1, "2026-12-24", "材料评议结果公示"), epe(2, "2026-12-18", "奖助金公示"), epe(3, "2026-12-10", "评定工作安排")),
            listOf("材料评议结果公示", "奖助金公示", "评定工作安排"),
            listOf("2026-12-24", "2026-12-18", "2026-12-10"),
        )
        fun me(id: Int, day: String, title: String) =
            """<a href="../info/1012/$id.htm"><time class="times"><span>$day</span>2026.11</time><h4>$title</h4></a>"""
        check(
            NotificationSource.ME,
            list("nyrCon", me(1, "11", "选拔录取工作完成"), me(2, "06", "奖学金评定结果公示"), me(3, "02", "竞赛报名通知")),
            listOf("选拔录取工作完成", "奖学金评定结果公示", "竞赛报名通知"),
            listOf("2026-11-11", "2026-11-06", "2026-11-02"),
        )
    }

    @Test
    fun `日期容器的 class 不分大小写，只写了年月的算没有日期`() {
        fun row(id: Int, date: String) = """<a href="../info/1012/$id.htm">第 $id 条通知的标题</a>$date"""
        val items = items(
            NotificationSource.SOM,
            list(
                "tzgg",
                row(1, """<div class="newsDate"><b>05</b><i>2026-12</i></div>"""),
                row(2, """<div class="ListTime"><b>28</b><i>2026-11</i></div>"""),
                row(3, """<div class="date">2012-11</div>"""),
            ),
        )
        assertEquals(listOf(true, true, false), items.map { it.dated })
        assertEquals(listOf("2026-12-05", "2026-11-28"), items.filter { it.dated }.map { it.date.toString() })
    }

    @Test
    fun `原来的取法不变：title 属性优先，没有标题标签时用 p 或链接文字`() = check(
        NotificationSource.SOM,
        list(
            "tzgg",
            """<a href="../info/1/1.htm" title="完整的标题属性"><h3>完整的标题…</h3></a><span>2026-12-05</span>""",
            """<a href="../info/1/2.htm"><h3> </h3><p>段落里的标题</p></a><span>2026-12-04</span>""",
            """<a href="../info/1/3.htm">直接写在链接里</a><span>2026-12-03</span>""",
        ),
        listOf("完整的标题属性", "段落里的标题", "直接写在链接里"),
        listOf("2026-12-05", "2026-12-04", "2026-12-03"),
    )
}
