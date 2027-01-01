package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * 考试的时间判断：「下一场考试还有几天」，以及每一场现在处于什么状态。
 *
 * 独立出来是因为消费者很多：日程页的考试卡片和列表、常驻的倒计时横幅、
 * 屁岱的倒计时气泡、今日栏的「接下来」。日期、时间的解析容错和「快考试了」的阈值
 * 都只该有一份，否则会出现气泡说「还有 3 天」、卡片却还没变红这种前后不一。
 */
object ExamCountdown {

    /**
     * 「快考试了」的阈值：距今 1 到 [SOON_DAYS] 天算快了。
     * 屁岱的考试提醒（ProactiveBubble 的 EXAM_AHEAD_DAYS）也引用它，两边在同一天变。
     */
    const val SOON_DAYS = 3

    /** 一场考试此刻所处的状态。决定卡片的颜色、标签和排序。 */
    enum class ExamPhase {
        /** 今天考，而且还没到结束时刻（或者结束时刻解析不出来）。 */
        TODAY,

        /** 距今 1 到 [SOON_DAYS] 天。 */
        SOON,

        /** 更远。 */
        LATER,

        /** 日期已过，或者今天的考试已经过了结束时刻。 */
        ENDED,

        /** 日期解析不出来。不猜，单独放。 */
        UNDATED,
    }

    data class Next(val exam: ExamItem, val date: LocalDate, val daysLeft: Int) {
        /** 今天考、明天考单独措辞，别显示成「还有 0 天」。 */
        val label: String
            get() = when (daysLeft) {
                0 -> "今天考试"
                1 -> "明天就考"
                else -> "还有 $daysLeft 天"
            }
    }

    /**
     * 教务的 `examDate` 有 `2026-01-05` 和 `2026年1月5日` 两种写法，都见过，都要认。
     * 认不出的当作没有日期直接丢掉——宁可少提醒一场，也不能把日期算错了去催用户。
     *
     * 月、日一位两位都要认（`LocalDate.parse` 只认两位，`2026-1-5` 会被当成没日期）；不合法返回 null。
     */
    fun parseDate(raw: String): LocalDate? {
        val s = raw.replace("年", "-").replace("月", "-").replace("日", "").trim()
        val parts = s.split("-")
        if (parts.size != 3) return null
        val year = parts[0].toIntOrNull() ?: return null
        val month = parts[1].toIntOrNull() ?: return null
        val day = parts[2].toIntOrNull() ?: return null
        return runCatching { LocalDate(year, month, day) }.getOrNull()
    }

    /**
     * `examTime` 形如 `14:30-16:30`。连接符见过 `-`、`~`、`～`、`—`、`至`、`到`，
     * 冒号也可能是全角的，都要认。解析不出来返回 null。
     */
    private val TIME_RANGE = Regex("""(\d{1,2})[:：](\d{2})\s*[-~～—–至到]+\s*(\d{1,2})[:：](\d{2})""")
    private val SINGLE_TIME = Regex("""(\d{1,2})[:：](\d{2})""")

    private fun timeOf(h: String, m: String): LocalTime? =
        runCatching { LocalTime(h.toInt(), m.toInt()) }.getOrNull()

    /** 开考时刻；只写了一个时间的也算开考时刻。 */
    fun startTimeOf(exam: ExamItem): LocalTime? {
        TIME_RANGE.find(exam.examTime)?.let { m ->
            return timeOf(m.groupValues[1], m.groupValues[2])
        }
        return SINGLE_TIME.find(exam.examTime)?.let { timeOf(it.groupValues[1], it.groupValues[2]) }
    }

    /** 结束时刻。只有写成时间段才有，单个时间不猜考多久。 */
    fun endTimeOf(exam: ExamItem): LocalTime? =
        TIME_RANGE.find(exam.examTime)?.let { timeOf(it.groupValues[3], it.groupValues[4]) }

    /**
     * 这场考试此刻的状态。
     *
     * 今天的考试只有在**确实解析出了结束时刻、并且已经过了**的时候才算结束；
     * 时间写得乱、解析不出来的，宁可一直标成「今天」到半夜，也不能提前把它压暗成「已结束」。
     */
    fun phaseOf(exam: ExamItem, now: LocalDateTime = nowOnCampus()): ExamPhase {
        val date = parseDate(exam.examDate) ?: return ExamPhase.UNDATED
        val today = now.date
        return when {
            date < today -> ExamPhase.ENDED
            date == today -> {
                val end = endTimeOf(exam)
                if (end != null && now.time > end) ExamPhase.ENDED else ExamPhase.TODAY
            }
            date.toEpochDays() - today.toEpochDays() <= SOON_DAYS -> ExamPhase.SOON
            else -> ExamPhase.LATER
        }
    }

