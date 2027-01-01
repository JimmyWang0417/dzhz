package com.xjtu.toolbox.termreport

import kotlinx.coroutines.IO
import com.xjtu.toolbox.schedule.courseNameKey
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/**
 * 学期总结的「成绩出齐没有」：学期一结束就能生成，不等成绩；但成绩出齐时要提醒一次，
 * 回来刷新就是完整的一份（成绩往往在学期结束后一两周才出，不提醒的话大多数人不会再回来）。
 *
 * - 「该出成绩的课」= 本学期课表里学校排的课（按课程号对齐），去掉自建日程、整学期没排课时的课，
 *   以及 **1 学分及以下** 的课（这类小课常常拖着不出分，不能让它挡住「出齐」）。
 *   课表接口不给学分，学分按课程号另外查（[JwxtScheduleSource.courseCredits]，缓存在 [ScheduleCache.readCredits]）；
 *   查不到学分的课照样算「该出」。
 * - 已出分取并集：成绩页存的缓存，加上后台查新成绩时记下的「这学期哪些课已出分」（[recordGraded]）。
 *   后台那一路只有移动教务的粗分（没评教的课不给分），不拿它覆盖成绩缓存，只用来判断出没出。
 */
object TermReportGrades {

    /** 学分不超过这个的课不算进「出齐」。 */
    const val SMALL_CREDIT = 1.0

    /** 学期结束超过这么多天就不再为它发提醒（比如隔了一学期才装上盒子）。 */
    private const val NOTIFY_WITHIN_DAYS = 60

    data class Progress(
        val term: KnownTerm,
        /** 该出成绩的课：课程号 → 课名。 */
        val expected: Map<String, String>,
        /** 已出分的课：每门一个标识，课程号或规整后的课名。 */
        val graded: Set<String>,
    ) {
        val missing: List<String> get() = expected.filter { (code, name) -> code !in graded && normName(name) !in graded }.values.toList()
        val gradedCount get() = expected.size - missing.size

        /** 该出的都出了；对不上课表（没有该出的课）不算出齐。 */
        val complete get() = expected.isNotEmpty() && missing.isEmpty()
    }

    suspend fun progress(env: TermReportEnv, account: String?, term: KnownTerm, includeRecorded: Boolean = true): Progress =
        progress(env.cache(account), account, term, includeRecorded)

    /** [cache] 是这个账号的 JSON 缓存（后台查成绩时手里只有它）。 */
    /**
     * [includeRecorded]：要不要算上后台查成绩时记下的「已出分」。判断「该不该提醒」要算上；
     * 判断「这份报告用的成绩齐不齐」不能算——后台记下的不一定已经进了成绩缓存。
     */
    suspend fun progress(cache: ScheduleCacheStore, account: String?, term: KnownTerm, includeRecorded: Boolean = true): Progress = withContext(Dispatchers.IO) {
        val courses = runCatching { ScheduleCache.readCourses(cache, term.code) }.getOrNull().orEmpty()
        val credits = runCatching { ScheduleCache.readCredits(cache, term.code) }.getOrDefault(emptyMap())
        val cached = runCatching { StoreJwappScoreCache(cache).read(Long.MAX_VALUE) }.getOrNull().orEmpty()
        Progress(
            term = term,
            expected = expectedCourses(courses, term.weeks, credits),
            graded = gradedKeys(cached, term.code) + if (includeRecorded) recordedGraded(account, term.code) else emptySet(),
        )
    }

    /** 该出成绩的课：学校排的、有课时的、学分不是 1 及以下的（不知道学分的也算）；同一课程号只算一门。 */
    internal fun expectedCourses(courses: List<CourseItem>, weeks: Int, credits: Map<String, Double>): Map<String, String> =
        courses.asSequence()
            .filter { !it.isUserCreated && it.courseCode.isNotBlank() }
            .filter { c -> c.getWeeks().any { it in 1..weeks.coerceAtLeast(1) } }
            .filter { c -> credits[c.courseCode]?.let { it > SMALL_CREDIT } ?: true }
            .associate { it.courseCode to it.courseName }

    /** 一个学期已出分的课，每门一个标识：有课程号用课程号，没有（个别成绩条目不带）用规整后的课名。 */
    internal fun gradedKeys(terms: List<TermScore>, termCode: String): Set<String> =
        terms.firstOrNull { it.termCode == termCode }?.scoreList.orEmpty()
            .map { it.courseCode?.takeIf { c -> c.isNotBlank() } ?: normName(it.courseName) }
            .toSet()

    /** 课名规整：去空白（含全角空格）、括号统一成半角（「大学物理（1）」「大学物理(1)」算同一门）。 */
    internal fun normName(name: String): String = name.courseNameKey()

