package com.xjtu.toolbox.util

/**
 * 学期名 / 学期代码 → 它属于哪个学年（秋季开学那一年）。乐跑、日程的学期列表据此只留入学以后的（#940）。
 *
 * 认得的写法：`2025-2026-1`、`2025-2026学年第二学期`、`2025—2026 秋`（取前一年）；
 * 只有一个年份的 `2026春` / `2026年春季学期` 算上一学年（2025），`2025秋` 算 2025。认不出返回 null。
 */
object TermYears {
    private val RANGE = Regex("""(\d{4})\s*[-–—~至]\s*\d{4}""")
    private val SINGLE = Regex("""(\d{4})""")
    private val SPRING = Regex("""春|夏|第二|第三|下学期""")

    fun academicStartYear(label: String): Int? {
        RANGE.find(label)?.let { return it.groupValues[1].toInt() }
        val year = SINGLE.find(label)?.groupValues?.get(1)?.toInt() ?: return null
        return if (SPRING.containsMatchIn(label)) year - 1 else year
    }

    /**
     * 只留入学那一学年及以后的；[enrollYear] 不知道（研究生、档案还没拉到）就原样返回，
     * 认不出学年的那一项也留着——宁可多列，不能把自己的学期藏掉。
     */
    fun <T> sinceEnroll(items: List<T>, enrollYear: Int?, label: (T) -> String): List<T> {
        if (enrollYear == null) return items
        return items.filter { item -> academicStartYear(label(item))?.let { it >= enrollYear } ?: true }
    }
}
