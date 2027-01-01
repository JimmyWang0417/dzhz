package com.xjtu.toolbox.desktop.notify

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.SilentReAuth
import com.xjtu.toolbox.bus.BusApi
import com.xjtu.toolbox.bus.BusTrips
import com.xjtu.toolbox.desktop.DesktopAuth
import com.xjtu.toolbox.desktop.yellowPageClient
import com.xjtu.toolbox.inbox.SelfTodoHooks
import com.xjtu.toolbox.notification.ReminderChecks
import com.xjtu.toolbox.notification.ReminderScheduler
import com.xjtu.toolbox.notification.ReminderScheduler.Companion.HOUR_MS
import com.xjtu.toolbox.notification.ReminderState
import com.xjtu.toolbox.notification.SelfTodoReminderRules
import com.xjtu.toolbox.platform.StoreWriteGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/**
 * 桌面端的后台提醒排程：把 `:app` 里交给 WorkManager 的那几轮检查，换成进程内的计时器
 * （[ReminderScheduler]，同一份周期与退避）。
 *
 * 只有持有数据根写锁的实例才跑（[StoreWriteGate]）：只读实例去查会话会写出第二个进程的会话文件，
 * 那正是单实例锁要防的事。没登录、没开对应开关时每一轮都直接跳过，计时照走。
 *
 * 代价说清楚：应用关掉就没有提醒了（桌面没有常驻服务）；通知能不能弹出去由 [DesktopToasts] 决定，
 * 弹不出去时共享层会退回收纳 / 「待提醒」计数，不假装提醒过。
 */
internal class DesktopReminderService(
    private val auth: DesktopAuth,
    private val scope: CoroutineScope,
    private val notifier: com.xjtu.toolbox.notify.DesktopNotifier = DesktopToasts.chain,
) {
    /** 与设置页共用一份状态（`reminder_watch`）：开关、去重游标都从这里读写。 */
    private val reminderState = ReminderState()
    private val checks = ReminderChecks(DesktopReminderHost(auth, notifier), reminderState)

    init {
        // 改了截止 / 删了待办：清掉「已提醒」记录，改期后的待办才能按新时间再提醒一次
        // （Android 在 `XjtuApp` 里接同一个钩子）
        SelfTodoHooks.onChanged = { _, before, after ->
            SelfTodoReminderRules.forgetStale(reminderState, before, after)
        }
    }

    private val scheduler = ReminderScheduler(
        // 取数途中会话失效也静默重登，和取站点时一样不弹验证码
        scope = scope + SilentReAuth(),
        canRun = { auth.loggedIn && StoreWriteGate.allowsWrites },
    )

    /** 开始计时（重复调用会先停掉旧的）。 */
    fun start() = scheduler.start(tasks())

    fun stop() = scheduler.stop()

    /**
     * 各类提醒各一条协程。周期与 `:app` 的 Worker 一致（都是 4 小时，成绩 6 小时）；
     * 自建待办要精确到分钟，所以单独一条短周期。
     */
    internal fun tasks(): List<ReminderScheduler.Task> = listOf(
        ReminderScheduler.Task("schedule", 4 * HOUR_MS, run = { checks.schedule() }),
        ReminderScheduler.Task("lms", 4 * HOUR_MS, run = { checks.lms() }),
        ReminderScheduler.Task("grade", 6 * HOUR_MS, run = { checks.grade() }),
        ReminderScheduler.Task("campus_card", 4 * HOUR_MS, run = { checks.campusCard() }),
        ReminderScheduler.Task("community", 4 * HOUR_MS, run = { checks.community() }),
        ReminderScheduler.Task(
            "notice",
            4 * HOUR_MS,
            // 通知站是阻塞调用，别占着计时器的调度线程
            run = { withContext(Dispatchers.IO) { checks.notice() } },
        ),
        // 每周重复的校车每天核对一次时刻表；周期短些，当天没查成的早点再查
        ReminderScheduler.Task("bus", 4 * HOUR_MS, run = {
            AccountContext.activeAccountId?.let { account -> withContext(Dispatchers.IO) { BusTrips.checkNearDays(account, BusApi(yellowPageClient)) } }
        }),
        ReminderScheduler.Task(
            "todo",
            TO_DO_INTERVAL_MS,
            firstDelayMs = TO_DO_FIRST_MS,
            run = { withContext(Dispatchers.IO) { checks.selfTodos(System.currentTimeMillis()) } },
        ),
    )

    private companion object {
        const val TO_DO_INTERVAL_MS = 60_000L
        const val TO_DO_FIRST_MS = 30_000L
    }
}
