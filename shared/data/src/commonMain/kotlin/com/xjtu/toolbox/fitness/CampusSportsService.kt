package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.html.dom.HtmlElement
import com.xjtu.toolbox.html.dom.HtmlText

/** Endpoints/fields are taken from the school's h5xajt bundles and fitness/homepage pages. */
internal class CampusSportsService(private val transport: CampusSportsTransport) : CampusSportsSource {

    private val writes = Mutex()
    private val fitness = CampusFitnessApi(transport)

    override suspend fun fitnessModules() = fitness.modules()
    override suspend fun fitnessNotices(page: Int) = fitness.notices(page)
    override suspend fun fitnessNotice(id: String) = fitness.notice(id)
    override suspend fun graduationScore() = fitness.graduation()
    override suspend fun fitnessQrCode() = fitness.qrCode()
    override suspend fun fitnessItem(year: String, item: Int) = fitness.item(year, item)
    override suspend fun fitnessModuleUrl(module: SportsFitnessModule): String {
        val fresh = fitness.modules().firstOrNull { it.id == module.id && it.name == module.name }
        check(fresh != null && fresh.url == module.url && fresh.message.isBlank()) { fresh?.message?.ifBlank { null } ?: "学校功能入口已变化，请刷新后重试。" }
        return transport.moduleUrl(fresh)
    }

    private suspend fun read(path: String, vararg fields: Pair<String, String>, legacy: Boolean = false) =
        transport.request(path, fields.toMap(), legacy, false)

    private suspend fun write(path: String, fields: Map<String, Any>, legacy: Boolean = false) =
        transport.request(path, fields, legacy, true)

    override suspend fun courses(termId: String, list: SportsCourseList): SportsCourses {
        val home = read("WpCourse/studentCourseHome", "term_id" to termId, "course_id" to "0").sportsObject()
        val terms = home["all_term"]?.sportsList().orEmpty().mapIndexed { index, term ->
            SportsTerm(term.sportsText("id"), term.sportsText("name"), index == 0)
        }
        val selected = termId.ifBlank { terms.firstOrNull()?.id.orEmpty() }
        if (selected.isBlank()) return SportsCourses(terms, "", emptyList())
        val data = when (list) {
            SportsCourseList.MINE -> read("WpCourse/myCourse", "term_id" to selected)
            SportsCourseList.FAVORITES -> read("WpCourse/myFavoriteCourse", "term_id" to selected)
            SportsCourseList.AVAILABLE, SportsCourseList.NEXT_TERM -> read(
                "WpCourse/listCourse", "term_id" to selected,
                "course_type" to if (list == SportsCourseList.NEXT_TERM) "2" else "1",
            )
        }
        return SportsCourses(terms, selected, data.sportsList().map(::parseSportsCourse))
    }

    override suspend fun course(id: String, termId: String): SportsCourseDetail {
        val detail = parseSportsCourseDetail(courseData(id, termId), id, termId)
        val current = currentCourseTerm()
        return detail.copy(canSubmit = detail.canSubmit && termId == current, canFavorite = detail.canFavorite && termId == current)
    }

    private suspend fun currentCourseTerm(): String {
        val home = read("WpCourse/studentCourseHome", "term_id" to "", "course_id" to "0").sportsObject()
        return home["all_term"]?.sportsList()?.firstOrNull()?.sportsText("id").orEmpty()
    }

    private suspend fun courseData(id: String, termId: String): JsonObject {
        require(id.isNotBlank()) { "缺少课程编号" }
        require(termId.isNotBlank()) { "缺少课程学期" }
        return read("WpCourse/courseDetail", "course_id" to id, "term_id" to termId, "card_id" to "0").sportsObject()
    }

    override suspend fun courseScore(id: String, termId: String): SportsInformation {
        val data = read("WpCourse/getStudentGymScore", "course_id" to id, "term_id" to termId).sportsObject()
        val total = (data["data"] as? JsonObject)?.sportsText("total_score").orEmpty()
        val details = data["detail"]?.sportsList().orEmpty().map {
            SportsField(
                sportsPlainText(it.sportsText("name")),
                "成绩：${it.sportsText("original_score")} · 权重：${it.sportsText("weight")}% · 得分：${it.sportsText("score")}",
            )
        }
        return SportsInformation("课程成绩", listOfNotNull(total.takeIf { it.isNotBlank() }?.let { SportsField("总分", it) }) + details)
    }

