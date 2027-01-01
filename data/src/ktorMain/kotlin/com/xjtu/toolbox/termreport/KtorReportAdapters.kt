package com.xjtu.toolbox.termreport

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.attendance.TermCodeMapper
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.calendar.SchoolTerm
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.home.CachedHomeStat
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.profile.StudentFieldLevel
import com.xjtu.toolbox.profile.StudentInfoDoc
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withTimeoutOrNull
import com.xjtu.toolbox.schedule.TermWeeks
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/*
 * 鸿蒙/Ktor 宿主与 `:feature:termreport` 之间的薄适配契约。
 * 数据模型（KnownTerm、TermStatus、StudentYears、TermMajorRecord、ProjectStory、TermReportMeta、
 * YearReportSchedule、MusicState、TERM_SONG_ID、YEAR_SONG_ID）全部直接复用 `:feature:termreport`。
 */

data class ReportImageExport(
    val savedCount: Int,
    val failedPages: List<Int>,
    val namedAlbum: Boolean = true,
    val share: suspend (String) -> Unit,
)

interface ReportViewerSurface {
    val isAttached: Boolean
    val modern: Boolean?
    val supportsExport: Boolean get() = true

    @Composable
    fun Mount(html: String, annual: Boolean, modifier: Modifier, onLoad: () -> Unit)

    fun setRendererGoneListener(listener: (() -> Unit)?)

    fun openContents()

    fun setPrivate(value: Boolean, result: (Boolean) -> Unit)

    suspend fun shareCurrent(title: String)

    suspend fun exportAll(album: String, onProgress: (Int, Int) -> Unit): ReportImageExport
}

interface ReportFrameSurface {
    suspend fun pageCount(): Int
    suspend fun start()
    suspend fun parts(page: Int, overlap: Int): Int
    suspend fun show(page: Int, part: Int, overlap: Int): Boolean
    fun finish(all: Boolean)
}

object ReportExportFrames {
    const val BRAND_HEIGHT_DP = 64
    const val BRAND_LABEL = "岱宗盒子 · dzhz.top" // l10n-ignore — 导出水印

    fun brandedDocument(html: String): String = html.replaceFirst(
        "</head>",
        """
        <style>
        body.sharing::after{content:"$BRAND_LABEL";pointer-events:none;position:fixed;inset:auto 0 0;
        height:${BRAND_HEIGHT_DP}px;z-index:2147483647;box-sizing:border-box;padding:12px 0 0 30px;
        display:flex;align-items:center;justify-content:center;font:bold 13px sans-serif;letter-spacing:.06em;
        color:rgba(255,255,255,.9);background:linear-gradient(transparent,rgba(0,0,0,.6))}
        body.sharing::before{content:"";position:fixed;bottom:15px;left:calc(50% - 80px);z-index:2147483647;
        width:22px;height:22px;pointer-events:none;background:var(--report-app-icon) center/contain no-repeat}
        </style></head>
        """.trimIndent(),
    )

    private const val OVERLAP = BRAND_HEIGHT_DP + 8

    suspend fun <T> current(surface: ReportFrameSurface, capture: suspend () -> T): T {
        try {
            surface.start()
            delay(120)
            return capture()
        } finally {
            surface.finish(false)
        }
    }

    suspend fun all(
        surface: ReportFrameSurface,
        onProgress: (Int, Int) -> Unit,
        capture: suspend (page: Int, name: String) -> Boolean,
    ): List<Int> {
        val total = surface.pageCount()
        if (total <= 0) return emptyList()
        val failed = mutableListOf<Int>()
        try {
            surface.start()
            repeat(total) { page ->
                currentCoroutineContext().ensureActive()
                val parts = surface.parts(page, OVERLAP).coerceIn(1, 8)
                var ok = true
                repeat(parts) { part ->
                    if (!surface.show(page, part, OVERLAP)) {
                        ok = false
                    } else {
                        delay(320)
                        val number = (page + 1).toString().padStart(2, '0')
                        val name = if (parts == 1) "$number.png" else "$number-${part + 1}.png"
                        if (!capture(page + 1, name)) ok = false
                    }
                }
                if (!ok) failed += page + 1
                onProgress(page + 1, total)
            }
        } finally {
            surface.finish(true)
        }
        return failed
    }
}

interface MusicOutput {
    fun prepare(url: String, ready: () -> Unit, failed: () -> Unit)
    fun output(play: Boolean, volume: Float)
    fun release()
}

private val musicCdnRegex = Regex(
    """https?://(?:[a-z0-9-]+\.)*music\.126\.net(?::443)?/[^?#]+\.mp3(?:\?[^#]*)?""",
    RegexOption.IGNORE_CASE,
)

