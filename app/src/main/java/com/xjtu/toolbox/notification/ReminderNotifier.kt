package com.xjtu.toolbox.notification

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.RequestCodes
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 三类后台提醒的系统通知。
 *
 * 图书馆走 [AppNotificationChannels.CHANNEL_REMINDER]：截止时间是硬的，过点就丢座位。
 * 课表变更、考试、作业、新成绩走 [AppNotificationChannels.CHANNEL_APP]：要紧但不按分钟算。
 *
 * 权限判断复用 [NoticeNotifier.canPost]，没授权就不发——不绕过用户的开关。
 */
internal object ReminderNotifier {
    private val options = com.xjtu.toolbox.dev.DemoOptions
    private const val TAG_PERSONAL = "personal_reminder"
    private const val EXTRA_OWNER = "xjtu.owner"

    /** 考试通知说的是哪天的考试。 */
    private const val EXTRA_EXAM_DATE = "xjtu.exam_date"

    /** 演示模式的「通知剧本」（开发者选项）：只在演示期间发，退出演示即撤，和真实个人通知分开打标。 */
    private const val TAG_DEMO = "demo_script"

    private const val ID_LIBRARY = 3201
    private const val ID_SCHEDULE = 3202
    /** 旧版所有考试共用的一条；现在一天一条，见 [notifyExam]，这里只用来收掉旧的。 */
    private const val ID_EXAM = 3203
    private const val ID_LMS = 3204
    private const val ID_EXAM_CHANGE = 3205
    private const val ID_GRADE = 3206
    private const val ID_CAMPUS_CARD = 3207
    private const val ID_TERM_REPORT = 3208
    /** 年度总结单独一个 id：12 月 26 日可能和学期总结同一轮发，别互相顶掉。 */
    private const val ID_YEAR_REPORT = 3209
    private const val ID_STUDY_SEAT = 3210
    private const val ID_SWIPE = 3211
    /** 学堂消息按组各占一个 id：3300 起，顺序同 [com.xjtu.toolbox.lms.LmsNotificationGroups.ALL]。 */
    private const val ID_LMS_MESSAGE_BASE = 3300

    fun canPost(context: Context): Boolean = NoticeNotifier.canPost(context)

    /** @param status 替换正文，回显按钮签到的进度或结果。
     *  @param withAction 是否带「签到」按钮（#204）。 */
    fun notifyLibrary(
        context: Context,
        /** 这条通知属于哪个账号：由发布方传入（任务发起时的账号），不在发布时现读，切号竞态下也不会记错。 */
        owner: String,
        action: String,
        seat: String?,
        status: String? = null,
        withAction: Boolean = true,
        demoScript: Boolean = false,
    ): Boolean = post(
        context = context,
        id = ID_LIBRARY,
        requestCode = RequestCodes.REMINDER_LIBRARY,
        channel = AppNotificationChannels.CHANNEL_REMINDER,
        icon = R.drawable.ic_notification_seat,
        title = if (isLibrarySign(action)) AppStrings.current.notifLibSeatTitleSign(action) else AppStrings.current.notifLibSeatTitleOther(action),
        text = status ?: buildString {
            seat?.takeIf { it.isNotBlank() }?.let { append(AppStrings.current.notifLibSeatPrefix(it)) }
            append(if (action == "入馆签到") AppStrings.current.notifLibCheckinWarning else AppStrings.current.notifLibReturnWarning) // l10n-ignore
        },
        route = AppRoute.Library,
        // 离座、取消预约（来自桌面卡片）没办成时不给按钮：点通知进图书馆页再操作
        actions = if (withAction && isLibrarySign(action)) listOf(librarySignAction(context, owner, action, demoScript)) else emptyList(),
        demoScript = demoScript,
    ).also { posted ->
        // 记下这条通知属于谁：撤下时按它记录，切号后进演示不会把 A 的通知算到 B 头上
        if (posted && !demoScript) demoPrefs(context).edit().putString(KEY_LIBRARY_OWNER, owner).apply()
    }

    /** 撤掉图书馆提醒（#203）。 */
    fun cancelLibrary(context: Context) {
        NotificationManagerCompat.from(context).apply {
            cancel(TAG_PERSONAL, ID_LIBRARY)
            cancel(ID_LIBRARY)
        }
    }

