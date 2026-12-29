// l10n-ignore-file
package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.requireArr
import com.xjtu.toolbox.util.requireObj
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeString
import com.xjtu.toolbox.util.stringValue
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonElement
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
        return TermOption(code, row["MC"].safeString().ifBlank { code })
    }

    /** 日程需要区分响应损坏与合法空列表，避免错误触发学期推算。 */
    fun termList(root: JsonObject): List<TermOption> =
        root.requireObj("datas").requireObj("xnxqcx").requireArr("rows").map(::termOption)

    /** 全校课程查询沿用原有的可选筛选项契约，缺少列表时返回空选项。 */
    fun schoolCourseTerms(root: JsonObject): List<TermOption> =
        root.obj("datas")?.obj("xnxqcx")?.arr("rows").orEmpty().map(::termOption)

    private fun termOption(element: JsonElement): TermOption {
        val row = element.jsonObject
        val code = row["DM"].stringValue
        return TermOption(code, row["MC"].safeString().ifBlank { code })
    }

    /** 仅日程切换器限制为最近 20 项，全校课程查询保留原始列表。 */
    fun forSchedule(options: List<TermOption>): List<TermOption> =
        options.filter { isTermCode(it.code) }.take(20)

    /** 列表没有可选学期时，从当前学期倒推最近 8 项。 */
    fun recentTerms(current: String): List<String> {
        val parts = current.split("-")
        var y1 = parts[0].toInt(); var y2 = parts[1].toInt(); var s = parts[2].toInt()
        val terms = mutableListOf<String>()
        // 学期在同一学年内按 1(秋)→2(春)→3(短学期) 顺序递增；退回上一学期则反向。
        // s=1 时上一学期是前一学年的 3；s=2/3 时上一学期是同学年的 s-1。
        repeat(8) {
            terms.add("$y1-$y2-$s")
            if (s == 1) { y1--; y2--; s = 3 } else { s-- }
        }
        return terms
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

    // 仅有课程名的未排课行没有上课周，保留默认值 1。有上课周但缺星期或节次时跳过该行并告警，避免拖垮整张课表。
    fun scheduleRows(root: JsonObject): List<JwxtRow> = rows(root, "xskcb").mapNotNull { row ->
        val weekBits = row["SKZC"].safeString()
        val hasWeeks = '1' in weekBits
        val fallback = if (hasWeeks) 0 else 1
        val dayOfWeek = row["SKXQ"].safeInt(fallback)
        val startSection = row["KSJC"].safeInt(fallback)
        val endSection = row["JSJC"].safeInt(fallback)
        if (hasWeeks && (dayOfWeek <= 0 || startSection <= 0 || endSection <= 0)) {
            Log.w("JwxtScheduleParser", "跳过缺少有效星期或节次的课表行：${row["KCH"].safeString()}")
            return@mapNotNull null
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
                dayOfWeek = dayOfWeek,
                startSection = startSection,
                endSection = endSection,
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
