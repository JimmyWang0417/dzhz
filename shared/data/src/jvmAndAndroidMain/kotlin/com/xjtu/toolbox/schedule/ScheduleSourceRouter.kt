package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.attendance.KqPortal
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import kotlinx.coroutines.CancellationException

private const val TAG = "ScheduleSource"

/**
 * 按用户选的来源取整学期课表。
 *
 * 两条硬规则：
 * 1. **历史学期永远走教务**。非教务源不一定认得别的学期，查了要么报错，
 *    要么把当前学期的课当成那个学期的返回——后者比报错更糟。这里不靠外部判断"是不是
 *    当前学期"，而是问来源自己当前学期是哪个，对不上就换教务。
 * 2. **非教务源取不到就退回教务**。用户看不到课表是最坏的结果，比看到一份来自
 *    次选来源的课表糟得多；换源本身也不该成为看不到课表的新理由。
 *    例外：这个源以前拿到过课表、这次只是连不上，就报错让调用方留着上次的。
 */
object ScheduleSourceRouter {

    suspend fun getSchedule(
        jwxt: JwxtScheduleSource,
        termCode: String,
        manager: SessionManager?,
        userInitiated: Boolean = false,
        /** 落盘副作用的账号门禁：后台补课表期间切了账号时，来源与调课记录不写进新账号。 */
        isCurrent: () -> Boolean = { true },
    ): List<CourseItem> = fetch(jwxt, termCode, manager, userInitiated, isCurrent).courses

    internal suspend fun fetch(
        jwxt: JwxtScheduleSource, term: String, manager: SessionManager?, userInitiated: Boolean,
        isCurrent: () -> Boolean = { true },
    ) = MobileScheduleRouter.fetch(jwxt, term, manager?.let { sessions ->
        object : AlternateSchedules {
            override suspend fun attendance(userInitiated: Boolean): List<PortalTerm> {
                val site = sessions.siteOrNull(LoginType.ATTENDANCE.siteKey(), userInitiated)
                    ?: throw java.io.IOException("考勤系统登录不上")
                return KqPortal.currentSemester(site).map { PortalTerm(it.termCode, it.rows) }
            }

            override suspend fun classroom(term: String, userInitiated: Boolean): List<CourseItem> {
                val site = sessions.siteOrNull(com.xjtu.toolbox.auth.JsSession.SITE_KEY, userInitiated)
                    ?: throw java.io.IOException("智慧教室平台登录不上")
                return JsScheduleApi(site).getSchedule(term)
            }
        }
    }, userInitiated, isCurrent)

    /**
     * [term]（默认本学期）的课表、开学日期、考试表、教材缺哪样补哪样。装新包会清掉缓存，
     * 首页、屁岱、匹配交友不能等用户进日程页才有。教材要学号，[studentId] 为空就不补。
     *
     * [isCurrent] 在每次落盘前问一遍：后台补课表期间切了账号时，调用方传
     * `{ AccountContext.activeAccountId == 发起时的账号 }`，这份（可能已经用新账号会话取到的）
     * 结果就不会写进旧账号的缓存。
     */
    suspend fun ensureCached(
        cache: ScheduleCacheStore,
        api: JwxtScheduleSource,
        manager: SessionManager?,
        term: String? = null,
        studentId: String? = null,
        isCurrent: () -> Boolean = { true },
    ) {
        ensureScheduleCache(
            cache, api, term, studentId, isCurrent,
            fetchCourses = { code -> getSchedule(api, code, manager, isCurrent = isCurrent) },
            holidays = { HolidayApi.peekCached(cache) },
        )
    }

    fun servedSource(): ScheduleSource = MobileScheduleRouter.servedSource()

    fun changeEvents(termCode: String): List<ScheduleChangeEvent> = MobileScheduleRouter.changeEvents(termCode)

    /**
     * 取一个已登录的站点，拿不到返回 null。取消必须原样抛，不能当成"站点不可用"——
     * 吞掉取消会在重组频繁时反复触发登录，把站点打进失败冷却。
     */
    private suspend fun SessionManager.siteOrNull(siteKey: String, userInitiated: Boolean) = try {
        ensureSite(siteKey, userInitiated = userInitiated, silent = true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: com.xjtu.toolbox.auth.AccountSwitchedException) {
        throw e
    } catch (e: Exception) {
        Log.d(TAG, "ensureSite($siteKey) 不可用：${e.javaClass.simpleName} ${e.message}")
        null
    }
}
