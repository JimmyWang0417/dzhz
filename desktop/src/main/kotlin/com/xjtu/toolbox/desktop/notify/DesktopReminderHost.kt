package com.xjtu.toolbox.desktop.notify

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.desktop.DesktopAuth
import com.xjtu.toolbox.desktop.DesktopHomeSignals
import com.xjtu.toolbox.desktop.desktopAccountCache
import com.xjtu.toolbox.notification.ReminderHost
import com.xjtu.toolbox.notification.ReminderMessage
import com.xjtu.toolbox.notify.DesktopNotifier
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.schedule.ScheduleCacheStore

/**
 * 桌面接进共享提醒检查的口（与 `:app` 的 `AndroidReminderHost` 同一份接口）。
 *
 * 会话取数走**静默**登录：没有被用户主动要求的后台检查不该让他掏出手机看短信验证码
 * （`silent = true` 撞上 MFA 直接抛，这里吞掉当这一轮跳过）。送达走 [DesktopToasts] 的通道链，
 * 发不出去就返回 `false`，由共享层决定是不是退回收纳 / 记「待提醒」。
 */
internal class DesktopReminderHost(
    private val auth: DesktopAuth,
    private val notifier: DesktopNotifier = DesktopToasts.chain,
) : ReminderHost {

    override val account: String? get() = AccountContext.activeAccountId

    // 桌面的手账页（DesktopTermReportScreen）只有学期手账
    override val supportsYearReport: Boolean = false

    override suspend fun site(type: LoginType): SiteSession? = runCatching {
        auth.sessionManager.ensureSite(type.siteKey(), silent = true)
    }.onFailure { Log.i(TAG, "${type.label} 本轮跳过：${it.javaClass.simpleName} ${it.message}") }.getOrNull() // l10n-ignore

    override suspend fun manager(): SessionManager = auth.sessionManager

    /** 课表族缓存：与日程页、首页读的是同一份（`schedule_cache<账号后缀>`）。 */
    override val cache: ScheduleCacheStore
        get() = desktopAccountCache(AccountContext.activeAccountId)

    override fun deliver(message: ReminderMessage): Boolean =
        runCatching { notifier.notify(message.toDesktopNotice()) }.getOrDefault(false)

    /** 课表 / 考试表落盘后：首页重读缓存（桌面没有小组件）。 */
    override fun scheduleChanged() = DesktopHomeSignals.onScheduleSynced()

    override fun examsChanged() = DesktopHomeSignals.onScheduleSynced()

    private companion object {
        const val TAG = "DesktopReminder"
    }
}