    /** [date] 那天有没有考试，考完的也算。 */
    fun anyOn(exams: List<ExamItem>, date: LocalDate): Boolean = exams.any { parseDate(it.examDate) == date }

    /**
     * 最近的一场还没考完的考试。全都考完了返回 null。
     *
     * 按 [phaseOf] 判断：今天下午已经考完的那一场会被跳过，横幅和气泡直接指向下一场。
     */
    fun next(exams: List<ExamItem>, now: LocalDateTime): Next? = upcoming(exams, now).firstOrNull()

    /**
     * 还没考完的考试，先考的在前。同一天的按开考时刻排（教务给的是倒序，只比日期会取到当天晚的那场），
     * 时刻解析不出的排在当天最后。
     */
    fun upcoming(exams: List<ExamItem>, now: LocalDateTime): List<Next> {
        val today = now.date
        return exams
            .filter { phaseOf(it, now) != ExamPhase.ENDED }
            .mapNotNull { e -> parseDate(e.examDate)?.let { Next(e, it, (it.toEpochDays() - today.toEpochDays()).toInt()) } }
            .sortedWith(compareBy<Next> { it.date }.thenBy(nullsLast()) { startTimeOf(it.exam) })
    }

    /**
     * 按日期算的旧入口，保留给现有调用方。
     *
     * 传的是今天（包括不传、用默认值）时，用此刻的时间判断，今天已考完的会被跳过；
     * 传的是别的日期时，按那一天的零点算，行为和以前一样：那天的考试都还没考。
     */
    fun next(exams: List<ExamItem>, today: LocalDate = todayOnCampus()): Next? =
        if (today == todayOnCampus()) next(exams, nowOnCampus())
        else next(exams, LocalDateTime(today, LocalTime(0, 0)))

    /** 比较考试场次，并返回下一轮应使用的快照。空表和无法识别的行不推进快照。 */
    data class Comparison(val exams: List<ExamItem>, val changes: List<String>)

    fun changes(old: List<ExamItem>?, new: List<ExamItem>, now: LocalDateTime = nowOnCampus()): List<String> =
        compare(old, new, now)?.changes.orEmpty()

    fun compare(old: List<ExamItem>?, new: List<ExamItem>, now: LocalDateTime = nowOnCampus()): Comparison? {
        val incoming = new.map(::normalized).distinct()
        if (incoming.isEmpty() || incoming.any { it.courseCode.isEmpty() && it.courseName.isEmpty() }) return null
        val before = old.orEmpty().map(::normalized).distinct().toMutableList()
        if (before.isEmpty()) return Comparison(withoutPartialCopies(incoming, incoming), emptyList())

        val remaining = incoming.toMutableList()
        val matched = mutableListOf<Pair<ExamItem, ExamItem>>()
        val exact = remaining.iterator()
        while (exact.hasNext()) {
            val exam = exact.next()
            val index = before.indices.singleOrNull {
                sameCourse(before[it], exam) && fields(before[it]) == fields(exam)
            }
            if (index != null) {
                matched += before.removeAt(index) to exam
                exact.remove()
            }
        }

        // 完全相同的场次先消掉。余下的按日期、时间、考场、座位配对，双方都只有一个最佳候选才采用。
        while (true) {
            val pair = remaining.firstNotNullOfOrNull { exam ->
                val previous = bestMatch(exam, before) ?: return@firstNotNullOfOrNull null
                (previous to exam).takeIf { bestMatch(previous, remaining) == exam }
            } ?: break
            before.remove(pair.first)
            remaining.remove(pair.second)
            matched += pair
        }

        // 缺字段且无法确认是哪一场时，等待一份完整响应，以免误报删除或换场。
        if (remaining.any { exam ->
                before.any { sameCourse(it, exam) && isIncompleteComparedWith(exam, it) }
            } || matched.any { (previous, exam) ->
                isIncompleteComparedWith(exam, previous) && before.any { sameCourse(it, exam) }
            }
        ) return null

        // 已经和旧表匹配的残缺行可能是另一场考试，只有剩余的残缺副本能安全去掉。
        val additions = withoutPartialCopies(remaining, incoming)
        val resolved = matched.map { (previous, exam) ->
            previous to exam.copy(
                courseCode = exam.courseCode.ifEmpty { previous.courseCode },
                courseName = exam.courseName.takeUnless { it == exam.courseCode }.orEmpty().ifEmpty { previous.courseName },
                examDate = exam.examDate.ifEmpty { previous.examDate },
                examTime = if (startTimeOf(exam) == startTimeOf(previous) &&
                    endTimeOf(exam) == null && endTimeOf(previous) != null
                ) previous.examTime else exam.examTime.ifEmpty { previous.examTime },
                location = exam.location.ifEmpty { previous.location },
                seatNumber = exam.seatNumber.ifEmpty { previous.seatNumber },
            )
        }
        val changes = resolved.mapNotNull { (previous, exam) ->
            if (phaseOf(exam, now) == ExamPhase.ENDED) return@mapNotNull null
            val differences = FIELD_NAMES.zip(fields(previous).zip(fields(exam))).mapNotNull { (label, values) ->
                val (a, b) = values
                if (a == b) null else "$label ${a.ifEmpty { "未定" }} → ${b.ifEmpty { "未定" }}"
            }
            differences.takeIf { it.isNotEmpty() }?.let { "${name(exam)}：${it.joinToString("，")}" }
        } + additions.filter { it.examDate.isNotEmpty() && phaseOf(it, now) != ExamPhase.ENDED }.map {
            "新增 ${name(it)}：" + listOf(it.examDate, it.examTime, it.location).filter(String::isNotEmpty).joinToString(" ")
        } + before.filter { phaseOf(it, now) != ExamPhase.ENDED }.map {
            "${name(it)}：考试表里没有这场了，去日程页确认一下"
        }
        return Comparison((resolved.map { it.second } + additions).distinct(), changes)
    }

