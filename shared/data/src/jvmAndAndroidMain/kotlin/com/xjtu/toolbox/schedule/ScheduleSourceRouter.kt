// l10n-ignore-file
package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite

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
