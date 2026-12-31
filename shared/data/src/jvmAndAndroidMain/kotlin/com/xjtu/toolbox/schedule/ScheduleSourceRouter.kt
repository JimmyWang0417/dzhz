// l10n-ignore-file
package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.KqPortal
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.JsSession
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CancellationException
import java.io.IOException

private const val TAG = "ScheduleSource"

/**
 * 安卓、桌面和网页服务端取课表的入口：把 [SessionManager] 里的站点会话接到公共层的 [MobileScheduleRouter] 上。
 * 选哪个来源、什么时候退回教务、记录归哪个账号，都在那边。
 */
object ScheduleSourceRouter {

    suspend fun getSchedule(
        jwxt: JwxtScheduleSource,
        termCode: String,
        manager: SessionManager?,
        userInitiated: Boolean = false,
        /** 落盘副作用的账号门禁：后台补课表期间切了账号时，来源与调课记录不写进新账号。 */
        isCurrent: () -> Boolean = { true },
    ): ServedSchedule = MobileScheduleRouter.fetch(jwxt, termCode, manager?.let(::siteSchedules), userInitiated, isCurrent)

    /** 课表、开学日期、考试表、教材缺哪样补哪样，规则见 [ensureScheduleCache]。教材要学号，[studentId] 为空就不补。 */
    suspend fun ensureCached(
        cache: ScheduleCacheStore,
        api: JwxtScheduleSource,
        manager: SessionManager?,
        term: String? = null,
        studentId: String? = null,
        isCurrent: () -> Boolean = { true },
    ) = ensureScheduleCache(
        cache, api, term, studentId, isCurrent,
        fetchCourses = { getSchedule(api, it, manager, isCurrent = isCurrent).courses },
        holidays = { HolidayApi.peekCached(cache) },
    )

    fun changeEvents(termCode: String): List<ScheduleChangeEvent> = MobileScheduleRouter.changeEvents(termCode)
}

private fun siteSchedules(manager: SessionManager) = SiteSchedules { key, userInitiated ->
    manager.ensureSite(key, userInitiated = userInitiated, silent = true)
}

/** 教务以外的两个来源，各自先用 [open] 登好站点。 */
internal class SiteSchedules(
    private val open: suspend (siteKey: String, userInitiated: Boolean) -> SiteSession,
) : AlternateSchedules {
    // 先登考勤站点：门户会话要靠它刚建立的统一认证登录态免密换来，校外还要它的 WebVPN 网关会话
    override suspend fun attendance(userInitiated: Boolean): List<PortalTerm> =
        KqPortal.currentSemester(site(LoginType.ATTENDANCE.siteKey(), "考勤系统", userInitiated))

    override suspend fun classroom(term: String, userInitiated: Boolean): List<CourseItem> =
        JsScheduleApi(site(JsSession.SITE_KEY, "智慧教室平台", userInitiated)).getSchedule(term)

    /**
     * 取消和切换账号必须原样抛：前者当成「站点不可用」会在重组频繁时反复触发登录，把站点打进失败冷却；
     * 后者会被当成「连不上」，拿新账号的会话去退回教务。
     */
    private suspend fun site(key: String, name: String, userInitiated: Boolean): SiteSession = try {
        open(key, userInitiated)
    } catch (e: CancellationException) {
        throw e
    } catch (e: AccountSwitchedException) {
        throw e
    } catch (e: Exception) {
        Log.d(TAG, "ensureSite($key) 不可用：${e::class.simpleName} ${e.message}")
        throw IOException("${name}登录不上", e)
    }
}
