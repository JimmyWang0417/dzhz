package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.card.CampusCardApi
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.jwapp.JwappApi
import com.xjtu.toolbox.jwapp.NewGradeCursor
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.lms.LmsDueCollector
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.HolidayApi
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleSourceRouter
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/** 各端接进共享检查的口：取会话、送达、缓存。 */
interface ReminderHost {
    /** 当前账号（切账号后与启动时不同，检查就不再落盘）。 */
    val account: String?

    /** 这一端有没有年度手账页。没有的不发年度手账提醒，也不记「已提醒」。 */
    val supportsYearReport: Boolean

    fun isCurrent(): Boolean = true

    fun publishIfCurrent(publish: () -> Unit) {
        if (isCurrent()) publish()
    }

    /** 已登录的站点；要短信验证 / 密码失效 / 没账号时为 null（直接放弃这一轮，不重试）。 */
    suspend fun site(type: LoginType): SiteSession?

    suspend fun manager(): SessionManager?

    /** 考试表缓存（课表、首页、屁岱读的同一份）。 */
    val cache: ScheduleCacheStore

    /** 送到系统通知。真的发出去才返回 true（没授权、渠道被关都是 false，调用方据此决定是否记「已提醒」）。 */
    fun deliver(message: ReminderMessage): Boolean

    /** 课表有变 / 考试表有变落盘之后：各端刷新自己的小组件、首页。 */
    fun scheduleChanged() {}

    fun examsChanged() {}

    /**
     * 刚取到 [account] 的考试表。能到点提醒的端交给 [ExamReminders] 排期并返回 true；
     * 返回 false 的由共享检查每场提醒一次。[confirmed]：[term] 是教务确认过的当前学期。
     */
    fun planExams(account: String?, term: String, exams: List<ExamItem>, confirmed: Boolean): Boolean = false
}

/**
 * 后台提醒的检查：开关、取数、判定、去重、基线都在这里，Android 的 Worker 与桌面的计时器只管「什么时候跑」。
 *
 * 每个方法是一轮：开关关着或拿不到会话就静默返回；网络等临时故障照常抛出，由调用方退避。
 */
