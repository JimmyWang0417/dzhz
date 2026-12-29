// l10n-ignore-file — 匹配已归档手账中的中文 HTML 和专业名称。
package com.xjtu.toolbox.termreport

internal fun frac(f: Float, min: Float = 0.03f) = f.coerceIn(min, 1f).toString()

/**
 * 转义后，把分享打码要遮的数字包进 `<span class="sens">`：GPA 后面的数（中间隔几个字也算，如「GPA 比上学期高 0.40」）、
 * 均分、钱。在生成时就标好，不靠网页里的正则去猜。
 */
internal fun sensHtml(text: String): String = esc(text)
    // 小数点按系统语言区域可能是「.」也可能是「,」（德语区域下 String.format 会出「3,50」），两种都认
    .replace(Regex("(GPA[^0-9<]{0,12}?)(\\d+[.,]\\d+)")) { "${it.groupValues[1]}<span class=\"sens\">${it.groupValues[2]}</span>" }
    .replace(Regex("(均分\\s*)(\\d+(?:[.,]\\d+)?)")) { "${it.groupValues[1]}<span class=\"sens\">${it.groupValues[2]}</span>" }
    .replace(Regex("¥\\s?\\d[\\d,]*(?:\\.\\d+)?")) { "<span class=\"sens\">${it.value}</span>" }

/** 已转义的一句里所有小数都标成可打码（GPA 差值这类句子里没有「GPA」两个字）。 */
internal fun sensDecimals(escaped: String): String =
    escaped.replace(Regex("\\d+[.,]\\d+")) { "<span class=\"sens\">${it.value}</span>" }

internal fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

internal val CSS by lazy { reportAsset("report.css") }

internal val JS by lazy { reportAsset("report.js") }

/** 体测没过：等级写着「不及格」「不合格」。 */
internal fun fitnessFailed(summary: String): Boolean = "不及格" in summary || "不合格" in summary

/** 大类分流：原专业是大类、试验班这类还没定专业的名字。 */
internal fun MajorChange.isDiversion(): Boolean =
    from.endsWith("类") || "大类" in from || "试验班" in from || "实验班" in from
