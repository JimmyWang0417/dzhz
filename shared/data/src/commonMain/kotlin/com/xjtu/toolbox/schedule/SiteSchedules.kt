// l10n-ignore-file
package com.xjtu.toolbox.schedule

import kotlinx.io.IOException
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.attendance.KqPortal
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.AccountSwitchedException

/** 智慧教室平台没有自己的入口，不在 [LoginType] 里。 */
internal const val CLASSROOM_SITE = "js"

/** 教务以外的两个来源，各自先用 [open] 登好站点。 */
internal class SiteSchedules(
    private val open: suspend (siteKey: String, userInitiated: Boolean) -> SiteChannel,
) : AlternateSchedules {
    // 先登考勤站点：门户会话要靠它刚建立的统一认证登录态免密换来，校外还要它的 WebVPN 网关会话
    override suspend fun attendance(userInitiated: Boolean): List<PortalTerm> =
        KqPortal.currentSemester(site(LoginType.ATTENDANCE.siteKey(), "考勤系统", userInitiated))

    override suspend fun classroom(term: String, userInitiated: Boolean): List<CourseItem> =
        JsScheduleApi(site(CLASSROOM_SITE, "智慧教室平台", userInitiated)).getSchedule(term)

    /**
     * 取消和切换账号必须原样抛：前者当成「站点不可用」会在重组频繁时反复触发登录，把站点打进失败冷却；
     * 后者会被当成「连不上」，拿新账号的会话去退回教务。
     */
    private suspend fun site(key: String, name: String, userInitiated: Boolean): SiteChannel = try {
        open(key, userInitiated)
    } catch (e: CancellationException) {
        throw e
    } catch (e: AccountSwitchedException) {
        throw e
    } catch (e: Exception) {
        Log.d("ScheduleSource", "ensureSite($key) 不可用：${e::class.simpleName} ${e.message}")
        throw IOException("${name}登录不上", e)
    }
}
