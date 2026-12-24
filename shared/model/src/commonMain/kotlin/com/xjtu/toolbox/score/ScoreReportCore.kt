package com.xjtu.toolbox.score

import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.util.encodeUrlComponent
import kotlin.time.Clock

/** FineReport 成绩分页协议，由各端提供当前教务会话内的 GET。 */
class ScoreReportCore(private val get: suspend (url: String) -> String) {
    suspend fun getReportedGrade(studentId: String, filterTerms: List<String>? = null): List<ReportedGrade> {
        val initHtml = get("$REPORT_URL?reportlet=bkdsglxjtu/XAJTDX_BDS_CJ.cpt&xh=${encodeUrlComponent(studentId)}")
        val sessionId = REGISTER.find(initHtml)?.groupValues?.get(1)
            ?: SESSION_ID.find(initHtml)?.groupValues?.get(1)
            ?: error("FR Session ID 未找到")

        suspend fun page(number: Int): String {
            val now = Clock.System.now().toEpochMilliseconds()
            return get("$REPORT_URL?_=$now&__boxModel__=true&op=page_content&sessionID=$sessionId&pn=$number")
        }

        val firstPage = page(1)
        val totalPages = TOTAL_PAGES.find(firstPage)?.groupValues?.get(1)?.toInt() ?: 1
        val grades = buildList {
            addAll(parseCourses(firstPage))
            for (number in 2..totalPages) addAll(parseCourses(page(number)))
        }
        return if (filterTerms == null) grades else grades.filter { it.term in filterTerms }
    }

    private fun parseCourses(html: String): List<ReportedGrade> = buildList {
        var term: String? = null
        for (row in HtmlDom.parseBody(html).elements()) {
            // FineReport 也可能省略 tbody，由浏览器补出。
            if (row.tag != "tr" || row.parent?.tag !in setOf("table", "tbody")) continue
            val cells = row.children().filter { it.tag == "td" }
            if (cells.size == 1) {
                termCodeFromHeading(cells[0].text().trim().replace('\u3000', ' '))?.let { term = it }
                continue
            }
            val currentTerm = term ?: continue
            if (cells.size < 3) continue
            val course = cells[0].text().trim().replace('\u3000', ' ')
            if (course in setOf("课程", "学分", "成绩")) continue
            val credit = cells[1].text().trim().toDoubleOrNull() ?: continue
            val score = cells[2].text().trim().replace('＋', '+').replace('－', '-').replace('—', '-')
            add(ReportedGrade(course, credit, score, ScoreCalculator.scoreToGpa(score), currentTerm))
        }
    }

    companion object {
        private val REPORT_URL = JwxtEndpoint.REPORT.url
        private val REGISTER = Regex("""FR\.SessionMgr\.register\(\s*['"](\d+)['"]""", RegexOption.IGNORE_CASE)
        private val SESSION_ID = Regex("""sessionID=(\d+)""", RegexOption.IGNORE_CASE)
        private val TOTAL_PAGES = Regex("""FR\._p\.reportTotalPage\s*=\s*(\d+)""")

        /**
         * 学期标题 → 学期代码 `2024-2025-N`。不是学期标题返回 null。
         *
         * 以前只认「1 学期」「第一学期」：小学期的标题写的是「夏季学期」「暑期学期」「小学期」
         * 这类，一个数字都没有，整行被跳过、学期没切换，小学期的课就混进了前一个（春季）学期。
         * 现在季节字也认；实在认不出的写法原样留作代码，至少单独成组，不再并进上一学期。
         */
        internal fun termCodeFromHeading(text: String): String? {
            // 暑假重修、补考也会出成绩，标题可能只写「暑假」不带「学期」两个字。
            // 和成绩页（教务接口）的学期代码对齐：暑假 = 4（见 XjtuTime.displayTerm）
            SUMMER_RE.find(text)?.let {
                return "${it.groupValues[1]}-${it.groupValues[2]}-4"
            }
            val m = TERM_RE.find(text) ?: return null
            val y1 = m.groupValues[1]
            val y2 = m.groupValues[2]
            val label = m.groupValues[3]
            val no = parseTermNumber(label)
            return when {
                no != null -> "$y1-$y2-$no"
                label.isNotBlank() -> "$y1-$y2-$label"
                else -> null
            }
        }

        private fun parseTermNumber(label: String): Int? =
            label.toIntOrNull()
                ?: DIGIT_TERM_RE.find(label)?.groupValues?.get(1)?.toIntOrNull()
                ?: CN_TERM_RE.find(label)?.groupValues?.get(1)?.let { CN_NUM_MAP[it] }
                ?: seasonTermNumber(label)

        private fun seasonTermNumber(label: String): Int? = when {
            "秋" in label -> 1
            "春" in label -> 2
            "夏" in label || "暑" in label || "小" in label || "短" in label -> 3
            else -> null
        }

        private val CN_NUM_MAP = mapOf("一" to 1, "二" to 2, "三" to 3, "四" to 4)
        private val SUMMER_RE = Regex("""(\d{4})\s*-\s*(\d{4})\s*学年\s*暑假""")
        private val TERM_RE = Regex("""(\d{4})\s*-\s*(\d{4})\s*学年\s*(.*?)\s*学期""")
        private val DIGIT_TERM_RE = Regex("""第\s*(\d)""")
        private val CN_TERM_RE = Regex("""第\s*([一二三四])""")
    }
}
