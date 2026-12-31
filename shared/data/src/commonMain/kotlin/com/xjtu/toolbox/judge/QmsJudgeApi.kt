// l10n-ignore-file
package com.xjtu.toolbox.judge

import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeDoubleOrNull
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeParseJson
import com.xjtu.toolbox.util.safeString
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.pow
import kotlin.math.roundToLong

internal object QmsProtocol {
    const val HOST = "qms.xjtu.edu.cn"
    const val BASE = "https://$HOST"
    const val LOGIN_PATH = "/quality-client/my/tasks"
    const val LOGIN_URL = BASE + LOGIN_PATH
    const val TASKS_PATH = "/api/quality/my/tasks?planStatus=IN_PROGRESS"
    const val TASKS_API = BASE + TASKS_PATH
    const val BUSINESS = "student-evaluation"

    // 业务接口与隔离网关必须对完整路径（含查询串）保持一致。
    private val idPattern = Regex("[A-Za-z0-9_~-]+(?:\\.[A-Za-z0-9_~-]+)*")
    class Endpoint(val method: String, private val prefix: String, private val suffix: String = "") {
        fun path(id: String): String {
            if (!idPattern.matches(id)) throw QmsException("QMS 标识格式异常")
            return prefix + id + suffix
        }

        fun matches(path: String): Boolean = path.length > prefix.length + suffix.length &&
            path.startsWith(prefix) && path.endsWith(suffix) &&
            idPattern.matches(path.substring(prefix.length, path.length - suffix.length))
    }

    /** 没评的（草稿）。 */
    const val PENDING = "DRAFT"
    val groups = listOf(PENDING, "ENABLED").associateWith { status ->
        Endpoint("GET", "/api/quality/tasks/", "/$BUSINESS/grouped-courses?status=$status&page=0&size=1000&tableMode=CARD")
    }
    val detail = Endpoint("GET", "/api/quality/responses/")
    val submit = Endpoint("PUT", "/api/quality/more-survey/responses/")
    val recall = Endpoint("PATCH", "/api/quality/$BUSINESS/surveys/", "/status")
    private val endpoints = groups.values + listOf(detail, submit, recall)

    fun methodFor(path: String): String? =
        if (path == TASKS_PATH) "GET" else endpoints.firstOrNull { it.matches(path) }?.method
}

internal class QmsRequest(val method: String, path: String, json: String?) {
    init {
        require(method == QmsProtocol.methodFor(path))
        require((json == null) == (method == "GET"))
    }
    val request = CasRequest(
        QmsProtocol.BASE + path,
        mapOf(
            "Accept" to "application/json, text/plain, */*",
            "Referer" to QmsProtocol.LOGIN_URL,
            CasRequest.AJAX_HEADER,
        ),
        json = json,
    )
}

/** 一门课一位（组）教师的一份问卷；[responseId] 是 QMS 的答卷 id，提交和撤回都靠它。 */
data class QmsQuestionnaire(
    val responseId: String,
    val planTitle: String,
    val courseName: String,
    /** 这份答卷评的老师（多人课一位老师一份答卷）；答卷里没写时退回整门课的名单。 */
    val lecturers: List<String>,
    val status: String,
    /** 评教截止日期（课程的 `evaluation_end_at`）。 */
    val deadline: LocalDate? = null,
) {
    /** QMS 里只有 DRAFT 算没交。 */
    val finished get() = !status.equals("DRAFT", ignoreCase = true)
}

class QmsException(message: String) : RuntimeException(message)

/**
 * 学生评教 QMS（畅评 TronGauge）接口，协议参照 XJTUToolBox #90。
 * 流程：任务列表 → 每个任务按 DRAFT / ENABLED 拉分组课程 → 每份答卷取详情、按题型填满分 → PUT 提交。
 */
class QmsJudgeApi(private val site: SiteChannel) {

    private suspend fun request(method: String, path: String, body: JsonElement? = null): JsonElement? {
        val query = QmsRequest(method, path, body?.toString())
        val call = when (method) {
            "GET" -> SiteCall.READ
            QmsProtocol.recall.method -> SiteCall.REPEATABLE // 撤回只是把状态设回草稿，重复一次结果一样
            else -> SiteCall.SUBMIT
        }
        val reply = site.send(query.request, call, method)
        val code = reply.code
        val text = reply.text
        // 提交不跟随跳转，302 也是没交上
        if (!reply.isSuccessful) throw QmsException(errorMessage(code, text))
        return if (text.isBlank()) null else text.safeParseJson()
    }

