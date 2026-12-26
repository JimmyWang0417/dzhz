package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.util.safeDoubleOrNull
import com.xjtu.toolbox.util.safeString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** 解析学分：正值 `XF` 优先，若 `XF` 为 0 或缺失则回退到正值 `XF_DISPLAY`，否则保留原有效值。 */
fun parseCreditValue(xf: JsonElement?, xfDisplay: JsonElement? = null): Double? {
    val primary = xf.safeDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
    val display = xfDisplay.safeDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
    return when {
        primary != null && primary > 0.0 -> primary
        display != null && display > 0.0 -> display
        else -> primary ?: display
    }
}

/** 格式化展示用学分：整数去掉小数位，小数去掉末尾多余的 0。 */
fun formatCreditValue(value: Double): String {
    if (!value.isFinite()) return ""
    if (value % 1.0 == 0.0) return value.toLong().toString()
    return value.toString().trimEnd('0').trimEnd('.')
}

/**
 * 教务里选上了、但没排时间地点的课（`wdkb/modules/xskcb/xswpkc.do`），如科研训练、部分实验课（#360）。
 * 课表里画不出来，日程页置顶列出，由用户忽略或自己填时间地点。
 */
@Serializable
data class UnscheduledCourse(
    /** 教学班号 `JXBID`；没有时退回课程号 + 课序号。忽略记录按它认。 */
    val id: String,
    val name: String,
    val teacher: String = "",
    /** 「1-16周」这类周次文本（`SKZC`）。 */
    val weeksText: String = "",
    val credit: String = "",
    /** 课程号 `KCH`，用于向全校课程补查真实学分；默认空串兼容旧缓存。 */
    val courseCode: String = "",
) {
    companion object {
        fun of(row: JsonObject): UnscheduledCourse? {
            val name = row["KCM"].safeString().trim()
            if (name.isEmpty()) return null
            val courseCode = row["KCH"].safeString().trim()
            val id = row["JXBID"].safeString().ifEmpty { row["KCH"].safeString() + "-" + row["KXH"].safeString() }
            val credit = parseCreditValue(row["XF"], row["XF_DISPLAY"])?.let(::formatCreditValue)
                ?: row["XF"].safeString().trim().removeSuffix(".0")
            return UnscheduledCourse(
                id = id,
                name = name,
                teacher = row["SKJS"].safeString().trim(),
                weeksText = row["SKZC"].safeString().trim(),
                credit = credit,
                courseCode = courseCode,
            )
        }
    }
}
