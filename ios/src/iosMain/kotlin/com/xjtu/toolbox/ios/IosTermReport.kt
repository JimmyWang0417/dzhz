package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.attendanceApi
import com.xjtu.toolbox.campus.campusCard
import com.xjtu.toolbox.campus.fetchSchedule
import com.xjtu.toolbox.campus.fitnessScores
import com.xjtu.toolbox.campus.iosAccountSuffix
import com.xjtu.toolbox.campus.scores
import com.xjtu.toolbox.campus.timetable
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.jwapp.withPreciseScores
import com.xjtu.toolbox.platform.keyValueStoreRootPath
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ensureScheduleCache
import com.xjtu.toolbox.schedule.readAs
import com.xjtu.toolbox.schedule.writeAs
import com.xjtu.toolbox.termreport.ReportFiles
import com.xjtu.toolbox.termreport.StudentYears
import com.xjtu.toolbox.termreport.TermMajorRecord
import com.xjtu.toolbox.termreport.TermReportEnv
import com.xjtu.toolbox.termreport.TermReportScreen
import com.xjtu.toolbox.util.CampusTimeZone
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import platform.Foundation.NSDate
import platform.Foundation.NSFileCreationDate
import platform.Foundation.NSFileManager
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 学期手账、年度手账。演示账号由跳转那一步拦下。 */
@Composable
internal fun IosTermReportPage(context: IosPageContext) {
    val host = remember(context.workspace) { IosReportHost(IosTermReportEnv(context.workspace)) }
    TermReportScreen(host = host, onBack = context.back, onNavigate = context.open)
}

/** 生成过的手账放在 Application Support 里：系统不会清，也不出现在「文件」App 中。 */
private fun reportsPath(accountId: String?): String = "${keyValueStoreRootPath()}/term_reports${iosAccountSuffix(accountId)}"

internal fun deleteIosReports(accountId: String) {
    val path = reportsPath(accountId)
    val files = NSFileManager.defaultManager
    check(!files.fileExistsAtPath(path) || files.removeItemAtPath(path, null)) { IosStrings.current.termReportDeleteFailed }
}

private class IosReportFiles(private val path: String) : ReportFiles {
    private val files get() = NSFileManager.defaultManager

    override fun read(name: String): String? = files.contentsAtPath("$path/$name")?.toByteArray()?.decodeToString()

    override fun write(name: String, text: String) {
        files.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        check(text.encodeToByteArray().toNSData().writeToFile("$path/$name", atomically = true)) { IosStrings.current.termReportSaveFailed }
    }

    override fun delete(name: String) {
        files.removeItemAtPath("$path/$name", null)
    }

    override fun names(): List<String> = files.contentsOfDirectoryAtPath(path, null).orEmpty().filterIsInstance<String>()

    override fun folder(name: String): ReportFiles = IosReportFiles("$path/$name")
}

private const val FITNESS_KEY = "term_report_fitness"

/** 手账要的数据。联网的几项都静默：密码被拒过、在冷却期、要短信验证时返回 null，那一项就跳过。 */
private class IosTermReportEnv(private val workspace: IosWorkspace) : TermReportEnv {
    private val session: IosCampusSession? get() = workspace.session

    private fun owns(account: String?) = account == null || account == workspace.accountId

    override fun cache(account: String?): ScheduleCacheStore =
        if (account == null || owns(account)) workspace.cache else iosAccountCache(account)

    override fun reports(account: String?): ReportFiles = IosReportFiles(reportsPath(account))

    override suspend fun customCourseCount(account: String?, termCode: String): Int =
        iosCustomCourses.getByTerm(account.orEmpty(), termCode).size

    override fun fitness(account: String?): HomeStat? = cache(account).readAs<HomeStat>(FITNESS_KEY, Long.MAX_VALUE)

    override fun saveFitness(stat: HomeStat, account: String?) = cache(account).writeAs(FITNESS_KEY, stat)

    /** 数据目录是第一次装上时建的，更新不会重建。 */
    override fun installDate(): LocalDate? {
        val created = NSFileManager.defaultManager.attributesOfItemAtPath(iosDocumentsPath, null)?.get(NSFileCreationDate) as? NSDate
        return created?.let { Instant.fromEpochSeconds(it.timeIntervalSince1970.toLong()).toLocalDateTime(CampusTimeZone).date }
    }

    override fun majorHistory(account: String?): List<TermMajorRecord> = emptyList()

    override suspend fun cardSnapshot(account: String?): CampusCardSnapshot? = IosCardCache(workspace).load(account)

    private suspend fun opened(type: LoginType): IosCampusSession? {
        val current = session?.takeIf { it.isCurrent() && it.canRefreshSilently() } ?: return null
        return try {
            current.loginSilently(type)
            current
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun jwxt(): JwxtScheduleSource? = opened(LoginType.JWXT)?.timetable(interactive = false)

    override suspend fun cacheSchedule(
        jwxt: JwxtScheduleSource,
        cache: ScheduleCacheStore,
        termCode: String,
        isCurrent: () -> Boolean,
    ) {
        val current = session ?: return
        ensureScheduleCache(
            cache, jwxt, termCode, studentId = null, isCurrent,
            fetchCourses = { current.fetchSchedule(jwxt, it, userInitiated = false).courses },
            holidays = { workspace.schedule.holidays.peekCached(cache) },
        )
    }

    override suspend fun attendance(): AttendanceApi? = opened(LoginType.ATTENDANCE)?.attendanceApi()

    override suspend fun scores(): List<TermScore>? {
        val scores = opened(LoginType.JWAPP)?.scores(interactive = false) ?: return null
        val precise = try {
            scores.supplement.preciseScores()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        return scores.source.getGrade().withPreciseScores(precise)
    }

    override suspend fun campusCard(): CampusCardSource? =
        opened(LoginType.CAMPUS_CARD)?.campusCard(IosCardCache(workspace), interactive = false)

    override suspend fun fitnessSource(): FitnessSource? = opened(LoginType.FITNESS)?.fitnessScores(interactive = false)

    private fun profile(account: String?): HelloProfile? = if (owns(account)) session?.cachedProfile() else null

    override fun studentYears(account: String?): StudentYears? =
        profile(account)?.takeIf { it.grade in 1990..2100 && it.schoolingLen > 0 }?.let { StudentYears(it.grade, it.schoolingLen) }

    override fun birthday(account: String?): LocalDate? =
        profile(account)?.birthdate?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    override suspend fun refreshStudentYears(account: String?): StudentYears? {
        if (!owns(account)) return null
        session?.takeIf { it.canRefreshSilently() }?.refreshIdentity()
        return studentYears(account)
    }
}
