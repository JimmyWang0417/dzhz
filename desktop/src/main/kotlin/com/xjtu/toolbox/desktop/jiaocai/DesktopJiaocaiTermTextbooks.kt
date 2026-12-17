package com.xjtu.toolbox.desktop.jiaocai

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.desktop.DesktopAuth
import com.xjtu.toolbox.desktop.DesktopHomeSignals
import com.xjtu.toolbox.desktop.desktopAccountCache
import com.xjtu.toolbox.jiaocai.JiaocaiTermTextbook
import com.xjtu.toolbox.jiaocai.JiaocaiTermTextbooks
import com.xjtu.toolbox.jiaocai.currentTermTextbooks
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleSourceRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * `:shared:model` 的 [JiaocaiTermTextbooks] 在桌面上的填法：读课表族缓存里的本学期教材（与手机同一份映射）；
 * 缓存里还没有（没进过日程页）就用教务补一次，补不上按空表处理。
 */
internal class DesktopJiaocaiTermTextbooks(private val auth: DesktopAuth) : JiaocaiTermTextbooks {

    override suspend fun currentTerm(): List<JiaocaiTermTextbook> = withContext(Dispatchers.IO) {
        val accountId = AccountContext.activeAccountId
        val cache = desktopAccountCache(accountId)
        val term = ScheduleCache.readCurrentTerm(cache)
        if (term == null || ScheduleCache.readTextbooks(cache, term, Long.MAX_VALUE) == null) {
            try {
                val site = auth.sessionManager.ensureSite(DesktopAuth.JWXT_SITE_KEY, silent = true)
                ScheduleSourceRouter.ensureCached(
                    cache, JwxtScheduleApi(site), auth.sessionManager, studentId = accountId,
                    // 补课表期间切了账号：这份结果（可能已经用新账号会话取的）不写进旧账号缓存
                    isCurrent = { AccountContext.activeAccountId == accountId },
                )
                DesktopHomeSignals.onScheduleSynced()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 教务连不上：按缓存里现有的给
            }
        }
        cache.currentTermTextbooks()
    }
}
