package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.requireArr
import com.xjtu.toolbox.util.requireObj
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeString
import com.xjtu.toolbox.util.stringValue
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** 教务课表和考试的响应解析。调用端负责会话校验、JSON 解码、请求和缓存。 */
object JwxtScheduleParser {

    private val termCodePattern = Regex("""\d{4}-\d{4}-\d""")

    fun isTermCode(term: String): Boolean = termCodePattern.matches(term)

    fun requireTermCode(term: String): String {
        check(isTermCode(term)) { "学期号形状不对：$term" }
        return term
    }

    /** 暑假沿用刚结束的春季学期。 */
    fun termFromDate(today: LocalDate): String {
        val year = XjtuTime.currentAcademicYear(today)
        return XjtuTime.expectedTermCode(today) ?: "$year-${year + 1}-2"
    }

    /** 合法空数组返回 null，由调用端按日期兜底。 */
    fun currentTerm(root: JsonObject): TermOption? {
        val row = root.requireObj("datas").requireObj("dqxnxq").requireArr("rows")
            .firstOrNull()?.jsonObject ?: return null
        val code = row["DM"].safeString().trim()
        check(code.isNotEmpty()) { "教务未返回当前学期代码" }
        return TermOption(code, row["MC"]?.stringValue ?: code)
    }

    /** 按上游顺序投影，课表学期列表的限额和兜底由调用端处理。 */
    fun termList(root: JsonObject): List<TermOption> =
        root.obj("datas")?.obj("xnxqcx")?.arr("rows").orEmpty().map { element ->
            val row = element.jsonObject
            val code = row["DM"].stringValue
            TermOption(code, row["MC"]?.stringValue ?: code)
        }

    fun termStart(root: JsonObject, term: String): TermStartData {
        val row = root.obj("datas")?.obj("cxjcs")?.arr("rows")?.firstOrNull()?.jsonObject
            ?: error("教务未返回学期起点（$term）")
        val date = row["XQKSRQ"].safeString().trim().substringBefore(' ')
        check(date.isNotEmpty()) { "教务未返回学期开始日期（$term）" }
        val totalWeeks = (row["ZZC"] as? JsonPrimitive)?.content?.toIntOrNull()
            ?.takeIf { it in 1..TermWeeks.MAX_REASONABLE }
            ?: 0
        return TermStartData(term = term, startDate = date, totalWeeks = totalWeeks)
    }

    // 仅有课程名的未排课行没有上课周，保留 APK 的默认值。有上课周时不能虚构第 1 节。
    fun scheduleRows(root: JsonObject): List<JwxtRow> = rows(root, "xskcb").map { row ->
        val weekBits = row["SKZC"].safeString()
        fun sectionField(key: String): Int {
            val n = row[key].safeInt(if ('1' in weekBits) 0 else 1)
            check('1' !in weekBits || n > 0) { "课表缺少有效的 $key" }
            return n
        }
        val courseType = row["KCXZMC"].safeString().ifEmpty {
            row["KCXZDM_DISPLAY"].safeString().ifEmpty { row["KCFLMC"].safeString() }
        }
        JwxtRow(
            jxbid = row["JXBID"].safeString(),
            course = CourseItem(
                courseName = row["KCM"].safeString(),
                teacher = row["SKJS"].safeString(),
                location = row["JASMC"].safeString(),
                weekBits = weekBits,
                dayOfWeek = sectionField("SKXQ"),
                startSection = sectionField("KSJC"),
                endSection = sectionField("JSJC"),
                courseCode = row["KCH"].safeString(),
                courseType = courseType,
            ),
        )
    }

    fun rawChanges(root: JsonObject): List<JwxtChange> = rows(root, "xsdkkc").mapNotNull(JwxtChange::of)

    fun unscheduled(root: JsonObject): List<UnscheduledCourse> =
        rows(root, "xswpkc").mapNotNull(UnscheduledCourse::of)

    fun exams(root: JsonObject): List<ExamItem> = rows(root, "wdksap").map { row ->
        val rawDate = row["KSRQ"].safeString()
        val rawTime = row["KSSJMS"].safeString()
        val date = rawDate.substringBefore(' ')
        val time = rawTime.replace(date, "").replace(rawDate, "").trim().trimStart('-', ' ')
        ExamItem(
            courseName = row["KCM"].safeString().ifEmpty {
                row["KCMC"].safeString().ifEmpty { row["KCH"].safeString() }
            },
            courseCode = row["KCH"].safeString(),
            examDate = date,
            examTime = time.ifEmpty { rawTime },
            location = row["JASMC"].safeString(),
            seatNumber = row["ZWH"].safeString(),
        )
    }

    // datas 缺失是业务错误。把它当空表会清掉课表或考试缓存（#1025）。
    private fun rows(root: JsonObject, model: String): List<JsonObject> =
        root.requireObj("datas").obj(model)?.arr("rows").orEmpty().map { it.jsonObject }
}
