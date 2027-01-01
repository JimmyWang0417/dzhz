package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.attendance
import com.xjtu.toolbox.account.fetchSchedule
import com.xjtu.toolbox.account.scores
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.helloProfile
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.hello.MajorHistoryStore
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.MobileHomeSummaries
import com.xjtu.toolbox.jwapp.withPreciseScores
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ensureScheduleCache
import com.xjtu.toolbox.termreport.KnownTerm
import com.xjtu.toolbox.termreport.ReportArchive
import com.xjtu.toolbox.termreport.ReportDocuments
import com.xjtu.toolbox.termreport.ReportPageEnv
import com.xjtu.toolbox.termreport.StudentYears
import com.xjtu.toolbox.termreport.cachedStudentYears
import com.xjtu.toolbox.profile.StudentInfoCache
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.termreport.TermMajorRecord
import com.xjtu.toolbox.termreport.TermReportCalendar
import com.xjtu.toolbox.termreport.resolveProjectStory
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlin.io.encoding.Base64
import kotlin.time.Instant
import xjtutoolbox.shared.designsystem.generated.resources.Res

internal suspend fun loadReportLogo(): String? = try {
    val icon = Res.readBytes("drawable/app_icon")
    val mime = when (icon.firstOrNull()?.toInt()?.and(255)) {
        137 -> "image/png"
        '<'.code -> "image/svg+xml"
        else -> null
    }
    mime?.let { "data:$it;base64," + Base64.encode(icon) }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

internal suspend fun loadInstallDate(): LocalDate? = try {
    Host.call("reportInstalled", "").toLongOrNull()?.takeIf { it > 0 }
        ?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(CampusTimeZone).date }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

internal suspend fun loadProjectStory(refresh: Boolean) =
    resolveProjectStory(keyValueStore("project_story"), refresh) { publicRequest(it) }

internal class HarmonyReportEnvironment(
    override val reportAccountId: String?,
    override val reportAccountType: AccountType,
    private val schedule: com.xjtu.toolbox.schedule.KtorScheduleHost,
    private val card: com.xjtu.toolbox.card.KtorCampusCard,
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val reports: PhoneReportArchives,
    private val installedAt: () -> LocalDate?,
) : ReportPageEnv {
    private val current = schedule.captureSession()
    private val scores = accounts.scores(epoch, reportAccountId.orEmpty(), interactive = false, preciseInteractive = false)
    private val sports = com.xjtu.toolbox.account.KtorSports(accounts, epoch)
    override val calendar get() = reports.calendar

    private fun owns(account: String?) = account == reportAccountId && current()

    override fun cache(account: String?): ScheduleCacheStore {
        if (!owns(account)) throw CancellationException("账号已切换")
        return schedule.screenCache
    }

    override suspend fun customCourseCount(account: String?, termCode: String): Int {
        if (!owns(account)) return 0
        return schedule.customCourses.getByTerm(account.orEmpty(), termCode).size.takeIf { owns(account) } ?: 0
    }

    override fun fitness(account: String?) = if (owns(account)) MobileHomeSummaries.read(cache(account), AppRoute.Fitness.id) else null
    override fun saveFitness(stat: HomeStat, account: String?) {
        if (owns(account)) MobileHomeSummaries.push(cache(account), AppRoute.Fitness, stat.value, stat.detail, stat.lines)
    }

    override fun installDate() = installedAt()
    override fun majorHistory(account: String?): List<TermMajorRecord> =
        if (!owns(account)) emptyList() else MajorHistoryStore.read(account).map {
            TermMajorRecord(it.at, it.profession, it.department)
        }
    override suspend fun cardSnapshot(account: String?) =
        account?.takeIf(::owns)?.let { card.homeSnapshot(it) }

    private fun profile(account: String?) = account?.takeIf(::owns)?.let { accounts.profileFor(epoch, it)?.value }

    override fun studentYears(account: String?) = account?.takeIf(::owns)?.let {
        accounts.studentYearsFor(epoch, it)
    }

    override fun birthday(account: String?) = profile(account)?.birthdate?.take(10)?.let {
        runCatching { LocalDate.parse(it) }.getOrNull()
    }

    override suspend fun refreshStudentYears(account: String?): StudentYears? {
        if (!owns(account) || account == null) return null
        accounts.withAccount(epoch) { it.helloProfile() }
        return studentYears(account)
    }

    override fun rememberedReportTerms() = calendar.rememberedTerms()
    override suspend fun reportTerms(history: Boolean) =
        if (history) calendar.knownTermsWithHistory() else calendar.knownTerms()
    override fun rememberReportTerm(term: KnownTerm) = calendar.rememberResolved(term)

    override suspend fun projectStory(refresh: Boolean) = loadProjectStory(refresh)

    override fun termArchive(account: String?) = reports.termArchive(account)
    override fun yearArchive(account: String?) = reports.yearArchive(account)
    override fun termMeta(account: String?, code: String) = termArchive(account).termMeta(code)
    override suspend fun attendanceForReport() =
        reportAccountId?.takeIf { schedule.isLoggedIn }?.let { accounts.attendance(epoch, it) }

    override suspend fun campusCardForReport() = card.takeIf { schedule.isLoggedIn }
    override suspend fun fitnessForReport() = sports.fitness.takeIf { schedule.isLoggedIn }
    override suspend fun scheduleForReport() = schedule.source.takeIf { schedule.isLoggedIn }

    override suspend fun gradesForReport() =
        if (schedule.isLoggedIn) scores.getGrade(null).withPreciseScores(silentScores()) else null

    private suspend fun silentScores() = try {
        scores.preciseScores()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    override suspend fun fillReportSchedule(cache: ScheduleCacheStore, code: String, isCurrent: () -> Boolean): Boolean {
        val api = scheduleForReport() ?: return false
        ensureScheduleCache(cache, api, code, null, { current() && isCurrent() },
            fetchCourses = { term ->
                accounts.fetchSchedule(epoch, api, term, false) { current() && isCurrent() }.courses
            },
            holidays = { schedule.holidays.peekCached(cache) },
        )
        return current() && isCurrent()
    }
}

internal class PhoneReportArchives(
    private val owner: String?,
    schoolCalendar: SchoolCalendarSource,
    private val current: () -> Boolean,
) {
    val calendar = TermReportCalendar(keyValueStore("term_calendar"), schoolCalendar::terms)

    private fun archive(prefix: String, account: String?) =
        ReportArchive(PhoneReportDocuments(reportStore(prefix, owner)) { account == owner && current() })

    fun termArchive(account: String?) = archive(TERM_REPORTS, account)
    fun yearArchive(account: String?) = archive(YEAR_REPORTS, account)

    suspend fun cachedHomeStat(now: Long): com.xjtu.toolbox.home.CachedHomeStat? {
        if (owner == null || !current()) return null
        return com.xjtu.toolbox.termreport.cachedTermReportHomeStat(
            calendar = calendar,
            hasYear = { it in yearArchive(owner).years() },
            hasTerm = { it in termArchive(owner).termCodes() },
            now = now,
        )?.takeIf { current() }
    }

    suspend fun homeStat() = com.xjtu.toolbox.termreport.termReportHomeStat(
        status = { calendar.status(it, history = false) },
        hasYear = { it in yearArchive(owner).years() },
        hasTerm = { it in termArchive(owner).termCodes() },
    )
}

private const val TERM_REPORTS = "term_reports"
private const val YEAR_REPORTS = "year_reports"

private fun reportStore(prefix: String, account: String?) = keyValueStore(prefix + AccountContext.suffixFor(account))

internal fun clearReportArchives(account: String) {
    val cleanup = com.xjtu.toolbox.account.AccountCleanup()
    cleanup.step { reportStore(TERM_REPORTS, account).erasePartition() }
    cleanup.step { reportStore(YEAR_REPORTS, account).erasePartition() }
    cleanup.step { MajorHistoryStore.clear(account) }
    cleanup.finish()
}

private class PhoneReportDocuments(
    private val store: KeyValueStore,
    private val current: () -> Boolean,
) : ReportDocuments {
    override fun read(name: String) = if (current()) store.getString(name) else null
    override fun write(name: String, content: String) {
        if (current()) store.putString(name, content)
    }
    override fun remove(name: String) {
        if (current()) store.remove(name)
    }
    override fun names() = if (current()) store.keys() else emptySet()
}

internal fun KtorAccounts.studentYearsFor(epoch: Long, account: String): StudentYears? {
    if (account.isBlank() || !ownsSession(epoch, account)) return null
    return cachedStudentYears(profileFor(epoch, account)?.value, { ownsSession(epoch, account) }) {
        StudentInfoCache.cachedPublic(KeyValueScheduleCacheStore(StudentInfoCache.publicStore(account)))
    }
}