    override suspend fun courseAction(detail: SportsCourseDetail, action: SportsCourseAction, passCode: String) {
        writes.withLock {
            check(detail.termId == currentCourseTerm()) { "历史学期不可办理，请选择当前学期。" }
            val raw = courseData(detail.course.id, detail.termId)
            val fresh = parseSportsCourseDetail(raw, detail.course.id, detail.termId)
            val fields = mapOf("course_id" to detail.course.id, "term_id" to detail.termId, "card_id" to "0")
            when (action) {
                SportsCourseAction.ENROLLMENT -> {
                    check(fresh.canSubmit && fresh.buttonCode == detail.buttonCode &&
                        fresh.buttonName == detail.buttonName && fresh.buttonDescription == detail.buttonDescription) {
                        "课程办理条件已变化，请刷新后重新确认。"
                    }
                    if (fresh.requiresPassCode) {
                        check(passCode.isNotBlank() && passCode == raw.sportsText("pass_code")) { "课程口令不正确" }
                    }
                    write("WpCourse/taskCourse", fields + ("code" to fresh.buttonCode))
                }
                SportsCourseAction.FAVORITE -> {
                    check(fresh.canFavorite && fresh.favorite == detail.favorite) { "课程收藏状态已变化，请刷新后重试。" }
                    write("WpCourse/addFavorite", fields)
                }
            }
        }
    }

    override suspend fun runTerms(records: Boolean): List<SportsTerm> {
        // The XJTU score and A/B record pages share the legacy term IDs.
        val data = read("extracurricular_activity/getTermList", legacy = true)
        return data.sportsList().mapIndexed { index, term ->
            SportsTerm(term.sportsText("id"), term.sportsText("name"), index == 0)
        }
    }

    override suspend fun runScore(termId: String): SportsInformation {
        require(termId.isNotBlank()) { "缺少乐跑学期" }
        val data = read("extracurricular_activity/getTermScore", "term_id" to termId, legacy = true).sportsObject()
        val total = sportsCount(data.sportsText("total_score_num"))
        val b = sportsCount(data.sportsText("activity_run_nm"))
        val counts = if (total != null && b != null && b <= total) SportsRunCounts(total - b, b) else null
        return SportsInformation("乐跑成绩", sportsFields(data, runScoreFields), counts)
    }

    override suspend fun runRecords(termId: String, page: Int): SportsRunRecords {
        require(termId.isNotBlank() && page > 0)
        // scoretab_xajt.html returns complete month/day groups, with no page parameter.
        if (page > 1) return SportsRunRecords(emptyList(), emptyList(), page, false)
        val rows = SportsRunKind.entries.flatMap { kind ->
            val result = read("extracurricular_activity/getTermScoreDetails", "term_id" to termId,
                "name" to "有效次数", "type" to if (kind == SportsRunKind.A) "0" else "3", legacy = true)
            val groups = if (result is JsonPrimitive && result.isString && result.content.isBlank()) emptyList() else result.sportsList()
            groups.flatMapIndexed { groupIndex, group ->
                val month = sportsPlainText(group.sportsText("month"))
                (group["list"] ?: throw CampusSportsFailure("学校乐跑记录分组缺少明细")).sportsList().mapIndexed { index, row ->
                    val day = sportsPlainText(row.sportsText("day"))
                    val activity = when (kind) {
                        SportsRunKind.A -> when (row.sportsText("run_type")) {
                            "1" -> "课外跑"
                            "2" -> "晨跑"
                            else -> ""
                        }
                        SportsRunKind.B -> if (row.sportsText("run_type") == "2") "晨练" else ""
                    }
                    SportsRunRecord(
                        "${kind}_${groupIndex}_$index", "", "$month $day",
                        listOf(SportsField("类型", "${kind.name} 类")) +
                            listOfNotNull(activity.takeIf { it.isNotBlank() }?.let { SportsField("项目", it) }) +
                            sportsFields(row, listOf("desc" to "说明", "val" to "有效次数")),
                        kind, month, day, sportsRunRecordCount(sportsPlainText(row.sportsText("val"))), detailAvailable = false,
                    )
                }
            }
        }
        return SportsRunRecords(emptyList(), rows, 1, false)
    }

