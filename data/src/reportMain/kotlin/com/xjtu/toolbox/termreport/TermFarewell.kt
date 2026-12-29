// l10n-ignore-file — 手账告别页的交易分类和叙事模板。
package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.categoryOf
import com.xjtu.toolbox.schedule.ScheduleCache
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * 毕业那学期的学期手账：抛帽那一页，和「在交大的最后一次」——最后一节课、离校前最后一顿食堂、最后一次刷卡。
 *
 * 放在学期手账而不放年度手账：年度手账 12 月底才开，那时毕业生早离校了；学期手账 7 月初就能看，
 * 人多半还在学校、账号和流水都在，读到的时候也正是最有感触的时候。
 */
data class Farewell(
    val enrollYear: Int,
    val postgraduate: Boolean,
    /** 毕业典礼那天和一起毕业的人数（只录了有报道的年份）。 */
    val ceremony: Pair<LocalDate, Int>?,
    val lastClass: LastClass?,
    /** 离校前最后一顿食堂：哪天、「12:10，在梧桐苑」。 */
    val lastMeal: Pair<LocalDate, String>?,
    /** 离校前最后一次刷卡（和最后一顿不是同一笔时才有）。 */
    val lastSwipe: Pair<LocalDate, String>?,
)

/** 这学期最后一节课。 */
data class LastClass(val date: LocalDate, val course: String, val teacher: String?)

/** 按学籍算出来的毕业学期：入学年份 + 学制那年的春季学期（6 月毕业）。学制不知道就不判断。 */
internal fun isGraduatingTerm(code: String, years: StudentYears?): Boolean {
    val y = years ?: return false
    val g = y.grade + y.schoolingYears
    return code == "${g - 1}-$g-2"
}

/** 这学期课表里日期最晚、同一天节次最晚的那节课。 */
internal fun lastClassOf(env: ReportAnalysisEnv, account: String?, term: KnownTerm): LastClass? {
    val items = ScheduleCache.readCourses(env.cache(account), term.code).orEmpty().filter { !it.isUserCreated && it.courseName.isNotBlank() }
    val monday = term.startDate.minus(term.startDate.dayOfWeek.ordinal, DateTimeUnit.DAY)
    return items.flatMap { c ->
        c.getWeeks().filter { it in 1..term.weeks.coerceAtLeast(1) && c.dayOfWeek in 1..7 }.map { w ->
            Triple(monday.plus((w - 1) * 7 + (c.dayOfWeek - 1), DateTimeUnit.DAY), c.startSection, c)
        }
    }.maxWithOrNull(compareBy({ it.first }, { it.second }))?.let { (d, _, c) ->
        LastClass(d, c.courseName.trim(), c.teacher.split(',', '，', '、').map { it.trim() }.firstOrNull { it.isNotEmpty() })
    }
}

/**
 * 离校前最后一顿、最后一次刷卡。最近 3 天里还刷过卡，说明人还在学校、「最后」还没到，就先不说；
 * 等离校以后再刷新这份手账就有了。说的是「离校前」而不是「在交大的最后一顿」：留在本校读研的暑假后还会回来。
 */
internal fun lastSwipesOf(txs: List<Transaction>, today: LocalDate): Pair<Pair<LocalDate, String>?, Pair<LocalDate, String>?> {
    val spent = txs.filter { it.amount < 0 && dateOf(it.time) != null }.sortedBy { it.time }
    val last = spent.lastOrNull() ?: return null to null
    if (dateOf(last.time)!! > today.minus(3, DateTimeUnit.DAY)) return null to null
    fun Transaction.at() = "${time.drop(11).take(5).trimStart('0').let { if (it.startsWith(":")) "0$it" else it }}，在${canteenOf(displayMerchant)}"
    val meal = spent.lastOrNull { categoryOf(it) == "餐饮" }
    return meal?.let { dateOf(it.time)!! to it.at() } to last.takeIf { it != meal }?.let { dateOf(it.time)!! to it.at() }
}
