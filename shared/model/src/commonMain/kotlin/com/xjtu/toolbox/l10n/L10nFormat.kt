package com.xjtu.toolbox.l10n

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number

/**
 * 全仓统一的高频区域化格式化（日期 / 星期 / 相对时间）。
 * 避免各模块在 JSON 里硬拼语序不兼容的日期模板。
 */
object L10nFormat {
    private val enMonthsShort = arrayOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
    )
    private val zhWeekdaysShort = arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    private val enWeekdaysShort = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val zhWeekdaysFull = arrayOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
    private val enWeekdaysFull = arrayOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    fun monthDay(date: LocalDate, language: ResolvedLanguage = AppLocale.current): String {
        val m = date.month.number
        val d = date.day
        return when (language) {
            ResolvedLanguage.ZH_CN -> "${m}月${d}日"
            ResolvedLanguage.EN -> "${enMonthsShort[(m - 1).coerceIn(0, 11)]} $d"
        }
    }

    fun yearMonthDay(date: LocalDate, language: ResolvedLanguage = AppLocale.current): String {
        val m = date.month.number
        val d = date.day
        return when (language) {
            ResolvedLanguage.ZH_CN -> "${date.year}年${m}月${d}日"
            ResolvedLanguage.EN -> "${enMonthsShort[(m - 1).coerceIn(0, 11)]} $d, ${date.year}"
        }
    }

    fun yearMonth(date: LocalDate, language: ResolvedLanguage = AppLocale.current): String {
        val m = date.month.number
        return when (language) {
            ResolvedLanguage.ZH_CN -> "${date.year}年${m}月"
            ResolvedLanguage.EN -> "${enMonthsShort[(m - 1).coerceIn(0, 11)]} ${date.year}"
        }
    }

    fun weekdayShort(dayOfWeek: DayOfWeek, language: ResolvedLanguage = AppLocale.current): String {
        val idx = dayOfWeek.ordinal.coerceIn(0, 6)
        return when (language) {
            ResolvedLanguage.ZH_CN -> zhWeekdaysShort[idx]
            ResolvedLanguage.EN -> enWeekdaysShort[idx]
        }
    }

    fun weekdayFull(dayOfWeek: DayOfWeek, language: ResolvedLanguage = AppLocale.current): String {
        val idx = dayOfWeek.ordinal.coerceIn(0, 6)
        return when (language) {
            ResolvedLanguage.ZH_CN -> zhWeekdaysFull[idx]
            ResolvedLanguage.EN -> enWeekdaysFull[idx]
        }
    }

    fun relativeMinutesAgo(minutes: Long, language: ResolvedLanguage = AppLocale.current): String {
        val m = minutes.coerceAtLeast(0L)
        return when (language) {
            ResolvedLanguage.ZH_CN -> when {
                m < 1L -> "刚刚"
                m < 60L -> "${m} 分钟前"
                m < 24L * 60L -> "${m / 60L} 小时前"
                else -> "${m / (24L * 60L)} 天前"
            }
            ResolvedLanguage.EN -> when {
                m < 1L -> "Just now"
                m == 1L -> "1 min ago"
                m < 60L -> "$m mins ago"
                m < 120L -> "1 hr ago"
                m < 24L * 60L -> "${m / 60L} hrs ago"
                m < 48L * 60L -> "1 day ago"
                else -> "${m / (24L * 60L)} days ago"
            }
        }
    }
}