    private fun errorMessage(code: Int, text: String): String {
        val root = runCatching { text.safeParseJson() as? JsonObject }.getOrNull()
            ?: return text.trim().take(300).ifEmpty { "服务器返回 HTTP $code" }
        val violations = root.arr("violations").orEmpty().mapNotNull { v ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val field = o["field"].safeString()
            val msg = o["message"].safeString()
            if (field.isNotEmpty()) "$field: $msg" else msg
        }
        if (violations.isNotEmpty()) return violations.joinToString("；")
        return root["message"].safeStringOrNull() ?: root["error"].safeStringOrNull() ?: "服务器返回 HTTP $code"
    }

    private fun JsonElement?.dataArray(what: String): List<JsonObject> =
        ((this as? JsonObject)?.get("data") as? JsonArray)?.filterIsInstance<JsonObject>()
            ?: throw QmsException("QMS ${what}格式异常")

    private fun JsonObject.plan(): JsonObject? = obj("plan_instance")?.obj("plan") ?: obj("plan")

    /** 进行中的学生评教任务（QMS 里还有别的业务的任务，按 business_code 筛掉）。 */
    private suspend fun tasks(): List<JsonObject> =
        request("GET", QmsProtocol.TASKS_PATH).dataArray("任务列表")
            .filter { it.plan()?.get("business_code").safeString() == QmsProtocol.BUSINESS }

    private suspend fun groupedCourses(taskId: String, status: String): List<JsonObject> =
        request("GET", QmsProtocol.groups.getValue(status).path(taskId))
            .dataArray("课程列表")

    /** (未评, 已评)。 */
    suspend fun questionnaires(): Pair<List<QmsQuestionnaire>, List<QmsQuestionnaire>> {
        val all = LinkedHashMap<String, QmsQuestionnaire>()
        for (task in tasks()) {
            val taskId = task["id"].safeString()
            val planTitle = localized(task.plan()?.get("primary_name"))
            val before = all.size
            val errors = mutableListOf<QmsException>()
            for (status in QmsProtocol.groups.keys) {
                val courses = try { groupedCourses(taskId, status) } catch (e: QmsException) {
                    // 未评的这一半不能少：当成没有的话，页面会说全部评完，待办也跟着撤掉
                    if (status == QmsProtocol.PENDING) throw e
                    errors += e; continue
                }
                for (course in courses) {
                    val name = course["course_name"].safeStringOrNull() ?: course["primary_plan_course_name"].safeString()
                    val courseLecturers = course.arr("lecturers").orEmpty().map { it.safeString() }.filter { it.isNotBlank() }
                    val deadline = course["evaluation_end_at"].safeStringOrNull()
                        ?.let { runCatching { LocalDate.parse(it.trim().take(10)) }.getOrNull() }
                    for (survey in course.arr("surveys").orEmpty().filterIsInstance<JsonObject>()) {
                        val response = survey.obj("response")
                        val id = response?.get("id").safeStringOrNull() ?: survey["response_id"].safeStringOrNull() ?: continue
                        if (id in all) continue
                        val lecturers = responseLecturers(response).ifEmpty { courseLecturers }
                        all[id] = QmsQuestionnaire(
                            id, planTitle, name, lecturers,
                            response?.get("status").safeStringOrNull() ?: status,
                            deadline,
                        )
                    }
                }
            }
            // 已评的没拉到，先用未评的；一份都没有时才报错
            if (errors.isNotEmpty() && all.size == before) throw errors.first()
        }
        val sorted = all.values.sortedWith(compareBy<QmsQuestionnaire>({ it.courseName }, { it.lecturers.joinToString() }))
        return sorted.filterNot { it.finished } to sorted.filter { it.finished }
    }

