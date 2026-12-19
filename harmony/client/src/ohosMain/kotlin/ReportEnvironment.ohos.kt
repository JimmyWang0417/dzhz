package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.KtorScores
import com.xjtu.toolbox.attendance.attendance
import com.xjtu.toolbox.auth.AccountType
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
import kotlin.time.Instant

internal class HarmonyReportEnvironment(
    override val reportAccountId: String?,
    override val reportAccountType: AccountType,
    private val schedule: PhoneScheduleHost,
    private val card: PhoneCard,
    private val accounts: KtorAccounts,
    private val epoch: Long,
    schoolCalendar: SchoolCalendarSource,
    private val installedAt: () -> Instant?,
) : ReportPageEnv {
    private val current = schedule.captureSession()
    private val scores = KtorScores(accounts, epoch, interactive = false, preciseInteractive = false)
    private val sports = HarmonySports(accounts, epoch)
    override val calendar = TermReportCalendar(keyValueStore("term_calendar"), schoolCalendar::terms)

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

    override fun installDate() = installedAt()?.toLocalDateTime(CampusTimeZone)?.date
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

    override suspend fun projectStory(refresh: Boolean) =
        resolveProjectStory(keyValueStore("project_story"), refresh) { publicRequest(it) }

    private fun archive(prefix: String, account: String?): ReportArchive {
        val store = reportStore(prefix, reportAccountId)
        return ReportArchive(PhoneReportDocuments(store) { owns(account) })
    }

    override fun termArchive(account: String?) = archive("term_reports", account)
    override fun yearArchive(account: String?) = archive("year_reports", account)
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

private fun reportStore(prefix: String, account: String?) = keyValueStore(prefix + AccountContext.suffixFor(account))

internal fun clearReportArchives(account: String) {
    reportStore("term_reports", account).clear()
    reportStore("year_reports", account).clear()
    MajorHistoryStore.clear(account)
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