class ReminderChecks(
    private val host: ReminderHost,
    private val state: ReminderState = ReminderState(),
    private val clock: () -> Instant = { Clock.System.now() },
) {

    /** 思源学堂作业快截止。每份作业只提醒一次：第一次落进窗口时发，发出去了才记。 */
    /** 思源：作业截止（[ReminderKind.LMS]）与学堂新消息（[ReminderKind.LMS_MESSAGE]）各听各的开关，共用一次登录。 */
    suspend fun lms() {
        val dueGeneration = state.generation(ReminderKind.LMS)
        val messageGeneration = state.generation(ReminderKind.LMS_MESSAGE)
        val dueOn = state.isEnabled(ReminderKind.LMS)
        val messagesOn = state.isEnabled(ReminderKind.LMS_MESSAGE)
        if (!host.isCurrent() || (!dueOn && !messagesOn)) return
        val account = host.account?.takeIf { it.isNotBlank() } ?: return
        val session = state.beginLmsCheck(account)
        // 只比账号 ID 抓不住 A→B→A：一次采集期间切走又切回来，ID 相同但中间那次请求走的是 B 的后端
        val epoch = AccountContext.switchEpoch
        val site = host.site(LoginType.LMS) ?: return
        val api = LmsApi(site)
        fun current(kind: ReminderKind) = host.isCurrent() && host.account == account &&
            AccountContext.switchEpoch == epoch && state.lmsCurrent(kind, dueGeneration, messageGeneration)
        fun messagesCurrent() = current(ReminderKind.LMS_MESSAGE)
        fun dueCurrent() = current(ReminderKind.LMS)
        val reminder = LmsReminder(state, clock)
        fun deliver(kind: ReminderKind, message: ReminderMessage) {
            host.publishIfCurrent {
                if (current(kind)) reminder.onDelivery(message, host.deliver(message))
            }
        }
        val notifications = if (messagesOn && messagesCurrent()) {
            // 学堂消息失败不影响后续的作业采集，取消和切号仍中止本轮。
            val recent = try {
                reminder.recentNotifications(::messagesCurrent) { offset -> api.getNotifications(offset = offset) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            val visible = reminder.visibleMessages(recent, dueOn, ::messagesCurrent, api::completedHomework)
            if (messagesCurrent()) {
                reminder.prepareVisibleMessages(visible, account, messageGeneration, session)
                    .forEach { deliver(ReminderKind.LMS_MESSAGE, it) }
                recent
            } else emptyList()
        } else {
            emptyList()
        }
        if (!dueOn || !dueCurrent()) return
        val due = LmsDueCollector.collect(api, account, { write ->
            host.publishIfCurrent { if (dueCurrent()) write() }
        }, notifications, { reminder.completedDue(it, ::dueCurrent, api::completedHomework) }, ::dueCurrent)
        // 请求期间切过账号（含切走又切回）：这批作业属于别的账号，不弹也不记游标
        if (!dueCurrent()) return
        reminder.prepareCollectedDue(due, account, dueGeneration, session)
            .forEach { deliver(ReminderKind.LMS, it) }
    }

    /** 课表被改、考试表被改、考试临近。 */
    suspend fun schedule() {
        if (!host.isCurrent() || !state.isEnabled(ReminderKind.SCHEDULE)) return
        val account = host.account
        val epoch = AccountContext.switchEpoch
        val site = host.site(LoginType.JWXT) ?: return
        fun isCurrent() = host.isCurrent() && host.account == account && AccountContext.switchEpoch == epoch
        if (!isCurrent()) return
        val api = JwxtScheduleApi(site)
        val term = api.currentTerm()
        if (!isCurrent()) return
        val reminder = ScheduleReminder(state, clock)
        reminder.runChecks(
            term, account, { host.cache }, ::isCurrent, { HolidayApi.peekCached(host.cache) },
            schedule = { ScheduleSourceRouter.getSchedule(api, term, host.manager(), isCurrent = ::isCurrent) },
            exams = { if (isCurrent()) api.examSchedule(term) else null },
            publish = host::publishIfCurrent,
            send = { message ->
                // 原系统通知按 tag 覆盖，临考去重键仅供收据使用。
                if (host.deliver(message.copy(key = message.tag))) reminder.delivered(message)
                else reminder.undelivered(message, account)
            },
            scheduleChanged = host::scheduleChanged,
            examsChanged = host::examsChanged,
            retryScheduleFailure = true,
            planExams = { host.planExams(account, term, it, api.isConfirmedTerm(term)) },
        )
    }

    /** 新成绩（#428）。游标与首页共用（[GradeCursorStore]），通知发不出去退回「待提醒」计数让屁岱接手。 */
    suspend fun grade() {
        if (!host.isCurrent() || !state.isEnabled(ReminderKind.GRADE)) return
        val account = host.account
        val epoch = AccountContext.switchEpoch
        val site = host.site(LoginType.JWAPP) ?: return
        val terms = JwappApi(site).getGrade()
        host.publishIfCurrent {
            // 请求期间切了账号：旧账号的成绩不推进新账号的游标、不进新账号的收纳
            if (host.account != account || AccountContext.switchEpoch != epoch) return@publishIfCurrent
            if (terms.none { it.scoreList.isNotEmpty() }) return@publishIfCurrent
            // 学期总结在成绩出齐时提醒：记下各学期哪些课已出分（只记出没出，不存分数）
            com.xjtu.toolbox.termreport.TermReportGrades.recordGraded(terms, account)
            GradeReminder(state).publish(terms, account, deliver = host::deliver)
        }
        termReportReady(account, epoch)
        yearReportReady(account, epoch)
    }

    /**
     * 年度总结的提醒单独一个入口：只读本机、不联网，不依赖成绩提醒开没开
     * （Android 上由一个定在 12 月 26 日的一次性任务调，查成绩那一轮也会顺带看一眼）。
     */
    suspend fun yearReport() {
        if (!host.isCurrent()) return
        yearReportReady(host.account, AccountContext.switchEpoch)
    }

    /**
     * 学期总结的提醒：学期结束后第一轮提醒「好了」，之后成绩出齐再提醒一次「出齐了」（见 TermReportGrades）。
     * 判断「出齐」要知道哪些课是 1 学分及以下的：学分顺手用教务会话补查。
     */
    private suspend fun termReportReady(account: String?, epoch: Long) {
        if (host.account != account || AccountContext.switchEpoch != epoch) return
        val reminder = runCatching {
            val source = host.site(LoginType.JWXT)?.let { com.xjtu.toolbox.schedule.JwxtScheduleApi(it) }
            com.xjtu.toolbox.termreport.TermReportGrades.notificationAfterGrades(host.cache, account, source)
        }.getOrNull() ?: return
        host.publishIfCurrent {
            if (host.account == account && AccountContext.switchEpoch == epoch &&
                host.deliver(ReminderMessage(ReminderMessage.TERM_REPORT, reminder.title, reminder.text, AppRoute.TermReport))
            ) reminder.commit()
        }
    }

    /** 年度总结：北京时间 12 月 26 日起提醒一次（见 YearReportReminder）。 */
    private suspend fun yearReportReady(account: String?, epoch: Long) {
        if (!host.supportsYearReport) return
        if (host.account != account || AccountContext.switchEpoch != epoch) return
        val today = clock().toLocalDateTime(CampusTimeZone).date
        val reminder = runCatching { com.xjtu.toolbox.termreport.YearReportReminder.notificationIfDue(account, today) }.getOrNull() ?: return
        host.publishIfCurrent {
            if (host.account == account && AccountContext.switchEpoch == epoch &&
                host.deliver(ReminderMessage(ReminderMessage.YEAR_REPORT, reminder.title, reminder.text, AppRoute.TermReport))
            ) reminder.commit()
        }
    }

    /** 校园卡余额低提醒（#606，与首页 Hero Card 同口径）。充回安全线以上后自动重置，下次跌破再提醒。 */
    suspend fun campusCard() {
        if (!state.isEnabled(ReminderKind.CAMPUS_CARD)) return
        val account = host.account
        val epoch = AccountContext.switchEpoch
        val site = host.site(LoginType.CAMPUS_CARD) ?: return
        val api = CampusCardApi(site)
        val info = api.getCardInfo()
        if (!host.isCurrent() || host.account != account || AccountContext.switchEpoch != epoch) return
        // 流水没拉到就跳过这一轮：吞成空表的话日均算不出，口径从「够几天」翻到「≤30 元」，
        // 会把「已提醒」清掉、下一轮又提醒一次（#1027）。取消照常往上抛
        val recentTx = try {
            api.getTransactions(page = 1, pageSize = CampusWatch.BALANCE_SAMPLE_SIZE).second
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        if (host.account != account || AccountContext.switchEpoch != epoch) return
        host.publishIfCurrent {
            if (host.account == account && AccountContext.switchEpoch == epoch) {
                checkCampusCardBalance(info.balance, info.pendingAmount, recentTx, account)
            }
        }
    }

    /** 给定已知余额与近期流水执行一次低余额判定（后台检查与前台缓存刷新共用，避免重复请求）。 */
    fun checkCampusCardBalance(
        balance: Double,
        pendingAmount: Double = 0.0,
        recentTransactions: List<Transaction> = emptyList(),
        account: String? = host.account,
    ) {
        if (!host.isCurrent() || host.account != account) return
        val message = CampusCardReminder(state, clock).check(balance, pendingAmount, recentTransactions, account)
            ?: return
        host.deliver(message)
    }

    /** 社区回复 / @：一次 GraphQL，只进收纳不弹通知。没登录、没网、被限流都静默跳过，不建基线。 */
    suspend fun community() {
        if (!state.community.task().enabled) return
        val account = CommunityWatch.eligibleAccount(host.account) ?: return
        val epoch = AccountContext.switchEpoch
        val session = SecureGithubSession.available() ?: return
        val viewer = session.viewer?.value ?: return
        state.community.collect(account, viewer.login, {
            host.account == account && AccountContext.switchEpoch == epoch && session.isCurrent(viewer)
        }) {
            session.repositoryFor(viewer).activity(CommunityRepo.OWNER, CommunityRepo.NAME, viewer.login)
        }
    }

    /** 教务通知有新的一条（桌面用；Android 走自己带小组件的同步）。 */
    suspend fun notice(watch: NoticeWatchState = NoticeWatchState()) {
        if (!watch.enabled) return
        val selected = watch.sources().takeIf { it.isNotEmpty() } ?: return
        val poll = watch.poll(NotificationApi(), selected, todayOnCampus()) { source, e -> Log.w(TAG, "Notice source ${source.displayName} failed: ${e.message}") } ?: return
        InboxStore.post(poll.fresh.map(OwnInbox::notice))
        // 收件箱写完再推游标：中途被取消时这批公告还算新的
        watch.commit(poll)
        if (poll.toPush.isEmpty()) return
        val lines = poll.toPush.take(MAX_NOTICE_LINES).map { noticeShortTitle(it.title, source = it.source) }
        host.deliver(
            ReminderMessage(
                ReminderMessage.NOTICE,
                DataStrings.current.reminderNoticeTitle(poll.toPush.size),
                lines.first(), AppRoute.Notification, lines = lines,
            ),
        )
    }

    /** 自建待办到点（桌面用，一轮扫一遍；Android 一条待办排一个精确任务）。纯本地，不受开关约束。 */
    fun selfTodos(nowMs: Long) {
        val account = host.account
        for (todo in SelfTodoStore.all(account)) {
            val at = SelfTodoReminderRules.pendingAt(state, todo, nowMs) ?: continue
            if (at > nowMs) continue
            if (host.deliver(SelfTodoReminderRules.message(todo, account))) state.markSeen(ReminderKind.SELF_TODO, listOf(todo.id))
        }
    }

    private companion object {
        const val TAG = "ReminderChecks"
        const val MAX_NOTICE_LINES = 5
    }
}