    /**
     * 这份答卷评的老师：`response.target.attributes.course.lecturers[].name`。
     * 课程外层的 `lecturers` 是整门课的名单，多人课每份答卷都会显示成全体老师（参照 XJTUToolBox #103）。
     */
    private fun responseLecturers(response: JsonObject?): List<String> =
        response?.obj("target")?.obj("attributes")?.obj("course")?.arr("lecturers").orEmpty()
            .mapNotNull { (it as? JsonObject)?.get("name").safeStringOrNull()?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()

    /** 全部按最好一档填好并提交（主观题填 [comment]）。 */
    suspend fun submitBest(q: QmsQuestionnaire, comment: String = DEFAULT_COMMENT) {
        val detail = (request("GET", QmsProtocol.detail.path(q.responseId)) as? JsonObject)?.obj("data")
        val response = detail?.obj("response") ?: throw QmsException("无法读取 QMS 问卷详情")
        val payload = buildJsonObject {
            put("response", response)
            put("extension_data", buildJsonObject {
                put("lecturers", JsonNull)
                put("slots", JsonArray(emptyList()))
                put("is_new_response", false)
            })
            put("video_info", JsonNull)
            put("more_survey_answers", surveyAnswers(detail, comment))
            put("status", "ENABLED")
        }
        request("PUT", QmsProtocol.submit.path(q.responseId), payload)
    }

    /** 撤回成草稿，之后可以重新提交。 */
    suspend fun recall(q: QmsQuestionnaire) {
        request("PATCH", QmsProtocol.recall.path(q.responseId), buildJsonObject { put("status", "DRAFT") })
    }

    private fun surveyAnswers(detail: JsonObject, comment: String): JsonArray {
        val labels = (detail["labelSurvey"] ?: detail["label_survey"]) as? JsonArray
            ?: throw QmsException("QMS 问卷结构异常：缺少 labelSurvey")
        val surveys = labels.filterIsInstance<JsonObject>().mapNotNull { label ->
            val survey = label.obj("survey") ?: return@mapNotNull null
            val surveyId = survey["id"]?.takeUnless { it is JsonNull } ?: return@mapNotNull null
            buildJsonObject {
                put("answers", JsonArray(survey.arr("questions").orEmpty().filterIsInstance<JsonObject>().mapNotNull { answer(it, comment) }))
                put("survey_id", surveyId)
            }
        }
        if (surveys.isEmpty()) throw QmsException("QMS 问卷结构异常：没有可填写的问卷")
        return JsonArray(surveys)
    }

    /** 按题型填最好一档；[comment] 用于简答 / 填空。返回 null 表示这题不用答。 */
    private fun answer(question: JsonObject, comment: String): JsonObject? {
        val qid = question["id"].safeString().ifEmpty { return null }
        val type = question["type"].safeString()
        if (type == "TEXT_TITLE") return null
        if (type == "EVALUATION") throw QmsException("QMS 出现了暂不支持的评价题型：EVALUATION")
        val options = question.obj("options")
        val subs = question.arr("sub_questions").orEmpty().filterIsInstance<JsonObject>()
            .mapNotNull { it["id"].safeStringOrNull() }
        // 选项按从好到差排，第一项就是最好的
        val best = question.arr("choices").orEmpty().filterIsInstance<JsonObject>().firstOrNull()
        val fields = mutableMapOf<String, JsonElement>(
            "answer" to JsonArray(emptyList()),
            "question_id" to JsonPrimitive(qid),
            "question_type" to JsonPrimitive(type),
            "score" to JsonNull,
            "star" to JsonNull,
            "input_answers" to JsonArray(emptyList()),
        )
        when (type) {
            "SCORING" -> fillScoringAnswer(fields, options, subs)
            "MATRIX" -> fillMatrixAnswer(fields, best, subs)
            "SHORT_ANSWER", "FILL_BLANK" -> {
                fields["answer"] = JsonPrimitive(subjectiveText(options, comment))
                if (type == "SHORT_ANSWER") fields["preset_replies"] = JsonArray(emptyList())
            }
            "SINGLE_SELECTION", "MULTI_SELECTION" -> fillSelectionAnswer(fields, type, options, best)
        }
        return JsonObject(fields)
    }

    private fun fillScoringAnswer(
        fields: MutableMap<String, JsonElement>,
        options: JsonObject?,
        subs: List<String>,
    ) {
        val score = maxScore(options)
        if (subs.isEmpty()) {
            fields["score"] = score
        } else {
            fields["answer"] = JsonArray(subs.map { sub ->
                buildJsonObject {
                    put("answer", JsonArray(emptyList()))
                    put("question_id", sub)
                    put("question_type", "SCORING")
                    put("score", score)
                }
            })
        }
    }

    private fun fillMatrixAnswer(
        fields: MutableMap<String, JsonElement>,
        best: JsonObject?,
        subs: List<String>,
    ) {
        if (best == null) return
        val score = best.obj("options")?.get("score") ?: JsonNull
        fields["answer"] = JsonArray(subs.map { sub ->
            buildJsonObject {
                put("answer", best["id"] ?: JsonNull)
                put("question_id", sub)
                put("question_type", "SINGLE_SELECTION")
                put("score", score)
            }
        })
        fields["score"] = JsonPrimitive((score.safeDoubleOrNull() ?: 0.0) * subs.size)
    }

    private fun fillSelectionAnswer(
        fields: MutableMap<String, JsonElement>,
        type: String,
        options: JsonObject?,
        best: JsonObject?,
    ) {
        if (best == null) return
        val id = best["id"] ?: JsonNull
        val choiceOptions = best.obj("options")
        fields["answer"] = if (type == "MULTI_SELECTION") buildJsonArray { if (id != JsonNull) add(id) } else id
        fields["score"] = choiceOptions?.get("score") ?: JsonNull
        if (choiceOptions?.get("star").safeBoolean()) {
            fields["star"] = choiceOptions?.get("starCount") ?: choiceOptions?.get("star_count") ?: JsonNull
        }
        val inputEnabled = options?.get("inputtedEnabled").safeBoolean() || options?.get("inputted_enabled").safeBoolean()
        if (inputEnabled && choiceOptions?.get("inputEnabled").safeBoolean()) {
            fields["input_answers"] = buildJsonArray {
                add(buildJsonObject { put("choiceId", id); put("inputText", "") })
            }
        }
    }

    /** 打分题取上限，按题目要求的小数位输出（0 位时写整数）。 */
    private fun maxScore(options: JsonObject?): JsonPrimitive {
        val min = options?.get("min_range").safeDoubleOrNull() ?: 0.0
        val max = options?.get("max_range").safeDoubleOrNull() ?: 100.0
        val places = options?.get("decimal_places").safeInt().coerceIn(0, 6)
        val value = maxOf(min, max)
        if (places == 0) return JsonPrimitive(value.roundToLong())
        val scale = 10.0.pow(places)
        return JsonPrimitive((value * scale).roundToLong() / scale)
    }

    private fun subjectiveText(options: JsonObject?, comment: String): String =
        padComment(comment, options?.get("input_min_length").safeInt())

    private fun localized(value: JsonElement?): String {
        if (value is JsonPrimitive) return value.safeString()
        val obj = (value as? JsonObject)?.let { it.obj("text") ?: it } ?: return ""
        return listOf("zh_cn", "zh-CN", "zh", "en_us", "en-US", "en")
            .firstNotNullOfOrNull { obj[it].safeStringOrNull()?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
    }

    companion object {
        const val DEFAULT_COMMENT = "该课程整体教学情况良好，暂无进一步建议。"

        /** 不够字数时依次接上的补充句：每句意思不同，要求五十字、一百字也能补够而不是一句话重复。 */
        private val FILLERS = listOf(
            "老师讲解清楚，重点突出，课堂节奏合适。",
            "课程内容充实，对专业学习有帮助。",
            "作业与考核安排合理，能检验学习效果。",
            "老师认真负责，答疑及时耐心。",
            "希望今后能继续保持现有的教学方式。",
        )

        /** 主观题至少要写够 [min] 个字：先用自己写的，不够就接补充句，直到够数为止。 */
        internal fun padComment(comment: String, min: Int): String {
            val text = StringBuilder(comment.trim().ifEmpty { DEFAULT_COMMENT })
            var next = 0
            while (text.length < min) {
                if (text.last() !in "。！？.!?") {
                    while (text.isNotEmpty() && text.last() in "，；;,、 ") text.setLength(text.length - 1)
                    text.append('。')
                }
                text.append(FILLERS[next % FILLERS.size])
                next++
            }
            return text.toString()
        }
    }
}
