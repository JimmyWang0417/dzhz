package com.xjtu.toolbox.termreport

import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.appCampusCardStore
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.hello.MajorHistory
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.HomeStats
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.HeadlessSessions
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import java.io.File
import kotlin.time.Instant

/** 学期总结在 Android 上的落点：DataCache、Room、后台会话与首页那份体测摘要。 */
class AndroidTermReportEnv(context: Context) : SiteTermReportEnv() {

    private val context = context.applicationContext

    override fun cache(account: String?): ScheduleCacheStore = DataCache(context, account)

    // filesDir：cacheDir 换包会清空，总结不能丢
    override fun reportsDir(account: String?): File = File(context.filesDir, "term_reports${AccountContext.suffixFor(account)}")

    override suspend fun customCourseCount(account: String?, termCode: String): Int =
        AppDatabase.getInstance(context).customCourseDao().countByTerm(account.orEmpty(), termCode)

    override fun fitness(account: String?): HomeStat? = HomeStats.pushed(context, AppRoute.Fitness, account)

    override fun saveFitness(stat: HomeStat, account: String?) {
        HomeStats.push(context, AppRoute.Fitness, stat.value, stat.detail, account, stat.lines)
        HomeStats.markFetched(context, AppRoute.Fitness, account)
    }

    override fun installDate(): LocalDate? = installDate(context)

    override fun birthday(account: String?): LocalDate? =
        com.xjtu.toolbox.hello.HelloProfileStore.cached(context, account)?.birthdate?.take(10)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    override fun majorHistory(account: String?): List<TermMajorRecord> =
        MajorHistory.read(account).map { TermMajorRecord(it.at, it.profession, it.department) }

    override suspend fun cardSnapshot(account: String?): CampusCardSnapshot? = appCampusCardStore(context).load(account)

    override suspend fun site(type: LoginType): SiteSession? {
        // Report generation is user-initiated. Use the same foreground fitness session as the sports page.
        if (type == LoginType.FITNESS) {
            val manager = SessionManager.active ?: return null
            if (manager.credentials == null) return null
            return manager.ensureSite(type, userInitiated = true)
        }
        return HeadlessSessions.site(type)
    }

    override suspend fun manager(): SessionManager? = HeadlessSessions.manager()

    /**
     * 先看智慧社区档案（登录时抓、首页后台每 12 小时静默刷新，没打开过档案页也有），
     * 再看个人档案页存下的学工系统公开字段（「2023级」「4年」）。
     */
    override fun studentYears(account: String?): StudentYears? {
        com.xjtu.toolbox.hello.HelloProfileStore.cached(context, account)
            ?.takeIf { it.grade in 1990..2100 && it.schoolingLen > 0 }
            ?.let { return StudentYears(it.grade, it.schoolingLen) }
        val fields = account?.let { com.xjtu.toolbox.profile.StudentInfoSource.cachedPublic(context, it) }
            ?.parts?.flatMap { p -> p.rows.flatten() }.orEmpty()
        fun num(caption: String) = fields.firstOrNull { caption in it.caption }?.value
            ?.let { Regex("""\d+""").find(it)?.value?.toIntOrNull() }
        val grade = num("年级")?.takeIf { it in 1990..2100 } ?: return null // l10n-ignore
        val len = num("学制")?.takeIf { it in 1..10 } ?: return null // l10n-ignore
        return StudentYears(grade, len)
    }

    override suspend fun refreshStudentYears(account: String?): StudentYears? {
        val accounts = com.xjtu.toolbox.auth.ProcessLoginState.get(context).accountManager
        val activation = accounts.captureActivation()?.takeIf { it.accountId == account } ?: return null
        com.xjtu.toolbox.hello.HelloProfileStore.ensure(context, accounts, silent = true, expected = activation)
        return studentYears(account)
    }
}

/** 本机第一次装上的日期。 */
fun installDate(context: Context): LocalDate? = runCatching {
    val t = context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
    Instant.fromEpochMilliseconds(t).toLocalDateTime(CampusTimeZone).date
}.getOrNull()
