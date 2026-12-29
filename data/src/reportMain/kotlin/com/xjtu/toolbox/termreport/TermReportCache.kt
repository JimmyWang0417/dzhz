// l10n-ignore-file — 解析教务学年和学期名称。
package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.schedule.readStaleAs
import com.xjtu.toolbox.schedule.writeAs

/** 补到的整学期校园卡流水单独存一份：不动校园卡页那份快照（它还管首页余额和今日消费）。 */
internal fun cardKey(code: String) = "term_report_card_$code"

/** 按学期单独存一份匹配到该学期的体测摘要，避免把其他学年的体测错配进来。 */
internal fun fitnessKey(code: String) = "term_report_fitness_$code"

/** 读补齐时存下的整学期流水；没补过就是 null。 */
fun termCardTransactions(env: ReportAnalysisEnv, account: String?, code: String): List<Transaction>? =
    runCatching { env.cache(account).readStaleAs<List<Transaction>>(cardKey(code)) }.getOrNull()

/** 读按学期匹配的体测摘要；没补过就是 null。 */
internal fun termFitnessSummary(env: ReportAnalysisEnv, account: String?, code: String): String? =
    runCatching { env.cache(account).readStaleAs<String>(fitnessKey(code)) }.getOrNull()?.ifBlank { null }

/**
 * 这学期的体测摘要：先读补齐存下的；没有就看首页那份是不是这学期的，是就当场存成这学期自己的一份。
 * 首页只放体测页最新那一条，换到下一学年后，没存过的历史学期就再也借不到了。
 */
internal fun termFitness(env: ReportAnalysisEnv, account: String?, code: String): String? {
    if (code.endsWith("-3")) return null
    termFitnessSummary(env, account, code)?.let { return it }
    val stat = env.fitness(account) ?: return null
    if (!fitnessLabelMatchesTerm(stat.detail, code)) return null
    val summary = listOfNotNull(stat.value.ifBlank { null }, stat.detail?.ifBlank { null })
        .joinToString(" · ").ifBlank { null } ?: return null
    env.cache(account).writeAs(fitnessKey(code), summary)
    return summary
}

/*
 * 体测系统的标签有两种：往年按学年（「2025学年」「2025-2026学年」「2025」），一个学年秋、春两学期共用一份；
 * 现在按学期（「2026-2027第一学期」），只归那一个学期。小学期（-3）不归任何体测。
 */
private val fitnessYearRange = Regex("""(?<!\d)(20\d{2})\s*(?:[-–—－~/～至到]|年)\s*(20\d{2})(?!\d)""")
private val fitnessSingleYear = Regex("""(?<!\d)20\d{2}(?!\d)""")
private val fitnessTermSuffix = Regex("""(?<!\d)20\d{2}\s*[-–—－]\s*20\d{2}\s*[-–—－_]\s*([123])(?!\d)""")
private val fitnessTermWords = listOf(
    Regex("""第\s*[一1]\s*学期|上学期|秋季?学期|秋季""") to "1",
    Regex("""第\s*[二2]\s*学期|下学期|春季?学期|春季""") to "2",
    Regex("""第\s*[三3]\s*学期|小学期|夏季?学期|夏季""") to "3",
)

/** 标签写明的学期号（「第一学期」「秋季」「2026-2027-1」→ "1"）；只写学年的是 null。 */
internal fun fitnessLabelTerm(label: String): String? =
    fitnessTermSuffix.find(label)?.groupValues?.get(1)
        ?: fitnessTermWords.firstOrNull { (words, _) -> words.containsMatchIn(label) }?.second

/** 体测标签（年份 + 可能写明的学期）是否属于学期码（如「2025-2026-2」）。 */
fun fitnessLabelMatchesTerm(label: String?, termCode: String): Boolean =
    !label.isNullOrBlank() && labelYearMatches(label, termCode) &&
        fitnessLabelTerm(label).let { it == null || it == termCode.substringAfterLast('-') }

private fun labelYearMatches(label: String, termCode: String): Boolean {
    val (startYear, endYear, term) = termCode.split('-').takeIf { it.size == 3 } ?: return false
    if (term == "3" || !fitnessSingleYear.matches(startYear) || !fitnessSingleYear.matches(endYear)) return false
    fitnessYearRange.find(label)?.let { return it.groupValues[1] == startYear && it.groupValues[2] == endYear }
    // 单年份（如「2025学年」「2025」）记的是学年起始年
    val years = fitnessSingleYear.findAll(label).map { it.value }.toList()
    return years.size == 1 && years[0] == startYear
}

/**
 * 体测列表里属于这学期的几条，写明本学期的排在只写学年的前面。年份以 `year_num` 为准（标签可能过时），
 * 学期 `year_num` 没写就看标签。历史学期是用户点名要的，不受体测页「不晚于本学年」的截断。
 */
internal fun matchingTermFitnessYears(years: List<FitnessYear>, termCode: String): List<FitnessYear> = years.filter { year ->
    val key = year.yearNum.trim()
    val explicitKey = fitnessYearRange.matches(key) || fitnessSingleYear.matches(key) || fitnessTermSuffix.matches(key)
    val yearLabel = if (explicitKey) key else year.name
    val labelTerm = fitnessLabelTerm(key) ?: fitnessLabelTerm(year.name)
    labelYearMatches(yearLabel, termCode) && (labelTerm == null || labelTerm == termCode.substringAfterLast('-'))
}.distinctBy { it.yearNum }.sortedBy { (fitnessLabelTerm(it.yearNum) ?: fitnessLabelTerm(it.name)) == null }