    /** 「我坐这儿」：这间快有课了。时间点是硬的，和图书馆签到走同一个会响的渠道。 */
    fun notifyStudySeat(context: Context, title: String, text: String): Boolean = post(
        context = context,
        id = ID_STUDY_SEAT,
        requestCode = RequestCodes.REMINDER_STUDY_SEAT,
        channel = AppNotificationChannels.CHANNEL_REMINDER,
        icon = R.drawable.ic_notification_seat,
        title = title,
        text = text,
        route = AppRoute.EmptyRoom,
        // 换了教室再提醒是另一件事，要再响一次
        alertOnce = false,
    )

    /** 场馆快开始、校车快发车。一条提醒一个通知，同时到点也不互相顶掉；[owner] 已经不是当前账号就不发。 */
    fun notifyTimed(context: Context, owner: String, item: TimedReminder): Boolean {
        val bus = item.route == AppRoute.CampusBus.id
        return post(
            context = context,
            id = ("timed:${item.id}").hashCode(),
            requestCode = if (bus) RequestCodes.REMINDER_BUS else RequestCodes.REMINDER_VENUE,
            channel = AppNotificationChannels.CHANNEL_REMINDER,
            icon = R.drawable.ic_notification_app,
            title = item.title,
            text = item.text,
            route = if (bus) AppRoute.CampusBus else AppRoute.Venue,
            alertOnce = false,
            owner = owner,
        )
    }

