package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.home.HomeStat
import java.io.File
import kotlinx.coroutines.Dispatchers

/** JVM 宿主在共享统计接口之外提供原有补齐会话和文件目录。 */
interface TermReportEnv : ReportAnalysisEnv {
    override val reportAccountId get() = AccountContext.activeAccountId
    override val reportAccountType get() = AccountContext.activeAccountType
    override val reportDispatcher get() = Dispatchers.IO

    override fun rememberedReportTerms() = reportCalendar.rememberedTerms()
    override suspend fun reportTerms(history: Boolean) = if (history) knownTermsWithHistory() else knownTerms()
    override suspend fun projectStory(refresh: Boolean) = loadProjectStory(refresh)
    override fun termMeta(account: String?, code: String) = TermReportStore.meta(this, account, code)

    /** 存放生成过的总结（HTML）的目录。 */
    fun reportsDir(account: String?): File

    fun saveFitness(stat: HomeStat, account: String?)

    /** 后台可用的站点会话：没登录或需要验证时为 null，补齐就跳过这一项。 */
    suspend fun site(type: LoginType): SiteSession?

    suspend fun manager(): SessionManager?
}
