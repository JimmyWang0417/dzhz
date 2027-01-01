package com.xjtu.toolbox.notification

import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.home.HomeSignals
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.widget.SmartWidgetUpdater

/** Worker 接进共享提醒检查的口：会话走 [HeadlessSessions]，送达走 [ReminderNotifier]。 */
internal class AndroidReminderHost(private val context: Context) : ReminderHost {
    private val generation = DemoOptions.generation

    override fun isCurrent(): Boolean = generation == DemoOptions.generation && !DemoOptions.isActive()

    override fun publishIfCurrent(publish: () -> Unit) = DemoOptions.publishIfCurrent(generation) {
        if (isCurrent()) publish()
    }

    // 后台冷进程里 AccountContext 还没恢复（为空），要等第一次取会话（HeadlessSessions）才补上：
    // 按账号表里的当前账号算，取会话前后读到的是同一个，不会被当成「中途换了号」整轮放弃，
    // 写收纳也不会落进无主的那份
    override val account: String?
        get() = AccountContext.activeAccountId
            ?: runCatching { com.xjtu.toolbox.account.AccountStore().activeAccountId() }.getOrNull()

    override val supportsYearReport: Boolean = true

    override suspend fun site(type: LoginType): SiteSession? = if (isCurrent()) HeadlessSessions.site(type)?.takeIf { isCurrent() } else null

    override suspend fun manager(): SessionManager? = if (isCurrent()) HeadlessSessions.manager()?.takeIf { isCurrent() } else null

    override val cache: ScheduleCacheStore by lazy { DataCache(context) }

    override fun deliver(message: ReminderMessage): Boolean = when (message.tag) {
        ReminderMessage.SCHEDULE -> ReminderNotifier.postScheduleChange(context, message) { account }
        ReminderMessage.EXAM_CHANGE -> ReminderNotifier.notifyExamChange(context, message.lines)
        ReminderMessage.LMS -> ReminderNotifier.notifyLmsDeadlines(context, message.lines)
        ReminderMessage.LMS_MESSAGE -> ReminderNotifier.notifyLmsMessages(
            context, message.key, message.title, message.lines, message.route, message.recipient,
        )
        ReminderMessage.GRADE -> ReminderNotifier.notifyNewGrades(context, message.text)
        ReminderMessage.CAMPUS_CARD -> ReminderNotifier.notifyCampusCardLow(context, message.title, message.text)
        ReminderMessage.TODO -> ReminderNotifier.notifyTodo(context, message.key.removePrefix("self_todo:"), message.title, message.text)
        ReminderMessage.TERM_REPORT -> ReminderNotifier.notifyTermReport(context, message.title, message.text)
        ReminderMessage.YEAR_REPORT -> ReminderNotifier.notifyTermReport(context, message.title, message.text, year = true)
        else -> false
    }

    // 「课表有变」那一档桌面卡片读的就是 pending，得立刻重画；已开自动同步时顺带更新系统日历
    override fun scheduleChanged() {
        SmartWidgetUpdater.requestUpdate(context)
        com.xjtu.toolbox.calendar.AndroidAutoCalendarSync.requestSync(context)
    }

    override fun examsChanged() = HomeSignals.bumpStatsVersion()

    override fun planExams(account: String?, term: String, exams: List<ExamItem>, confirmed: Boolean): Boolean {
        if (!account.isNullOrBlank()) {
            ExamReminders(account).observe(term, exams, confirmed, System.currentTimeMillis())
            TimedReminderAlarms.requestSync(context)
        }
        return true
    }
}