    /** 收掉 [notifyTimed] 发的、不属于 [owner] 的那些（null = 都收）。 */
    fun cancelTimedExcept(context: Context, owner: String?) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager.activeNotifications.filter { shown ->
            shown.tag == TAG_PERSONAL && shown.notification.extras.getString(EXTRA_OWNER).let { it != null && it != owner }
        }.forEach { manager.cancel(it.tag, it.id) }
    }

    /** 下课前还没查到刷卡记录：要趁还没下课处理，走会响的渠道。 */
    fun notifySwipe(context: Context, title: String, text: String): Boolean = post(
        context = context,
        id = ID_SWIPE,
        requestCode = RequestCodes.REMINDER_SWIPE,
        channel = AppNotificationChannels.CHANNEL_REMINDER,
        icon = R.drawable.ic_notification_app,
        title = title,
        text = text,
        route = AppRoute.Attendance,
        // 每门课是一件事，都要响
        alertOnce = false,
    )

    /** 收掉「我坐这儿」的提醒，标题还是 [title] 的那条留着（null = 都收）。 */
    fun cancelStudySeatExcept(context: Context, title: String?) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager.activeNotifications.filter {
            it.tag == TAG_PERSONAL && it.id == ID_STUDY_SEAT &&
                it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() != title
        }.forEach { manager.cancel(it.tag, it.id) }
    }

    fun clearForDemo(context: Context) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val personal = manager.activeNotifications.filter {
            it.tag == TAG_PERSONAL || (it.tag == null && it.notification.channelId in
                setOf(AppNotificationChannels.CHANNEL_APP, AppNotificationChannels.CHANNEL_REMINDER) &&
                it.id != NoticeNotifier.NOTIFICATION_ID)
        }
        // 撤下的签到通知记下归属账号，退出演示时现查预约再决定补不补发
        if (personal.any { it.id == ID_LIBRARY }) {
            demoPrefs(context).getString(KEY_LIBRARY_OWNER, null)?.let {
                demoPrefs(context).edit().putString(KEY_LIBRARY_WITHDRAWN, it).apply()
            }
        }
        personal.forEach { manager.cancel(it.tag, it.id) }
    }

    /** 退出演示：同一账号且图书馆提醒仍开着，才排一次现查补发；预约已签 / 取消时现查后不发。 */
    fun restoreAfterDemo(context: Context) {
        clearDemoScript(context)
        val prefs = demoPrefs(context)
        val owner = prefs.getString(KEY_LIBRARY_WITHDRAWN, null) ?: return
        val applicable = owner == com.xjtu.toolbox.account.AccountStore().activeAccountId() &&
            ReminderStore.isEnabled(ReminderKind.LIBRARY)
        // 先排上恢复任务再删记录：排不上时记录留着，下次退出演示还能补
        if (applicable && runCatching { LibraryReminderScheduler.scheduleRestore(context, owner) }.isFailure) return
        prefs.edit().remove(KEY_LIBRARY_WITHDRAWN).apply()
    }

    private const val KEY_LIBRARY_WITHDRAWN = "library_withdrawn_account"
    private const val KEY_LIBRARY_OWNER = "library_owner_account"
    private fun demoPrefs(context: Context) = context.getSharedPreferences("reminder_demo", Context.MODE_PRIVATE)

    /** 只撤剧本里的签到通知，不碰真实提醒。 */
    fun cancelDemoLibrary(context: Context) = NotificationManagerCompat.from(context).cancel(TAG_DEMO, ID_LIBRARY)

    fun clearDemoScript(context: Context) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager.activeNotifications.filter { it.tag == TAG_DEMO }.forEach { manager.cancel(it.tag, it.id) }
    }

    private fun librarySignAction(context: Context, owner: String, action: String, demoScript: Boolean): NotificationCompat.Action {
        val intent = Intent(context, LibraryActionReceiver::class.java).apply {
            this.action = LibraryActionReceiver.INTENT_ACTION
            putExtra(LibraryReminderWorker.KEY_ACTION, action)
            putExtra(LibraryActionReceiver.KEY_ACCOUNT, owner)
            putExtra(LibraryActionReceiver.KEY_MODE, options.modeToken)
            putExtra(LibraryActionReceiver.KEY_DEMO, demoScript)
        }
        val pending = PendingIntent.getBroadcast(
            context,
            if (demoScript) RequestCodes.REMINDER_LIBRARY_DEMO_ACTION else RequestCodes.REMINDER_LIBRARY_ACTION,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val label = if (action == LibraryReminderWorker.ACTION_RETURN) AppStrings.current.notifLibBtnReturnSign else AppStrings.current.notifLibVerbCheckIn
        return NotificationCompat.Action.Builder(0, label, pending).build()
    }

    private val scheduleLock = Any()

    /** 与切号撤回共用锁，先核对发起本轮检查的账号，再投递课程明细。 */
    fun postScheduleChange(context: Context, message: ReminderMessage, active: () -> String?): Boolean =
        synchronized(scheduleLock) {
            if (message.recipient.isNullOrBlank() || message.recipient != active()) return@synchronized false
            notifyScheduleChange(context, message.text, lines = message.lines)
        }

    fun cancelScheduleChange(context: Context) = synchronized(scheduleLock) {
        NotificationManagerCompat.from(context).cancel(TAG_PERSONAL, ID_SCHEDULE)
    }

    fun notifyScheduleChange(
        context: Context, summary: String, demoScript: Boolean = false, lines: List<String> = emptyList(),
    ): Boolean = post(
        context = context,
        id = ID_SCHEDULE,
        requestCode = RequestCodes.REMINDER_SCHEDULE,
        channel = AppNotificationChannels.CHANNEL_APP,
        icon = R.drawable.ic_notification_app,
        title = AppStrings.current.notifScheduleChanged,
        text = summary,
        style = if (lines.isEmpty()) null else NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")),
        route = AppRoute.Schedule,
        extras = mapOf(com.xjtu.toolbox.schedule.ScheduleChangeFocus.EXTRA to summary.hashCode().toLong()),
        demoScript = demoScript,
    )

    /** 自建待办快截止。一条待办一个通知 id，同一条重复提醒时覆盖上一条而不是堆叠。 */
    fun notifyTodo(context: Context, todoId: String, title: String, detail: String): Boolean = post(
        context = context,
        id = ("self_todo:$todoId").hashCode(),
        requestCode = RequestCodes.REMINDER_TODO,
        channel = AppNotificationChannels.CHANNEL_APP,
        icon = R.drawable.ic_notification_app,
        title = title,
        text = detail,
        route = AppRoute.Inbox,
    )

    /** 屁岱的简报或定时任务结果。[key] 区分是哪一份，同一份覆盖不堆叠；[pushAt] 非空时点开定位到「推送记录」里那条（#194）。 */
    fun notifyPidai(context: Context, key: String, title: String, text: String, pushAt: Long? = null): Boolean = post(
        context = context,
        id = ("pidai:$key").hashCode(),
        // 与通知 id 一致：每份推送各带各的定位 extras，点旧通知不会跳到最新那条
        requestCode = ("pidai:$key").hashCode(),
        channel = AppNotificationChannels.CHANNEL_APP,
        icon = R.drawable.ic_notification_app,
        title = title,
        text = text,
        route = if (pushAt != null) AppRoute.Agent else AppRoute.Inbox,
        style = androidx.core.app.NotificationCompat.BigTextStyle().bigText(text),
        extras = pushAt?.let { mapOf(com.xjtu.toolbox.agent.AgentPushFocus.EXTRA_PUSH_AT to it) }.orEmpty(),
    )

    /** 有通知权限、考试所在的渠道也没被关。 */
    fun canPostExam(context: Context): Boolean = canPost(context) && channelShown(context, AppNotificationChannels.CHANNEL_APP)

    /** 考试提醒：同一天的考试只占一条，到开考由系统撤掉。每次到点都要响，前一条还在通知栏也响。 */
    fun notifyExam(context: Context, owner: String, notice: ExamReminderPlan.Notice): Boolean = postExam(context, owner, notice, alertOnce = false)

    /** 还在通知栏里的那条悄悄换成新的文字；用户已经划掉的不再放回去。 */
    fun updateExam(context: Context, owner: String, notice: ExamReminderPlan.Notice) {
        val shown = shownExams(context).firstOrNull { it.id == examId(notice) } ?: return
        val extras = shown.notification.extras
        fun shownText(key: String) = extras.getCharSequence(key)?.toString()
        if (shownText(android.app.Notification.EXTRA_TITLE) == notice.message.title &&
            shownText(android.app.Notification.EXTRA_TEXT) == examText(notice)) return
        postExam(context, owner, notice, alertOnce = true)
    }

    private fun postExam(context: Context, owner: String, notice: ExamReminderPlan.Notice, alertOnce: Boolean): Boolean = post(
        context = context,
        id = examId(notice),
        requestCode = RequestCodes.REMINDER_EXAM,
        channel = AppNotificationChannels.CHANNEL_APP,
        icon = R.drawable.ic_notification_app,
        title = notice.message.title,
        text = examText(notice),
        route = AppRoute.Schedule,
        alertOnce = alertOnce,
        owner = owner,
        until = notice.until,
        marks = mapOf(EXTRA_EXAM_DATE to notice.date.toString()),
    )

    /** 收掉不在 [notices] 里的考试通知：改期、取消、开考了，或者关了提醒。 */
    fun cancelExamsExcept(context: Context, notices: List<ExamReminderPlan.Notice>) {
        val kept = notices.map(::examId)
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        shownExams(context).filter { it.id !in kept }.forEach { manager.cancel(it.tag, it.id) }
    }

    private fun shownExams(context: Context) = context.getSystemService(android.app.NotificationManager::class.java).activeNotifications
        .filter { it.tag == TAG_PERSONAL && (it.id == ID_EXAM || it.notification.extras.getString(EXTRA_EXAM_DATE) != null) }

    private fun examId(notice: ExamReminderPlan.Notice): Int = ("exam:${notice.date}").hashCode()

    private fun examText(notice: ExamReminderPlan.Notice): String = notice.message.lines.ifEmpty { listOf(notice.message.text) }.joinToString("\n")

    /** 考试的时间、考场、座位被改了。和「快考试了」分开发，免得一条盖掉另一条。 */
    fun notifyExamChange(context: Context, changes: List<String>): Boolean {
        if (changes.isEmpty()) return false
        val inbox = NotificationCompat.InboxStyle()
        changes.take(5).forEach { inbox.addLine(it) }
        return post(
            context = context,
            id = ID_EXAM_CHANGE,
            requestCode = RequestCodes.REMINDER_EXAM_CHANGE,
            channel = AppNotificationChannels.CHANNEL_APP,
            icon = R.drawable.ic_notification_app,
            title = AppStrings.current.notifExamChanged,
            text = changes.first(),
            route = AppRoute.Schedule,
            style = inbox,
        )
    }

    fun notifyLmsDeadlines(context: Context, items: List<String>, demoScript: Boolean = false): Boolean {
        if (items.isEmpty()) return false
        val inbox = NotificationCompat.InboxStyle()
        items.take(5).forEach { inbox.addLine(it) }
        return post(
            context = context,
            id = ID_LMS,
            requestCode = RequestCodes.REMINDER_LMS,
            channel = AppNotificationChannels.CHANNEL_APP,
            icon = R.drawable.ic_notification_app,
            title = if (items.size == 1) AppStrings.current.notifHomeworkDueOne else AppStrings.current.notifHomeworkDueMany(items.size),
            text = items.first(),
            route = AppRoute.Lms(),
            style = inbox,
            demoScript = demoScript,
        )
    }

    /**
     * 学堂新消息的一组（[groupKey] 见 [com.xjtu.toolbox.lms.LmsNotificationGroups]）：每组一条通知、走各自的系统渠道，
     * 用户能在系统设置里单独关掉某一组。
     */
    fun notifyLmsMessages(
        context: Context, groupKey: String, title: String, items: List<String>, route: AppRoute, recipient: String?,
    ): Boolean {
        if (items.isEmpty() || recipient.isNullOrBlank()) return false
        val channel = AppNotificationChannels.lmsChannel(groupKey)
        // 用户在系统里关了这一组：不算送达，消息留着等渠道重新打开再报
        if (!channelShown(context, channel)) return false
        val index = com.xjtu.toolbox.lms.LmsNotificationGroups.ALL.indexOfFirst { it.key == groupKey }.coerceAtLeast(0)
        val inbox = NotificationCompat.InboxStyle()
        items.take(5).forEach { inbox.addLine(it) }
        return post(
            context = context,
            id = ID_LMS_MESSAGE_BASE + index,
            requestCode = RequestCodes.REMINDER_LMS_MESSAGE + index,
            channel = channel,
            icon = R.drawable.ic_notification_app,
            title = title,
            text = items.first(),
            route = route,
            lmsRecipient = recipient,
            style = inbox,
            alertOnce = false,
        )
    }

    /** 渠道及其所在分组都没被用户关掉。 */
    private fun channelShown(context: Context, channelId: String): Boolean {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val channel = manager.getNotificationChannel(channelId) ?: return true
        if (channel.importance == android.app.NotificationManager.IMPORTANCE_NONE) return false
        val group = channel.group?.let { manager.getNotificationChannelGroup(it) }
        if (group?.isBlocked == true) return false
        return true
    }

    /**
     * 出新成绩（#428）。只写课名和门数，不写分数：通知在锁屏上也看得见。点开跳成绩页。
     * @param summary 形如「高等数学 等 2 门出分了」，见 [com.xjtu.toolbox.jwapp.NewGradeCursor.summary]。
     */
    fun notifyNewGrades(context: Context, summary: String, demoScript: Boolean = false): Boolean = post(
        context = context,
        id = ID_GRADE,
        requestCode = RequestCodes.REMINDER_GRADE,
        channel = AppNotificationChannels.CHANNEL_APP,
        icon = R.drawable.ic_notification_app,
        title = AppStrings.current.notifNewGrades,
        text = summary,
        route = AppRoute.JwappScore,
        demoScript = demoScript,
    )

    /** 学期总结：学期结束后「好了」一次，成绩出齐再「出齐了」一次；[year] 为年度总结（12 月 26 日）。点开去总结页。 */
    fun notifyTermReport(context: Context, title: String, text: String, year: Boolean = false): Boolean {
        // 用户关了这个渠道，系统会静默丢掉通知：不算送达，免得把提醒记成已发
        if (!channelShown(context, AppNotificationChannels.CHANNEL_APP)) return false
        return post(
        context = context,
        id = if (year) ID_YEAR_REPORT else ID_TERM_REPORT,
        requestCode = if (year) RequestCodes.REMINDER_YEAR_REPORT else RequestCodes.REMINDER_TERM_REPORT,
        channel = AppNotificationChannels.CHANNEL_APP,
        icon = R.drawable.ic_notification_app,
        title = title,
        text = text,
        route = AppRoute.TermReport,
        // 「好了」和「成绩出齐了」是两件事：第一条还在通知栏时，第二条也要响一下
        alertOnce = false,
        )
    }

    /** 校园卡余额低于提醒线（#606）。点开跳校园卡页。 */
    fun notifyCampusCardLow(context: Context, title: String, detail: String, demoScript: Boolean = false): Boolean = post(
        context = context,
        id = ID_CAMPUS_CARD,
        requestCode = RequestCodes.REMINDER_CAMPUS_CARD,
        channel = AppNotificationChannels.CHANNEL_APP,
        icon = R.drawable.ic_notification_app,
        title = title,
        text = detail,
        route = AppRoute.CampusCard,
        demoScript = demoScript,
    )

    private fun post(
        context: Context,
        id: Int,
        requestCode: Int,
        channel: String,
        icon: Int,
        title: String,
        text: String,
        route: AppRoute,
        style: NotificationCompat.Style? = null,
        actions: List<NotificationCompat.Action> = emptyList(),
        extras: Map<String, Long> = emptyMap(),
        lmsRecipient: String? = null,
        demoScript: Boolean = false,
        /** 同一件事多轮复查时只响第一次；每次都是新内容的（学堂新消息）传 false。 */
        alertOnce: Boolean = true,
        /** 这条属于哪个账号：发的那一刻换了账号就不发，并记在通知上供 [cancelTimedExcept] 认。 */
        owner: String? = null,
        /** 到这一刻由系统撤掉。 */
        until: Long? = null,
        /** 记在通知上，供以后认出是哪一条。 */
        marks: Map<String, String> = emptyMap(),
    ): Boolean {
        val generation = options.generation
        // 真实通知只在非演示时发，剧本通知只在演示时发
        if (options.isActive() != demoScript || !canPost(context)) return false
        val launch = MainActivity.internalLaunchIntent(context, route.id).apply {
            extras.forEach { (k, v) -> putExtra(k, v) }
            if (lmsRecipient != null) {
                // 通知栏仍按组替换，点击令牌则每次投递独立。action 参与 Intent 匹配，不含账号或目标。
                action = "com.xjtu.toolbox.LMS_REMINDER.${java.util.UUID.randomUUID()}"
                putExtra(MainActivity.EXTRA_LMS_RECIPIENT, lmsRecipient)
            }
        }
        val pending = PendingIntent.getActivity(
            context,
            requestCode,
            launch,
            if (lmsRecipient == null) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            else PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            // 同一件事复查多轮时只响第一次，后面几轮静默更新，不反复打扰。
            .setOnlyAlertOnce(alertOnce)
            .setContentIntent(pending)
        actions.forEach { builder.addAction(it) }
        if (owner != null) builder.addExtras(android.os.Bundle().apply { putString(EXTRA_OWNER, owner) })
        if (marks.isNotEmpty()) builder.addExtras(android.os.Bundle().apply { marks.forEach { (k, v) -> putString(k, v) } })
        if (until != null) builder.setTimeoutAfter((until - System.currentTimeMillis()).coerceAtLeast(1L))
        if (style != null) builder.setStyle(style) else builder.setStyle(NotificationCompat.BigTextStyle().bigText(text))
        var posted = false
        options.publishIfCurrent(generation) {
            val current = owner == null || owner == com.xjtu.toolbox.account.AccountStore().activeAccountId()
            if (options.isActive() == demoScript && current) {
                val manager = context.getSystemService(android.app.NotificationManager::class.java)
                if (!demoScript && id != NoticeNotifier.NOTIFICATION_ID && manager.activeNotifications.any {
                    it.id == id && it.tag == null && it.notification.channelId == channel
                }) manager.cancel(id)
                // 剧本每次触发都要重新弹横幅：先撤掉同一条再发；签到进度这类不带按钮的更新照常静默替换
                if (demoScript && (id != ID_LIBRARY || actions.isNotEmpty())) manager.cancel(TAG_DEMO, id)
                NotificationManagerCompat.from(context).notify(if (demoScript) TAG_DEMO else TAG_PERSONAL, id, builder.build())
                posted = true
            }
        }
        return posted
    }
}