internal suspend fun reportSongLocation(id: Long, request: suspend (String) -> Pair<Int, String?>): String? {
    if (id != TERM_SONG_ID && id != YEAR_SONG_ID) return null
    val (code, url) = request("https://music.163.com/song/media/outer/url?id=$id.mp3")
    if (code !in listOf(301, 302, 303, 307, 308) || url == null ||
        url.any { it.isWhitespace() || it.isISOControl() || it == '\\' } || !musicCdnRegex.matches(url)
    ) return null
    return "https://" + url.substringAfter("://")
}

internal suspend fun playReportMusic(
    songId: Long,
    enabled: Flow<Boolean>,
    request: suspend (String) -> Pair<Int, String?>,
    create: () -> MusicOutput,
    state: (MusicState) -> Unit,
    failed: () -> Unit,
) {
    var current: MusicOutput? = null
    val error = MutableStateFlow(false)
    try {
        enabled.combine(error) { play, broken ->
            check(!broken)
            play
        }.distinctUntilChanged().collectLatest { play ->
            if (!play) {
                current?.output(false, 0f)
                state(MusicState.OFF)
                return@collectLatest
            }
            if (current == null) {
                state(MusicState.LOADING)
                val url = checkNotNull(withTimeoutOrNull(8_000) { reportSongLocation(songId, request) })
                currentCoroutineContext().ensureActive()
                val candidate = create()
                val ready = CompletableDeferred<Unit>()
                var rejected = false
                try {
                    candidate.prepare(url, { ready.complete(Unit) }, {
                        rejected = true
                        if (current === candidate) error.value = true
                        else ready.completeExceptionally(IllegalStateException("Audio unavailable"))
                    })
                    checkNotNull(withTimeoutOrNull(15_000) { ready.await() })
                    currentCoroutineContext().ensureActive()
                    check(!rejected)
                    current = candidate
                } finally {
                    if (current !== candidate) candidate.release()
                }
            }
            val player = checkNotNull(current)
            player.output(true, 0f)
            state(MusicState.PLAYING)
            for (step in 1..20) {
                delay(70)
                player.output(true, 0.6f * step / 20)
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        failed()
    } finally {
        val last = current
        current = null
        last?.release()
        state(MusicState.OFF)
    }
}

interface ReportDocuments {
    fun read(name: String): String?
    fun write(name: String, content: String)
    fun remove(name: String)
    fun names(): Set<String>
}

class ReportArchive(private val documents: ReportDocuments) {
    fun saveTerm(code: String, html: String, meta: TermReportMeta?) {
        documents.write("$code.html", html)
        documents.remove("$code.txt")
        if (meta != null) saveTermMeta(code, meta)
    }

    fun saveTermMeta(code: String, meta: TermReportMeta) {
        runCatching { documents.write("$code.meta.json", AppJson.encodeToString(meta)) }
    }

    fun termMeta(code: String): TermReportMeta? = runCatching {
        documents.read("$code.meta.json")?.let { AppJson.decodeFromString<TermReportMeta>(it) }
    }.getOrNull()

    fun readDocument(name: String): String? = documents.read(name)

    fun writeDocument(name: String, content: String) {
        if (name.isBlank()) return
        documents.write(name, content)
    }

    fun removeDocument(name: String) {
        if (name.isBlank()) return
        documents.remove(name)
    }

    fun loadTerm(code: String): String? = documents.read("$code.html")

    fun termCodes(): List<String> = documents.names().mapNotNull(::htmlName).sortedDescending()

    fun saveYear(year: Int, html: String) = documents.write("$year.html", html)

    fun loadYear(year: Int): String? = documents.read("$year.html")

    fun years(): List<Int> = documents.names().mapNotNull { htmlName(it)?.toIntOrNull() }.sortedDescending()

    private fun htmlName(name: String): String? =
        name.takeIf { it.endsWith(".html") && it.length > ".html".length }?.removeSuffix(".html")
}

fun cachedStudentYears(
    profile: HelloProfile?,
    isCurrent: () -> Boolean = { true },
    publicDoc: () -> StudentInfoDoc?,
): StudentYears? {
    if (!isCurrent()) return null
    val years = if (profile != null && profile.grade in 1990..2100 && profile.schoolingLen > 0) {
        StudentYears(profile.grade, profile.schoolingLen)
    } else {
        val fields = publicDoc()?.parts.orEmpty().filterNot { it.restricted }
            .flatMap { it.rows.flatten() }.filter { it.level == StudentFieldLevel.PUBLIC }
        fun num(caption: String) = fields.firstOrNull { caption in it.caption }?.value
            ?.let { Regex("""\d+""").find(it)?.value?.toIntOrNull() }
        val grade = num("年级")?.takeIf { it in 1990..2100 } ?: return null // l10n-ignore — 上游档案字段名
        val len = num("学制")?.takeIf { it in 1..10 } ?: return null // l10n-ignore — 上游档案字段名
        StudentYears(grade, len)
    }
    return years.takeIf { isCurrent() }
}

interface ReportAnalysisEnv {
    val reportAccountId: String?
    val reportAccountType: AccountType
    val reportDispatcher: CoroutineDispatcher get() = Dispatchers.Default

    fun cache(account: String?): ScheduleCacheStore
    suspend fun customCourseCount(account: String?, termCode: String): Int
    fun fitness(account: String?): HomeStat?
    fun installDate(): LocalDate?
    fun majorHistory(account: String?): List<TermMajorRecord>
    suspend fun cardSnapshot(account: String?): CampusCardSnapshot?
    fun studentYears(account: String?): StudentYears? = null
    fun birthday(account: String?): LocalDate? = null
    suspend fun refreshStudentYears(account: String?): StudentYears? = null
    fun rememberedReportTerms(): List<KnownTerm>
    suspend fun reportTerms(history: Boolean): List<KnownTerm>
    suspend fun projectStory(refresh: Boolean): ProjectStory?
    fun termMeta(account: String?, code: String): TermReportMeta?
}

interface ReportFillEnv : ReportAnalysisEnv {
    val postgraduateAttendance: Boolean get() = reportAccountType == AccountType.POSTGRADUATE

    suspend fun attendanceForReport(): AttendanceSource?
    suspend fun campusCardForReport(): CampusCardSource?
    suspend fun fitnessForReport(): FitnessSource?
    suspend fun scheduleForReport(): JwxtScheduleSource?
    suspend fun gradesForReport(): List<TermScore>?
    suspend fun fillReportSchedule(cache: ScheduleCacheStore, code: String, isCurrent: () -> Boolean): Boolean
    fun rememberReportTerm(term: KnownTerm)
    fun saveFitness(stat: HomeStat, account: String?)
}

interface ReportPageEnv : ReportFillEnv {
    val calendar: TermReportCalendar
    fun termArchive(account: String? = reportAccountId): ReportArchive
    fun yearArchive(account: String? = reportAccountId): ReportArchive
}

private val reportTeachingTerm = Regex("""^\d{4}-\d{4}-[123]$""")

class TermReportCalendar(
    private val store: KeyValueStore,
    private val fetchTerms: suspend () -> List<SchoolTerm>,
) {
    private fun read(key: String): List<KnownTerm> = runCatching {
        AppJson.decodeFromString<List<KnownTerm>>(store.getString(key) ?: "[]")
    }.getOrDefault(emptyList())

    fun rememberedTerms(): List<KnownTerm> = read("terms")

    fun cachedReportTerm(code: String): KnownTerm? =
        rememberedTerms().firstOrNull { it.code == code }
            ?: BUILTIN_TERMS.firstOrNull { it.code == code }
            ?: read("resolved").firstOrNull { it.code == code }

    suspend fun knownTerms(): List<KnownTerm> {
        val remembered = rememberedTerms()
        val source = try {
            fetchTerms()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        val fetched = source.mapNotNull { t ->
            val code = TermCodeMapper.termCodeOf(t.yearName, t.termName).ifBlank { return@mapNotNull null }
            val weeksEnd = TermWeeks.dateOf(t.startDate, t.totalWeeks, 7)
            KnownTerm(code, t.termName, t.startDate.toString(), maxOf(t.endDate, weeksEnd).toString(), t.totalWeeks)
        }
        val all = (remembered.filter { r -> fetched.none { it.code == r.code } } + fetched).sortedBy { it.start }.takeLast(16)
        if (fetched.isNotEmpty()) store.putString("terms", AppJson.encodeToString(all))
        return all
    }

    suspend fun knownTermsWithHistory(base: List<KnownTerm>? = null): List<KnownTerm> {
        val calendar = base ?: knownTerms()
        val extra = (BUILTIN_TERMS + read("resolved"))
            .filter { e -> calendar.none { it.code == e.code } }.distinctBy { it.code }
        return (calendar + extra).filter { reportTeachingTerm.matches(it.code) }.sortedBy { it.start }
    }

    fun rememberResolved(t: KnownTerm) {
        if (!reportTeachingTerm.matches(t.code)) return
        val all = (read("resolved").filter { it.code != t.code } + t).sortedBy { it.start }.takeLast(16)
        runCatching { store.putString("resolved", AppJson.encodeToString(all)) }
    }

    suspend fun status(today: LocalDate, history: Boolean): TermStatus {
        val all = knownTerms()
        val candidates = if (history) {
            knownTermsWithHistory(all).filter { it.code >= HISTORY_FLOOR && !it.code.endsWith("-3") }
        } else all
        return reportStatusFor(today, all, candidates)
    }
}

private fun reportStatusFor(
    today: LocalDate,
    terms: List<KnownTerm>,
    candidates: List<KnownTerm> = terms,
): TermStatus {
    val current = terms.firstOrNull { today >= it.startDate && today <= it.endDate }
    return TermStatus(
        ended = terms.filter { it.endDate < today }.maxByOrNull { it.start },
        current = current?.let { it to ((today.toEpochDays() - it.startDate.toEpochDays()) / 7 + 1).toInt() },
        allEnded = candidates.filter { it.endDate < today }.sortedByDescending { it.start },
    )
}

private const val REPORT_STORY_URL = "https://dl.dzhz.top/project_story.json"

internal fun parseProjectStory(text: String?): ProjectStory? {
    if (text == null) return null
    return try {
        AppJson.decodeFromString<ProjectStory>(text).also { story ->
            LocalDate.parse(story.date)
            LocalDate.parse(story.born.take(10))
            if (story.born.length > 10) LocalDateTime.parse(story.born)
            story.releases.forEach { LocalDate.parse(it.d) }
            story.stars.forEach { LocalDate.parse(it) }
            story.firstIssue?.let { LocalDate.parse(it.date) }
            story.hottestIssue?.date?.takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) }
        }
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal suspend fun resolveProjectStory(
    store: KeyValueStore,
    refresh: Boolean,
    fetch: suspend (String) -> String?,
): ProjectStory? {
    val online = if (refresh) try {
        fetch(REPORT_STORY_URL)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    } else null
    val current = parseProjectStory(online)
    val cached = parseProjectStory(store.getString("json"))
    val bundled = bundledProjectStory()
    val latest = listOfNotNull(current, cached, bundled).maxByOrNull { LocalDate.parse(it.date) }
    if (current != null && latest === current) store.putString("json", online)
    return latest
}

suspend fun termReportHomeStat(
    status: suspend (LocalDate) -> TermStatus,
    hasYear: (Int) -> Boolean,
    hasTerm: (String) -> Boolean,
    today: LocalDate = todayOnCampus(),
): HomeStat = annualHomeStat(today, hasYear) ?: semesterHomeStat(status(today), hasTerm)

suspend fun cachedTermReportHomeStat(
    calendar: TermReportCalendar,
    hasYear: (Int) -> Boolean,
    hasTerm: (String) -> Boolean,
    now: Long,
): CachedHomeStat? {
    currentCoroutineContext().ensureActive()
    val today = campusDateTimeOf(now).date
    val stat = annualHomeStat(today, hasYear) ?: run {
        val terms = calendar.rememberedTerms()
        if (terms.isEmpty()) return null
        val status = reportStatusFor(today, terms)
        if (status.current == null && status.ended == null) return null
        semesterHomeStat(status, hasTerm)
    }
    currentCoroutineContext().ensureActive()
    return CachedHomeStat.throughCampusDay(stat, now)
}

private fun annualHomeStat(today: LocalDate, hasYear: (Int) -> Boolean): HomeStat? {
    val s = DataStrings.current
    val year = YearReportSchedule.availableYear(today)
    if (year >= 2026 && !hasYear(year)) return HomeStat(s.ktorReportAnnualTitle, s.ktorReportYearLabel(year))
    val left = (YearReportSchedule.unlockDate(today.year).toEpochDays() - today.toEpochDays()).toInt()
    if (today.year >= 2026 && left in 1..30) {
        return HomeStat(
            if (left == 1) s.ktorReportUnlockTomorrow else s.ktorReportUnlockDays(left),
            s.ktorReportAnnualYearTitle(today.year),
        )
    }
    return null
}

private fun semesterHomeStat(term: TermStatus, hasTerm: (String) -> Boolean): HomeStat {
    val s = DataStrings.current
    val ended = term.ended ?: return term.current?.let { (current, week) ->
        HomeStat(s.ktorReportWeekProgress(week, current.weeks), s.ktorReportUnlockAfterTerm)
    } ?: HomeStat(s.ktorReportNotReady, s.ktorReportGeneratedAfterTerm)
    return HomeStat(if (hasTerm(ended.code)) s.ktorReportReviewable else s.ktorReportReady, ended.name)
}
