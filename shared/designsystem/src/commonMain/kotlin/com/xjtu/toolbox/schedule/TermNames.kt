package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.ui.l10n.CommonStrings

private val SchoolTerm = Regex("""^(\d{4})-(\d{4})(?:学年)?\s*(.+)$""") // l10n-ignore

/**
 * 学期简称：自然年 + 季节，「2025-2026学年 第一学期」→「2025 秋」、第二学期 →「2026 春」、
 * 夏季小学期 →「2026 夏」。认不出的格式原样返回。
 */
fun shortTermName(name: String): String {
    val (first, second, rest) = SchoolTerm.find(name.trim())?.destructured ?: return name
    val strings = CommonStrings.current
    return when {
        "第一" in rest || "第1" in rest || "秋" in rest -> strings.termAutumn(first) // l10n-ignore
        "第三" in rest || "第3" in rest || "夏" in rest || "小学期" in rest -> strings.termSummer(second) // l10n-ignore
        "第二" in rest || "第2" in rest || "春" in rest -> strings.termSpring(second) // l10n-ignore
        else -> name
    }
}

/** 学校给的学期全名只有中文，英文界面写简称。 */
fun termTitle(name: String): String = if (AppLocale.current == ResolvedLanguage.ZH_CN) name else shortTermName(name)
