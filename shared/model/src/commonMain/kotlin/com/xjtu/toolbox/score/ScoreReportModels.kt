package com.xjtu.toolbox.score

import com.xjtu.toolbox.util.formatFixed
import kotlinx.serialization.Serializable

/** 成绩报表的模型与端口。 */
@Serializable
data class ReportedGrade(
    val courseName: String = "",
    val coursePoint: Double = 0.0,
    val score: String = "",      // 可能是数字或等级（如 "优秀"）
    val gpa: Double? = null,
    val term: String = "",       // 学期代码 "2024-2025-1"
)

/** 成绩报表的取数端口。 */
interface ScoreReportSource {
    suspend fun grades(): List<ReportedGrade>
}

/** `"%.2f".format(value)` 的跨端等价实现。 */
fun formatTwoDecimals(value: Double): String = formatFixed(value, 2)