    /**
     * 补查这学期课表里还不知道学分的课（按课程号去全校课程查），写进学分缓存。
     * 真有课要查时才去取教务会话 [source]；拿不到或查失败就算了：不知道学分的课照样算「该出」。
     * 返回查清了没有：每门课要么知道学分，要么确认查不到。
     */
    suspend fun ensureCredits(cache: ScheduleCacheStore, source: suspend () -> JwxtScheduleSource?, term: KnownTerm, today: LocalDate = todayOnCampus()): Boolean =
        withContext(Dispatchers.IO) {
            val courses = runCatching { ScheduleCache.readCourses(cache, term.code) }.getOrNull().orEmpty()
            val known = ScheduleCache.readCredits(cache, term.code)
            // 查过但没查到学分的课，一周内不再问：后台每 6 小时一轮、每次打开页面都会走到这里
            val wanted = courses.filter { !it.isUserCreated && it.courseCode.isNotBlank() }
                .map { it.courseCode }.distinct().filter { it !in known && !recentlyTried(term.code, it, today) }
            if (wanted.isEmpty()) return@withContext true
            val fresh = try {
                source()?.courseCredits(term.code, wanted) ?: return@withContext false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@withContext false
            }
            // 只记「确认查不到」的；请求失败、半路取消的不记，下次照样查
            fresh.notFound.forEach { markTried(term.code, it, today) }
            if (fresh.credits.isNotEmpty()) ScheduleCache.writeCredits(cache, term.code, ScheduleCache.readCredits(cache, term.code) + fresh.credits)
            wanted.all { it in fresh.credits || it in fresh.notFound }
        }

    // ── 后台查成绩时记下的「哪些课已出分」与提醒状态 ──

    private val store get() = keyValueStore("term_report_grades")

    private const val CREDIT_RETRY_DAYS = 7

    private fun triedKey(term: String, code: String) = "creditTried:$term:$code"

    private fun recentlyTried(term: String, code: String, today: LocalDate): Boolean =
        store.getString(triedKey(term, code))?.toLongOrNull()?.let { today.toEpochDays() - it < CREDIT_RETRY_DAYS } == true

    private fun markTried(term: String, code: String, today: LocalDate) = store.putString(triedKey(term, code), today.toEpochDays().toString())

    private fun gradedKey(account: String?, code: String) = "graded:${account.orEmpty()}:$code"
    private fun notifiedKey(account: String?, code: String) = "notified:${account.orEmpty()}:$code"

    private fun recordedGraded(account: String?, code: String): Set<String> = runCatching {
        AppJson.decodeFromString<List<String>>(store.getString(gradedKey(account, code)) ?: "[]").toSet()
    }.getOrDefault(emptySet())

    /** 后台查到的全部成绩：记下每个学期已出分的课（只记出没出，不存分数）。 */
    fun recordGraded(terms: List<TermScore>, account: String?) {
        for (t in terms) {
            val keys = gradedKeys(terms, t.termCode)
            if (keys.isEmpty()) continue
            val merged = recordedGraded(account, t.termCode) + keys
            store.putString(gradedKey(account, t.termCode), AppJson.encodeToString(merged.toList()))
        }
    }

    /** 后台见过、成绩缓存里还没有的分（刚出的）：生成前要重拉一次成绩，不然会漏掉。 */
    suspend fun cacheBehind(cache: ScheduleCacheStore, account: String?, termCode: String): Boolean = withContext(Dispatchers.IO) {
        val cached = runCatching { StoreJwappScoreCache(cache).read(Long.MAX_VALUE) }.getOrNull().orEmpty()
        // 后台那路（移动教务粗分）个别条目没课程号、记的是课名；缓存里合并了精确成绩后同一门有了课程号。
        // 两种身份都算上，不然差集永远非空，每次打开都重拉成绩
        val inCache = cached.firstOrNull { it.termCode == termCode }?.scoreList.orEmpty()
            .flatMap { listOfNotNull(it.courseCode?.takeIf { c -> c.isNotBlank() }, normName(it.courseName)) }.toSet()
        (recordedGraded(account, termCode) - inCache).isNotEmpty()
    }

    /** 删账号时清掉它的记录，键里带着学号。 */
    fun clearAccount(account: String) {
        val own = listOf("graded:$account:", "notified:$account:")
        store.keys().filter { key -> key == "since:$account" || own.any(key::startsWith) }.forEach(store::remove)
    }

    /** 这一学期提醒到哪一步了：没提醒 / 已提醒「学期总结好了」 / 已提醒「成绩出齐了」。 */
    enum class Notified { NONE, READY, COMPLETE }

