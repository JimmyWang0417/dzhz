package com.xjtu.toolbox.score

import com.xjtu.toolbox.error.UserFacingFailure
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

/** 报表没取到可用内容。和「取到了、只是没有成绩」（空列表）是两回事。消息直接给用户看。 */
class ScoreReportException(val reason: Reason) : Exception(reason.message), UserFacingFailure {
    enum class Reason(val message: String) {
        /** 帆软返回了出错页，HTTP 状态仍是 200。 */
        SERVER_ERROR("学校成绩报表服务异常，请稍后重试"),
        /** 有页面，但不是认得的成绩单版式。 */
        UNRECOGNIZED("成绩报表内容无法识别，暂时无法查看"),
    }
}

/** 成绩报表的取数端口。 */
interface ScoreReportSource {
    suspend fun grades(): List<ReportedGrade>
}

/** `"%.2f".format(value)` 的跨端等价实现。 */
fun formatTwoDecimals(value: Double): String = formatFixed(value, 2)
