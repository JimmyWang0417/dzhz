package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage

/**
 * 使用次数：一万以下照写，一万起写「x.x万」、百万起写整万、一亿起写「x.x亿」（#955）。
 * 英文按千、百万进位，换算不同，不能只翻译单位。
 */
fun formatOfficialServiceUses(n: Int): String {
    fun oneDecimal(v: Double): String {
        val r = kotlin.math.round(v * 10) / 10
        return if (r % 1.0 == 0.0) r.toLong().toString() else r.toString()
    }
    if (n < 10_000) return n.toString()
    return when (AppLocale.current) {
        ResolvedLanguage.EN -> if (n < 1_000_000) oneDecimal(n / 1_000.0) + "k" else oneDecimal(n / 1_000_000.0) + "M"
        ResolvedLanguage.ZH_CN -> when {
            n < 1_000_000 -> oneDecimal(n / 10_000.0) + "万" // l10n-ignore
            n < 100_000_000 -> (n / 10_000).toString() + "万" // l10n-ignore
            else -> oneDecimal(n / 100_000_000.0) + "亿" // l10n-ignore
        }
    }
}