    override suspend fun runDetail(record: SportsRunRecord): SportsInformation {
        require(record.id.isNotBlank() && record.year.isNotBlank()) { "乐跑记录缺少编号或年份" }
        val data = read("Run/recordDetailV270", "record_id" to record.id, "record_uid" to "", "year_num" to record.year).sportsObject()
        return SportsInformation(record.title, sportsRunRecordFields(data) + sportsFields(data, runDetailFields))
    }

    override suspend fun runRules(): SportsInformation {
        val data = read("Run2/beforeRunV260").sportsObject()
        val notices = listOf("run_notes" to "跑步须知", "run_tips" to "跑步提示").mapNotNull { (key, title) ->
            (data[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }
                ?.joinToString("\n")?.let(::sportsPlainText)?.takeIf { it.isNotBlank() }?.let { SportsField(title, it) }
        }
        return SportsInformation("乐跑规则与进度", sportsFields(data, runRuleFields) + notices)
    }
}

internal fun parseSportsCourse(data: JsonObject) = SportsCourse(
    data.sportsText("course_id"), sportsPlainText(data.sportsText("course_name")),
    sportsPlainText(data.sportsText("course_teacher")), sportsPlainText(data.sportsText("course_time")),
    sportsPlainText(data.sportsText("course_address")), sportsPlainText(data.sportsText("count_desc")),
)

internal fun parseSportsCourseDetail(data: JsonObject, id: String, term: String): SportsCourseDetail {
    val button = data["button_info"] as? JsonObject ?: JsonObject(emptyMap())
    val passCode = data.sportsText("pass_code")
    return SportsCourseDetail(
        parseSportsCourse(data).copy(id = id), term, sportsFields(data, courseDetailFields),
        sportsPlainText(button.sportsText("name")), sportsPlainText(button.sportsText("desc")), button.sportsText("code"),
        button.sportsText("is_request") == "1" && button.sportsText("code").isNotBlank(),
        button.sportsText("code") == "221" && passCode.isNotBlank() && passCode != "0",
        data.sportsText("favorite") == "1", data.sportsText("is_choose_course") == "0",
    )
}

internal fun sportsPlainText(value: String): String {
    val text = value.replace(Regex("(?i)<br\\s*/?>|</p>|</div>"), "\n")
    return buildString {
        fun appendText(element: HtmlElement) {
            for (node in element.childNodes()) {
                when (node) {
                    is HtmlText -> append(node.wholeText)
                    is HtmlElement -> appendText(node)
                }
            }
        }
        appendText(HtmlDom.parseBody(text))
    }.trim()
}

internal fun sportsFields(data: JsonObject, definitions: List<Pair<String, String>>) =
    definitions.mapNotNull { (key, label) ->
        data.sportsText(key).takeIf { it.isNotBlank() }?.let { SportsField(label, sportsPlainText(it)) }
    }

private fun sportsRunRecordFields(data: JsonObject): List<SportsField> {
    val status = when {
        data.sportsText("type") == "2" -> "自由跑"
        data.sportsText("type") == "1" && data.sportsText("record_status") == "1" -> "有效记录"
        data.sportsText("type") == "1" && data.sportsText("record_status").isNotBlank() -> "无效记录"
        else -> ""
    }
    return listOfNotNull(status.takeIf { it.isNotBlank() }?.let { SportsField("状态", it) }) +
        sportsFields(data, listOf("distance" to "里程（公里）", "point_type_str" to "跑步类型", "title" to "说明"))
}

private val courseDetailFields = listOf("course_name" to "课程", "course_teacher" to "教师", "course_time" to "上课时间",
    "course_address" to "上课地点", "count_desc" to "课程名额", "course_desc" to "课程介绍")
private val runScoreFields = listOf("score" to "乐跑分数", "school_score" to "折算分数",
    "total_score_num" to "有效次数", "activity_run_nm" to "B 类次数", "morning_run_num" to "晨跑次数",
    "total_score_distance" to "有效里程（公里）", "activity_run_distance" to "B 类里程（公里）",
    "morning_run_distance" to "晨跑里程（公里）", "total_score_time" to "有效时长（秒）")
private val runDetailFields = listOf("run_time" to "用时", "pace" to "配速", "avg_pace" to "平均配速",
    "reason" to "原因", "invalid_reason" to "无效原因", "point_type_str" to "跑步类型")
private val runRuleFields = listOf("total_num_a" to "A 类有效次数", "total_num_b" to "B 类有效次数",
    "total_num" to "累计次数", "total_distance" to "累计里程（公里）", "term_num" to "学期要求次数")