    private val FIELD_NAMES = listOf("日期", "时间", "考场", "座位")
    private val SPACE = Regex("""[\s\p{Z}]+""")
    private val UNSET = setOf("", "-", "--", "未定", "待定", "暂无", "无", "null")

    private fun clean(raw: String): String = SPACE.replace(raw.map { ch ->
        if (ch in '\uFF01'..'\uFF5E') ch - 0xFEE0 else ch
    }.joinToString(""), " ").trim()

    private fun value(raw: String): String = clean(raw).takeUnless { it.lowercase() in UNSET }.orEmpty()

    /** 统一全半角、日期和时间的写法，「未定」一类当作没写。不同来源的考试表先过一遍再比较。 */
    fun normalized(exam: ExamItem): ExamItem {
        val cleaned = exam.copy(examTime = value(exam.examTime))
        val start = startTimeOf(cleaned)
        val end = endTimeOf(cleaned)
        return exam.copy(
            courseName = clean(exam.courseName),
            courseCode = clean(exam.courseCode),
            examDate = parseDate(clean(exam.examDate).replace(" ", ""))?.toString().orEmpty(),
            examTime = if (start == null) "" else if (end == null) start.toString() else "$start-$end",
            location = value(exam.location).replace(" ", ""),
            seatNumber = value(exam.seatNumber).let { it.toIntOrNull()?.toString() ?: it },
        )
    }

    private fun sameCourse(a: ExamItem, b: ExamItem): Boolean =
        if (a.courseCode.isNotEmpty() && b.courseCode.isNotEmpty()) a.courseCode == b.courseCode
        else a.courseName.isNotEmpty() && a.courseName == b.courseName

    private fun fields(exam: ExamItem): List<String> =
        listOf(exam.examDate, exam.examTime, exam.location, exam.seatNumber)

    private fun withoutPartialCopies(rows: List<ExamItem>, incoming: List<ExamItem>): List<ExamItem> =
        rows.filterNot { exam ->
            incoming.any { other ->
                fields(exam) != fields(other) && sameCourse(exam, other) &&
                    fields(exam).zip(fields(other)).all { (a, b) -> a.isEmpty() || a == b }
            }
        }

    private fun isIncompleteComparedWith(exam: ExamItem, previous: ExamItem): Boolean =
        (exam.courseCode.isEmpty() && previous.courseCode.isNotEmpty()) ||
            fields(exam).zip(fields(previous)).any { (current, old) -> current.isEmpty() && old.isNotEmpty() }

    private fun name(exam: ExamItem): String = exam.courseName.ifEmpty { exam.courseCode }

    private fun bestMatch(exam: ExamItem, candidates: List<ExamItem>): ExamItem? {
        val scores = candidates.filter { sameCourse(exam, it) }.map { candidate ->
            val score = listOf(8, 4, 2, 1).zip(fields(exam).zip(fields(candidate))).sumOf { (weight, values) ->
                if (values.first.isNotEmpty() && values.first == values.second) weight else 0
            }
            candidate to score
        }
        val best = scores.maxOfOrNull { it.second } ?: return null
        return scores.singleOrNull { it.second == best }?.first
    }
}
