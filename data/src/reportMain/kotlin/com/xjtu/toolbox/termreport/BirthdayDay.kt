// l10n-ignore-file — 生日手账的星座、交易分类和中文叙事模板。
package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.categoryOf
import com.xjtu.toolbox.schedule.ScheduleCache
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * 生日那天留下的记录：上了什么课、在哪吃了一顿、约了图书馆哪里。
 *
 * 只在那天确实有记录时才说（有课、刷过卡、约过座，至少一样）；一样都没有就不提，
 * 不替人猜那天在哪、和谁过。生日来自学籍资料，由当前宿主提供（见 [ReportAnalysisEnv.birthday]）。
 */
data class BirthdayDay(val date: LocalDate, val line: String)

/** 生日落在 [from]..[until] 里的那一天；2 月 29 日生的，平年按 2 月 28 日算。 */
internal fun birthdayIn(birth: LocalDate, from: LocalDate, until: LocalDate): LocalDate? =
    (from.year..until.year).firstNotNullOfOrNull { y ->
        val d = runCatching { LocalDate(y, birth.monthNumber, birth.dayOfMonth) }.getOrNull()
            ?: LocalDate(y, birth.monthNumber, birth.dayOfMonth - 1)
        d.takeIf { it in from..until }
    }

/** 公历星座（常用分界）。 */
fun zodiacOf(month: Int, day: Int): String {
    val starts = listOf(
        20 to "水瓶座", 19 to "双鱼座", 21 to "白羊座", 20 to "金牛座", 21 to "双子座", 22 to "巨蟹座",
        23 to "狮子座", 23 to "处女座", 23 to "天秤座", 24 to "天蝎座", 23 to "射手座", 22 to "摩羯座",
    )
    val (start, sign) = starts[month - 1]
    return if (day >= start) sign else starts[(month + 10) % 12].second
}

/** 这学期课表里 [day] 那天的课（按节次排，课名去重）。 */
internal fun classesOn(env: ReportAnalysisEnv, account: String?, term: KnownTerm, day: LocalDate): List<String> {
    if (day !in term.startDate..term.endDate) return emptyList()
    val monday = term.startDate.minus(term.startDate.dayOfWeek.ordinal, DateTimeUnit.DAY)
    val week = (day.toEpochDays() - monday.toEpochDays()) / 7 + 1
    val weekday = day.dayOfWeek.ordinal + 1
    return ScheduleCache.readCourses(env.cache(account), term.code).orEmpty()
        .filter { !it.isUserCreated && it.courseName.isNotBlank() && it.dayOfWeek == weekday && week.toInt() in it.getWeeks() }
        .sortedBy { it.startSection }
        .map { it.courseName.trim() }
        .distinct()
}

/**
 * 拼那一句：「这天是你的生日（摩羯座），你上了「X」，在 Y 吃了晚饭。迟到的生日快乐」。
 * [txs] 只需那一天的流水；[libraryArea] 是那天约座的区域。三样都没有时返回 null。
 */
internal fun birthdayDay(date: LocalDate, classes: List<String>, txs: List<Transaction>, libraryArea: String?, age: Int? = null): BirthdayDay? {
    val spent = txs.filter { it.amount < 0 && dateOf(it.time) == date }.sortedBy { it.time }
    val meals = spent.filter { categoryOf(it) == "餐饮" }
    val dinner = meals.lastOrNull { it.time.drop(11).take(5) >= "16:00" }
    val meal = dinner ?: meals.lastOrNull()
    val facts = buildList {
        when (classes.size) {
            0 -> Unit
            1 -> add("上了「${classes[0]}」")
            else -> add("上了「${classes[0]}」等 ${classes.size} 门课")
        }
        if (meal != null) {
            val place = canteenOf(meal.displayMerchant).ifBlank { "食堂" }
            add("在${place}吃了${if (meal === dinner) "晚饭" else "一顿"}")
        } else spent.lastOrNull()?.let { tx ->
            canteenOf(tx.displayMerchant).takeIf { it.isNotBlank() }?.let { add("在${it}刷了一笔卡") } ?: add("在学校刷了一笔卡")
        }
        libraryArea?.takeIf { it.isNotBlank() }?.let { add("约了图书馆$it") }
    }
    if (facts.isEmpty()) return null
    val sign = zodiacOf(date.monthNumber, date.dayOfMonth)
    // 只在 18、20 这种节点带上岁数；别的年份不报年龄
    val which = age?.takeIf { it in MILESTONE_AGES }?.let { " $it 岁的" } ?: "的"
    return BirthdayDay(date, "这天是你${which}生日（$sign），你${facts.joinToString("，")}。迟到的生日快乐")
}

private val MILESTONE_AGES = setOf(18, 20)

/** 星座：生日推出来；没有生日就是 null。 */
internal fun zodiacOfBirth(birth: LocalDate?): String? = birth?.let { zodiacOf(it.monthNumber, it.dayOfMonth) }

/** 生源地省份：从学号推（见 ProvinceCode）。 */
internal fun provinceOfAccount(account: String?): String? = account?.let { com.xjtu.toolbox.account.ProvinceCode.of(it) }