    fun notified(account: String?, code: String): Notified =
        runCatching { Notified.valueOf(store.getString(notifiedKey(account, code)) ?: "NONE") }.getOrDefault(Notified.NONE)

    private fun markNotified(account: String?, code: String, state: Notified) = store.putString(notifiedKey(account, code), state.name)

    /** 这个账号在本机从哪天开始有手账提醒；没记过就记成今天。打开 App 时就要记，后台第一次查成绩可能晚很多天。 */
    fun startedOn(account: String?, today: LocalDate = todayOnCampus()): LocalDate {
        val key = "since:${account.orEmpty()}"
        store.getString(key)?.let { saved -> runCatching { LocalDate.parse(saved) }.getOrNull() }?.let { return it }
        store.putString(key, today.toString())
        return today
    }

    /**
     * 提醒状态怎么走（纯函数，好测）：
     * - 没提醒过：发「学期总结好了」，成绩出齐了就直接记到 COMPLETE，没出齐记到 READY；
     * - READY：成绩出齐了再发一次「成绩出齐了」；
     * - COMPLETE：不再发。
     * 返回（新状态，标题，正文）；不该发返回 null。
     */
    internal fun decide(state: Notified, termName: String, complete: Boolean, expectedEmpty: Boolean, missing: Int): Triple<Notified, String, String>? =
        when (state) {
            Notified.NONE -> when {
                complete -> Triple(Notified.COMPLETE, "学期手账写好了", "${termName}的成绩都出齐了，坐下来翻翻这学期吧")
                expectedEmpty -> Triple(Notified.READY, "学期手账写好了", "${termName}告一段落，坐下来翻翻这学期吧")
                else -> Triple(Notified.READY, "学期手账写好了", "${termName}结束了，还有 $missing 门成绩没出，出齐了再喊你")
            }
            Notified.READY -> if (complete) Triple(Notified.COMPLETE, "成绩出齐了", "${termName}的成绩都到齐了，打开学期手账就是完整的一份") else null
            Notified.COMPLETE -> null
        }

    /**
     * 后台查完成绩后调：该提醒就返回要发的那条，**发出去之后**调 [ReportReminder.commit] 记下状态
     * （通知没权限、中途切了账号，就不记，下一轮再试）。
     * 只看最近结束的**正常学期**：小学期结束不发，也不会把春季学期「成绩出齐了」那条挤掉。学期结束太久才第一次检查的，不补发第一条。
     *
     * [skipEnded]：这一端原先没有手账提醒。开始有提醒那天（[startedOn]）之前就结束了的学期不补发第一条，
     * 那时成绩还没出齐的，出齐时照常告诉一声。
     */
    suspend fun notificationAfterGrades(
        cache: ScheduleCacheStore,
        account: String?,
        source: suspend () -> JwxtScheduleSource?,
        today: LocalDate = todayOnCampus(),
        skipEnded: Boolean = false,
    ): ReportReminder? {
        val since = if (skipEnded) startedOn(account, today) else null
        val term = termStatus(today).allEnded.firstOrNull { !it.code.endsWith("-3") } ?: return null
        return notificationFor(term, cache, account, source, today, since)
    }

    /** [since] 之前就结束了的学期不补发第一条；null 是不看。 */
    internal suspend fun notificationFor(
        term: KnownTerm,
        cache: ScheduleCacheStore,
        account: String?,
        source: suspend () -> JwxtScheduleSource?,
        today: LocalDate,
        since: LocalDate?,
    ): ReportReminder? {
        val state = notified(account, term.code)
        if (state == Notified.COMPLETE) return null
        // 学期结束太久才装上盒子的，不补发第一条；已经发过第一条的，成绩再晚出齐也要告诉一声
        if (state == Notified.NONE && today.toEpochDays() - term.endDate.toEpochDays() > NOTIFY_WITHIN_DAYS) return null
        val settled = ensureCredits(cache, source, term, today)
        val p = progress(cache, account, term)
        if (state == Notified.NONE && since != null && term.endDate < since) {
            // 差的那几门可能只是 1 学分的小课。没查清就记成「没出齐」，以后查到学分会当成刚出齐来提醒
            if (!settled && !p.complete) return null
            markNotified(account, term.code, if (p.complete || p.expected.isEmpty()) Notified.COMPLETE else Notified.READY)
            return null
        }
        val (next, title, text) = decide(state, term.name, p.complete, p.expected.isEmpty(), p.missing.size) ?: return null
        return ReportReminder(title, text) { markNotified(account, term.code, next) }
    }
}

/** 一条待发的总结提醒：发出去之后调 [commit] 记下「已提醒」。 */
class ReportReminder(val title: String, val text: String, val commit: () -> Unit)
