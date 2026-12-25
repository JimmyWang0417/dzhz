package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.schedule.TermWeeks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.math.ceil

enum class SportsRunKind { A, B }
@kotlinx.serialization.Serializable
data class SportsRunCounts(val normal: Int, val b: Int) {
    init { require(normal >= 0 && b >= 0 && normal <= 100_000 && b <= 100_000) }
    val points: Double get() = normal + b * .5
}

fun sportsCount(raw: String): Int? {
    val value = Regex("""^\+?(\d+(?:\.\d+)?)\s*次?$""").matchEntire(raw.trim())?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
    return value.takeIf { it.isFinite() && it in 0.0..100_000.0 && it % 1 == 0.0 }?.toInt()
}

/** Record val may combine a count with distance, e.g. "1次/2.32公里". */
fun sportsRunRecordCount(raw: String): Int? {
    val value = raw.replace('\u00a0', ' ').trim()
    sportsCount(value)?.let { return it }
    val combined = Regex(
        """^(\+?\d+(?:\.\d+)?)\s*次\s*[/／]\s*\d+(?:\.\d+)?\s*(?:公里|千米|km)$""",
        RegexOption.IGNORE_CASE,
    ).matchEntire(value) ?: return null
    return sportsCount(combined.groupValues[1])
}

enum class SportsRunOutlook { ACHIEVED, POSSIBLE, CHECK_THIS_WEEK, IMPOSSIBLE }
data class SportsRunForecast(
    val week: Int,
    val deadline: LocalDate,
    val remainingMin: Int,
    val remainingMax: Int,
    val points: Double,
    val requiredA: Int,
    val requiredB: Int,
    val outlook: SportsRunOutlook,
) {
    val maximumPoints: Double get() = points + remainingMax
}

/** Rules supplied by the user: 40 points, 4 counted runs/week, weeks 1..14 inclusive. */
fun sportsRunForecast(
    start: LocalDate, today: LocalDate, counts: SportsRunCounts, thisWeekUsed: Int?, thisWeekObserved: Int = 0,
): SportsRunForecast {
    require((thisWeekUsed == null || thisWeekUsed >= 0) && thisWeekObserved >= 0)
    val monday = TermWeeks.dateOf(start, 1, 1)
    val week = TermWeeks.weekOf(monday, today)
    val fullWeeks = when {
        week < 1 -> 14
        week > 14 -> 0
        else -> 14 - week
    }
    val minCurrent = if (week in 1..14 && thisWeekUsed != null) (4 - thisWeekUsed).coerceAtLeast(0) else 0
    val maxCurrent = if (week in 1..14) (4 - (thisWeekUsed ?: thisWeekObserved)).coerceAtLeast(0) else 0
    val remainingMin = fullWeeks * 4 + minCurrent
    val remainingMax = fullWeeks * 4 + maxCurrent
    val deficit = (40 - counts.points).coerceAtLeast(0.0)
    val outlook = when {
        deficit == 0.0 -> SportsRunOutlook.ACHIEVED
        counts.points + remainingMax < 40 -> SportsRunOutlook.IMPOSSIBLE
        counts.points + remainingMin < 40 -> SportsRunOutlook.CHECK_THIS_WEEK
        else -> SportsRunOutlook.POSSIBLE
    }
    return SportsRunForecast(week, monday + DatePeriod(days = 97), remainingMin, remainingMax, counts.points,
        ceil(deficit).toInt(), ceil(deficit * 2).toInt(), outlook)
}

data class SportsRunWeek(val number: Int, val a: Int, val b: Int)
data class SportsRunWeeks(
    val weeks: List<SportsRunWeek>,
    val complete: Boolean,
    val observedWeeks: Set<Int> = emptySet(),
    val unparsedRecords: Int = 0,
    val outsidePeriodRecords: Int = 0,
    val totalA: Int = 0,
    val totalB: Int = 0,
)

/** A missing date/count stays unknown; it must never silently become "zero runs this week". */
fun sportsRunWeeks(records: List<SportsRunRecord>?, start: LocalDate, counts: SportsRunCounts): SportsRunWeeks {
    val a = IntArray(14)
    val b = IntArray(14)
    val observed = mutableSetOf<Int>()
    var parsed = records != null
    var totalA = 0
    var totalB = 0
    var unparsed = 0
    var outsidePeriod = 0
    records.orEmpty().forEach { row ->
        val count = row.count
        val date = sportsRunDate(row.monthLabel, row.dayLabel, start)
        if (count == null || date == null || row.kind == null) { parsed = false; unparsed++; return@forEach }
        if (row.kind == SportsRunKind.A) totalA += count else totalB += count
        val week = TermWeeks.weekOf(start, date)
        if (week in 1..14) {
            observed += week
            if (row.kind == SportsRunKind.A) a[week - 1] += count else b[week - 1] += count
        } else outsidePeriod++
    }
    return SportsRunWeeks((1..14).map { SportsRunWeek(it, a[it - 1], b[it - 1]) },
        parsed && totalA == counts.normal && totalB == counts.b, observed, unparsed, outsidePeriod, totalA, totalB)
}

fun sportsRunDate(month: String, day: String, start: LocalDate): LocalDate? {
    // Full dates first; the official grouped page may instead give month="11月", day="28日".
    val full = Regex("""(\d{4})[-/年.](\d{1,2})[-/月.](\d{1,2})""").find(day)
    if (full != null) return runCatching { LocalDate(full.groupValues[1].toInt(), full.groupValues[2].toInt(), full.groupValues[3].toInt()) }.getOrNull()
    val weekday = """[(（]?(?:星期|周)[一二三四五六日天1-7][)）]?"""
    val cleanDay = day.trim()
        .replace(Regex("""\s+$weekday\s*$|^$weekday\s*"""), "").trim()
        .replace(Regex("""\s+\d{1,2}:\d{2}(?::\d{2})?\s*$"""), "").trim()
        .replace(Regex("""\s*$weekday\s*$"""), "").trim()
    val md = Regex("""^\s*(\d{1,2})[-/月.](\d{1,2})[日号]?\s*$""").matchEntire(cleanDay)
    val ym = Regex("""(\d{4})[-/年.](\d{1,2})""").find(month)
    val m = ym?.groupValues?.get(2)?.toIntOrNull()
        ?: Regex("""^\s*(\d{1,2})\s*月?\s*$""").matchEntire(month)?.groupValues?.get(1)?.toIntOrNull()
        ?: md?.groupValues?.get(1)?.toIntOrNull() ?: return null
    if (md != null && md.groupValues[1].toInt() != m) return null
    val d = md?.groupValues?.get(2)?.toIntOrNull()
        ?: Regex("""^\s*(\d{1,2})\s*(?:日|号)?\s*$""").matchEntire(cleanDay)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    val years = ym?.groupValues?.get(1)?.toIntOrNull()?.let(::listOf) ?: listOf(start.year, start.year + 1)
    val candidates = years.mapNotNull { year -> runCatching { LocalDate(year, m, d) }.getOrNull() }
    return if (ym != null) candidates.singleOrNull()
        else candidates.minWithOrNull(
            compareBy<LocalDate>(
                { kotlin.math.abs(it.toEpochDays() - start.toEpochDays()) },
                { -it.toEpochDays() },
            ),
        )
}
