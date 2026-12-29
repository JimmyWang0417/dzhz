// l10n-ignore-file
package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.booleanValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.isArray
import com.xjtu.toolbox.util.arr
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.util.safeParseJsonObject


/**
 * 体测取数：v3 加密协议优先，失败退回 legacy PHP 路径。模型与格式化在 `:core` 的 `fitness/FitnessModels.kt`。
 */
internal class FitnessScoreSource(
    private val load: suspend (path: String, fields: Map<String, String>, legacy: Boolean) -> String,
) : FitnessSource {

    override suspend fun years(): List<FitnessYear> = loadYears()

    private suspend fun loadYears(): List<FitnessYear> {
        val data = fetchData(
            v3Path = FitnessEndpoint.YEARS.path,
            fields = mapOf("from" to "1"),
            accept = { it.get("list")?.isArray == true },
        )
        val list = data.arr("list") ?: return emptyList()
        return list.mapNotNull { element ->
            if (!element.isObject) return@mapNotNull null
            val item = element.jsonObject
            val yearNum = text(item, "year_num").ifBlank { return@mapNotNull null }
            FitnessYear(
                yearNum = yearNum,
                name = text(item, "name").ifBlank { yearNum },
                checked = item.get("checked")?.let {
                    runCatching { it.booleanValue }.getOrDefault(false)
                } ?: false
            )
        }
    }

    override suspend fun score(yearNum: String): FitnessScore = loadScore(yearNum)

    private suspend fun loadScore(yearNum: String): FitnessScore {
        val data = fetchData(
            v3Path = FitnessEndpoint.SCORE.path,
            fields = mapOf("year_num" to yearNum),
            accept = { it.containsKey("student_num") || it.containsKey("total_score") || it.containsKey("bmi_score") || it.containsKey("bmi_grade") },
        )
        fun value(key: String): String = text(data, key)
        fun formatScore(raw: String): String = formatFitnessScore(raw)
        fun item(name: String, key: String, display: String = value("${key}_score")) = FitnessItem(
            name = name,
            value = formatScore(display).ifBlank { "未测" },
            grade = value("${key}_grade").ifBlank { "缺项" },
            tone = value("${key}_class")
        )

        val bmiDisplay = value("bmi_score_new").ifBlank { value("bmi_score") }
        val strengthName = fitnessItemName("pull_and_sit", value("sex"))
        val runName = fitnessItemName("run", value("sex"))

        return FitnessScore(
            studentNumber = value("student_num"),
            studentName = value("student_name"),
            totalScore = formatScore(value("total_score")).ifBlank { "--" },
            totalGrade = value("total_grade").ifBlank { "未测" },
            reportType = value("report_type"),
            reportStatus = value("report_status"),
            sex = value("sex"),
            grade = value("grade"),
            items = listOf(
                item("身高 / 体重", "bmi", bmiDisplay),
                item("肺活量", "vc"),
                item("立定跳远", "jump"),
                item("坐位体前屈", "sit_and_reach"),
                item(strengthName, "pull_and_sit"),
                item("50 米", "50m"),
                item(runName, "run"),
            )
        )
    }

    private suspend fun fetchData(
        v3Path: String,
        fields: Map<String, String>,
        accept: (JsonObject) -> Boolean,
    ): JsonObject {
        val v3Data = tryLoadV3(v3Path, fields)?.let { FitnessWire.parseEnvelope(it) }
        if (v3Data != null && accept(v3Data)) return v3Data
        return parseLegacyData(load(v3Path, fields, true).safeParseJsonObject())
    }

    private suspend fun tryLoadV3(v3Path: String, fields: Map<String, String>): String? = try {
        load(v3Path, fields, false)
    } catch (e: Exception) {
        if (e is AuthExpiredException ||
            e is FitnessServiceUnavailableException ||
            e is kotlinx.coroutines.CancellationException ||
            e is com.xjtu.toolbox.auth.AccountSwitchedException
        ) throw e
        null
    }

    private fun parseLegacyData(phpRoot: JsonObject): JsonObject {
        if (phpRoot["status"]?.intValue != 1) {
            throw RuntimeException(phpRoot["info"]?.stringValue ?: "体测查询失败")
        }
        val dataElement = phpRoot.get("data")?.takeUnless { it.isNull }
            ?: throw RuntimeException(phpRoot.get("info")?.stringValue ?: "暂无体测数据")
        if (!dataElement.isObject) {
            val info = phpRoot.get("info")?.stringValue.orEmpty()
            throw RuntimeException(info.takeIf { it.isNotBlank() && it != "查询成功" } ?: "该学年暂无体测数据")
        }
        return dataElement.jsonObject
    }

    private fun text(data: JsonObject, key: String): String {
        val el = data.get(key) ?: return ""
        if (el.isNull) return ""
        return runCatching { el.stringValue }.getOrDefault(el.toString().trim('"'))
    }
}
