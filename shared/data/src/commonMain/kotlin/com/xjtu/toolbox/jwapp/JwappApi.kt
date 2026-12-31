// l10n-ignore-file
package com.xjtu.toolbox.jwapp

import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.isArray
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.requireArr
import com.xjtu.toolbox.util.requireObj
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeDouble
import com.xjtu.toolbox.util.safeDoubleOrNull
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.stringValue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

private const val TAG = "JwappGPA"

/**
 * 通过移动教务会话发送请求并返回响应文本。
 * [json] 为 null 时发送 GET，否则把原始 JSON 字符串作为 POST 正文。
 * 核心读取响应正文中的业务 code 来区分暂无分项与服务错误。
 */
internal fun interface JwappRequest {
    suspend fun request(url: String, json: String?, headers: Map<String, String>): String
}

/** 直连和网关共享同一组 HTTPS 接口，登录回调不属于可携带 Authorization 的接口。 */
internal object JwappEndpoints {
    private const val BASE = "https://jwapp.xjtu.edu.cn/api/biz/v410"
    const val SCHOOL_TIME = "$BASE/common/school/time"
    const val TERM_SCORE = "$BASE/score/termScore"
    const val SCORE_DETAIL = "$BASE/score/scoreDetail"

    fun matches(url: String, post: Boolean): Boolean =
        if (post) url == TERM_SCORE || url == SCORE_DETAIL else url == SCHOOL_TIME
}

/** 移动教务的成绩、分项成绩与学期查询。 */
class JwappApi internal constructor(private val request: JwappRequest) {
    constructor(site: SiteChannel) : this(JwappRequest { url, json, headers -> site.read(CasRequest(url, headers, json = json)).text })

    private val jsonHeaders = mapOf("Content-Type" to "application/json")

    suspend fun getGrade(termCode: String? = null): List<TermScore> {
        val code = termCode ?: "*"
        val json = buildJsonObject { put("termCode", code) }.toString()
        val responseBody = request.request(JwappEndpoints.TERM_SCORE, json, jsonHeaders)
        val root = responseBody.safeParseJsonObject()

        val resultCode = root.get("code").intValue
        if (resultCode != 200) {
            throw RuntimeException(root.get("msg")?.stringValue ?: "服务器错误 ($resultCode)")
        }

        val termScoreList = root.requireObj("data")
            .requireArr("termScoreList")

        return termScoreList.map { termElement ->
            val termObj = termElement.jsonObject
            val scores = termObj.requireArr("scoreList").map { scoreEl ->
                val s = scoreEl.jsonObject
                val rawScore = s.get("score").safeString()
                val numericScore = rawScore.toDoubleOrNull()

                val courseName = s.get("courseName").safeString()

                // 从 "课程名(课程号)" 提取 courseCode（CjcxApi enrichment 会覆盖）。
                // 不要求字母开头：教务会把课号录成 0HYS303500 这样，学业进度那边要靠它对上方案
                val extractedCode = Regex("\\(([A-Za-z0-9]{6,})\\)$")
                    .find(courseName.trim())?.groupValues?.get(1)

                ScoreItem(
                    id = s.get("id").safeString(),
                    termCode = s.get("termCode").safeString(),
                    courseName = courseName,
                    score = rawScore,
                    scoreValue = numericScore,
                    passFlag = s.get("passFlag").safeBoolean(),
                    specificReason = s.get("specificReason").safeStringOrNull(),
                    coursePoint = s.get("coursePoint").safeDouble(),
                    examType = s.get("examType").safeString(),
                    majorFlag = s.get("majorFlag").safeStringOrNull(),
                    examProp = s.get("examProp").safeString(),
                    replaceFlag = s.get("replaceFlag").safeBoolean(),
                    gpa = s.get("gpa").safeDoubleOrNull(),
                    courseCode = extractedCode
                )
            }
            TermScore(
                termCode = termObj.get("termCode").safeString(),
                termName = termObj.get("termName").safeString(),
                scoreList = scores
            )
        }
    }

    suspend fun getDetail(courseId: String): ScoreDetail {
        val json = buildJsonObject { put("id", courseId) }.toString()
        val responseBody = request.request(JwappEndpoints.SCORE_DETAIL, json, jsonHeaders)
        val root = responseBody.safeParseJsonObject()

        val resultCode = root.get("code").safeInt(-1)
        val msg = root.get("msg").safeString("服务器错误 ($resultCode)")
        val dataEl = root.get("data")
        if (resultCode != 200 || dataEl == null || dataEl.isNull || !dataEl.isObject) {
            throwDetailFailure(resultCode, msg)
        }

        val data = dataEl.jsonObject
        val items = parseDetailItems(data.get("itemList"))

        val rawScore = data.get("score").safeString()
        val serverGpa = data.get("gpa").safeDouble()
        // 如果服务器 GPA 为 0 但课程已通过，用本地映射兜底
        val effectiveGpa = if (serverGpa > 0.0) serverGpa
            else com.xjtu.toolbox.score.ScoreCalculator.scoreToGpa(rawScore) ?: 0.0

        return ScoreDetail(
            courseName = data.get("courseName").safeString(),
            coursePoint = data.get("coursePoint").safeDouble(),
            examType = data.get("examType").safeString(),
            majorFlag = data.get("majorFlag").safeStringOrNull(),
            examProp = data.get("examProp").safeString(),
            replaceFlag = data.get("replaceFlag").safeBoolean(),
            score = rawScore,
            scoreValue = rawScore.toDoubleOrNull(),
            gpa = effectiveGpa,
            passFlag = data.get("passFlag").safeBoolean(),
            specificReason = data.get("specificReason").safeStringOrNull(),
            itemList = items
        )
    }

    /** 移动教务认的当前学期代码，首页成绩卡只报本学期用。 */
    suspend fun getCurrentTerm(): String {
        val root = request.request(JwappEndpoints.SCHOOL_TIME, json = null, headers = emptyMap())
            .safeParseJsonObject()
        val resultCode = root.get("code").intValue
        if (resultCode != 200) throw RuntimeException(root.get("msg")?.stringValue ?: "服务器错误 ($resultCode)")
        // 可能是 {code, data:{...}}，也可能直接平铺字段
        return (root.obj("data") ?: root).get("xnxqdm").safeString()
    }

    suspend fun getTermList(): List<Pair<String, String>> {
        val allGrades = getGrade(null)
        return allGrades.map { it.termCode to it.termName }
    }

    private fun throwDetailFailure(resultCode: Int, msg: String): Nothing {
        Log.w(TAG, "scoreDetail empty/fail code=$resultCode")
        if (resultCode == 200 || resultCode == 401 || resultCode == 404 || isNoScoreDetailMessage(msg)) {
            throw NoScoreDetailException(msg.ifBlank { "该课程暂无分项成绩" })
        }
        throw RuntimeException(msg)
    }

    private fun parseDetailItems(itemEl: kotlinx.serialization.json.JsonElement?): List<ScoreDetailItem> {
        if (itemEl == null || itemEl.isNull || !itemEl.isArray) return emptyList()
        return itemEl.jsonArray.map { el ->
            val item = el.jsonObject
            val percentStr = item.get("itemPercent").safeString("0")
            val percent = percentStr.trimEnd('%').toDoubleOrNull()?.let { it / 100.0 } ?: 0.0
            ScoreDetailItem(
                itemName = item.get("itemName").safeString(),
                itemPercent = percent,
                itemScore = item.get("itemScore").safeString(),
                itemScoreValue = item.get("itemScore").safeString().toDoubleOrNull(),
            )
        }
    }
}
