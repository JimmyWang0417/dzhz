package com.xjtu.toolbox.ios

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.bus.BusTrips
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.IosReminderReader
import com.xjtu.toolbox.campus.iosBus
import com.xjtu.toolbox.campus.iosCommunityReader
import com.xjtu.toolbox.campus.iosReminderNotices
import com.xjtu.toolbox.campus.readSilently
import com.xjtu.toolbox.demo.LocalDemoAccountSettings
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.notification.CampusCardReminder
import com.xjtu.toolbox.notification.CampusWatch
import com.xjtu.toolbox.notification.CommunityWatch
import com.xjtu.toolbox.notification.ExamReminders
import com.xjtu.toolbox.notification.GradeCursorStore
import com.xjtu.toolbox.notification.GradeReminder
import com.xjtu.toolbox.notification.LmsReminder
import com.xjtu.toolbox.notification.NoticePresentation
import com.xjtu.toolbox.notification.NoticeWatchRefresh
import com.xjtu.toolbox.notification.NoticeWatchSchedule
import com.xjtu.toolbox.notification.NoticeWatchState
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.ReminderMessage
import com.xjtu.toolbox.notification.ReminderState
import com.xjtu.toolbox.notification.ReportReminders
import com.xjtu.toolbox.notification.ScheduleReminder
import com.xjtu.toolbox.notification.optionalReminderRead
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTask
import platform.BackgroundTasks.BGTaskScheduler
import platform.Foundation.NSDate
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import com.xjtu.toolbox.ios.l10n.IosStrings

/**
 * 后台刷新的登记与排期。什么时候真的叫醒由系统按用户的使用习惯决定，
 * 一天可能几次也可能没有；用户从后台划掉 App 之后系统就不再叫醒。
 */
internal object IosBackground {
    private const val TAG = "IosBackground"

    /** 与 Info.plist 的 `BGTaskSchedulerPermittedIdentifiers` 一致；不一致时系统不接受登记，后台检查不会运行。 */
    private const val REFRESH_ID = "com.xjtu.toolbox.refresh"

    /** 系统大约给 30 秒：检查最多用 24 秒，之后还有 [IosRefreshRound.SETTLE_MS] 收尾，合起来不超过 27 秒。 */
    private const val BUDGET_MS = 24_000L

    /** 最早多久之后再叫醒。各类检查另有自己的间隔，这里只是给系统一个下限。 */
    private const val EARLIEST_MS = 60 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 要在 App 启动完成之前调，晚了系统会抛异常。 */
    fun register() {
        BGTaskScheduler.sharedScheduler.registerForTaskWithIdentifier(REFRESH_ID, usingQueue = null) { task ->
            if (task != null) handle(task)
        }
        // 进后台时再排一次：刚用过的 App，系统更愿意给机会
        NSNotificationCenter.defaultCenter.addObserverForName(
            UIApplicationDidEnterBackgroundNotification, `object` = null, queue = NSOperationQueue.mainQueue,
        ) { _ -> scheduleNext() }
        scheduleNext()
    }

    /** 同一个 id 只留一份，重复提交等于改期。模拟器和关掉「后台 App 刷新」时会失败，不用管。 */
    private fun scheduleNext() {
        val request = BGAppRefreshTaskRequest(REFRESH_ID)
        request.earliestBeginDate = NSDate.dateWithTimeIntervalSince1970((iosNowMs() + EARLIEST_MS) / 1000.0)
        BGTaskScheduler.sharedScheduler.submitTaskRequest(request, error = null)
    }

    private fun handle(task: BGTask) {
        scheduleNext()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                withTimeoutOrNull(BUDGET_MS) { IosRefreshRound.run() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "这一轮后台检查没做完", failure) // l10n-ignore
            }
        }
        // 做完、超时、被系统叫停都从这里收尾，只报一次
        job.invokeOnCompletion { cause -> task.setTaskCompletedWithSuccess(cause == null) }
        task.expirationHandler = { job.cancel() }
        job.start()
    }

    fun clearAccount(accountId: String) = IosRefreshRound.store(accountId).clear()
}

private fun ReminderMessage.toNotice() = IosNotice(
    id = "now:$key",
    title = title,
    body = lines.ifEmpty { listOf(text) }.joinToString("\n", limit = 6),
    // 带课程编号的学堂链接不能公开传，统一到学堂首页
    link = XjtuDeepLink.linkFor(if (route is AppRoute.Lms) AppRoute.Lms() else route) ?: "xjtu://inbox",
    thread = tag,
)

/** 手账提醒的规则在公共层，这里只接缓存和系统通知。 */
internal fun IosWorkspace.reportReminders() = ReportReminders(
    accountId, { cache }, isCurrent = { demo == null && isCurrent() && !IosSystem.inDemo() },
) { message ->
    IosNotify.post(message.toNotice()) { block -> publishIfCurrent { if (!IosSystem.inDemo()) block() } }
}

/**
 * 一轮后台检查。全程静默：用单独的只读会话，不弹登录、不要验证码；
 * 哪一项失败就跳过，不在这一轮里重试。
 */
internal object IosRefreshRound {
    private const val TAG = "IosRefresh"
    private const val NOTICE_SYNCED = "last_sync_at"

    /** 收尾只读写本机，给个上限，免得日历库卡住时拖过系统的时限。 */
    const val SETTLE_MS = 3_000L

    /** 每一项上次查是什么时候，用来控制间隔。 */
    fun store(accountId: String): KeyValueStore =
        keyValueStore("reminder_rounds" + AccountContext.suffixFor(accountId))

    suspend fun run() {
        // 正停在演示账号上：真实账号的事一概不碰
        if (IosSystem.inDemo()) return
        // 查到了也弹不出来，就别白登录一次
        if (!IosNotify.refreshStatus()) return
        iosAccounts.restore()
        val session = iosAccounts.session()
        coroutineScope {
            launch { step("学校通知") { schoolNotices(session) } } // l10n-ignore
            if (session != null) {
                launch { step("社区") { community(session) } } // l10n-ignore
                launch { step("校车") { buses(session, this@coroutineScope) } } // l10n-ignore
                launch { step("年度手账") { workspaceOf(session, this@coroutineScope).reportReminders().year() } } // l10n-ignore
                step("教务与校园卡") { campus(session, this) } // l10n-ignore
            }
        }
    }

    /** 没有界面，但日程宿主、缓存都从它这里取，和前台读写的是同一份。 */
    private fun workspaceOf(session: IosCampusSession, scope: CoroutineScope) =
        IosWorkspace(iosAccounts, LocalDemoAccountSettings(), session, null, scope) {}

    private suspend fun step(name: String, block: suspend () -> Unit) = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.w(TAG, "$name 本轮跳过：${failure.message}") // l10n-ignore
    }

    /** 每周重复的校车，每天核对一次时刻表，提醒跟着重排。 */
    private suspend fun buses(session: IosCampusSession, scope: CoroutineScope) {
        if (!BusTrips.needsCheck(session.accountId)) return
        val checked = runCatching { BusTrips.checkNearDays(session.accountId, iosBus) }
        (checked.exceptionOrNull() as? CancellationException)?.let { throw it }
        // 没查成的，提醒也往后排过了
        IosSystem.sync(workspaceOf(session, scope))
        checked.getOrThrow()
    }

    // ── 要登录的几项 ──

    private suspend fun campus(session: IosCampusSession, scope: CoroutineScope) {
        val state = ReminderState()
        val store = store(session.accountId)
        val now = iosNowMs()
        val due = CampusWatch.entries.filter { watch ->
            watch.kinds.any(state::isEnabled) && now - store.getLong(watch.workName, 0L) >= watch.intervalHours * 3_600_000L
        }.sortedBy { store.getLong(it.workName, 0L) }
        val library = state.isEnabled(ReminderKind.LIBRARY) && IosLibraryReminders.waiting(session.accountId)
        if (due.isEmpty() && !library) return
        if (!session.canRefreshSilently()) return

        val workspace = workspaceOf(session, scope)
        val round = CampusRound(workspace, session, state)
        try {
            session.readSilently(enabled = { !IosSystem.inDemo() }) { reader ->
                // 座位有硬截止时间，先查它
                if (library) round.guard { round.library(reader) }
                for (watch in due) {
                    // 先记时间，中途被系统杀掉也不会马上再登一次；没查完的在 finally 里还原
                    val before = store.getLong(watch.workName, 0L)
                    store.putLong(watch.workName, now)
                    var settled = false
                    try {
                        settled = round.guard { round.inspect(watch, reader) }
                    } catch (failure: Exception) {
                        // 密码、验证码这类失败算查过，等满一个间隔再碰学校；被叫停、换了账号的不算
                        settled = failure !is CancellationException && failure !is AccountSwitchedFailure
                        throw failure
                    } finally {
                        if (!settled) store.putLong(watch.workName, before)
                    }
                }
            }
        } finally {
            // 时间用完、被系统叫停时，已经查到的变化也要落地；这一步不联网
            if (round.changed && !IosSystem.inDemo()) withContext(NonCancellable) {
                withTimeoutOrNull(SETTLE_MS) { IosSystem.sync(workspace) }
            }
        }
    }

    private class CampusRound(
        private val workspace: IosWorkspace,
        private val session: IosCampusSession,
        private val state: ReminderState,
    ) {
        private val owner = session.accountId

        /** 课表、考试或预约变了，结束时要重排提醒、重画小组件。 */
        var changed = false
            private set

        /** 做完返回 true。认证失败往外抛，结束整轮；其他失败返回 false，接着查下一项。 */
        suspend fun guard(block: suspend () -> Unit): Boolean = try {
            block()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure is AccountSwitchedFailure || failure is CampusAuthenticationBlocked ||
                failure is SiteAuthenticationDeferred || failure is SessionExpiredFailure) throw failure
            Log.w(TAG, "一项检查失败：${failure.message}") // l10n-ignore
            false
        }

        suspend fun inspect(watch: CampusWatch, reader: IosReminderReader) = when (watch) {
            CampusWatch.TIMETABLE -> timetable(reader)
            CampusWatch.GRADES -> grades(reader)
            CampusWatch.LEARNING -> learning(reader)
            CampusWatch.BALANCE -> balance(reader)
        }

        private fun current(kind: ReminderKind): Boolean =
            !IosSystem.inDemo() && session.isCurrent() && state.isEnabled(kind)

        private suspend fun send(message: ReminderMessage): Boolean = IosNotify.post(message.toNotice()) { block ->
            session.publishIfCurrent { if (!IosSystem.inDemo()) block() }
        }

        private suspend fun timetable(reader: IosReminderReader) {
            val reading = ScheduleReminder.read(reader.timetable) { term -> reader.schedule(term) }
            val reminder = ScheduleReminder(state)
            val messages = reminder.check(
                reading, owner, workspace.cache,
                current = { current(ReminderKind.SCHEDULE) },
                holidays = { workspace.schedule.holidays.peekCached(workspace.cache) },
                scheduleChanged = { changed = true },
                examsChanged = { changed = true },
                // 临考提醒按时刻提前排给系统，这里只更新依据，结束时重排
                planExams = { exams ->
                    ExamReminders(owner, state).observe(reading.term, exams, reader.timetable.isConfirmedTerm(reading.term), iosNowMs())
                    changed = true
                    true
                },
            )
            for (message in messages) {
                if (send(message)) reminder.delivered(message)
                else reminder.undelivered(message, owner)
            }
            check(reading.schedule != null || reading.exams != null) { IosStrings.current.bgScheduleExamsMissing }
        }

        private suspend fun grades(reader: IosReminderReader) {
            val terms = reader.grades()
            if (!current(ReminderKind.GRADE)) return
            var fresh = 0
            val message = GradeReminder(state).check(terms, owner) { fresh = it }
            // 没发出去就记着门数，下次打开由小岱说
            if (message != null && !send(message) && fresh > 0) GradeCursorStore.addPending(fresh, owner)
            // iPhone 原先没有手账提醒，升级前就结束了的学期不补发
            workspace.reportReminders().afterGrades(terms, skipEnded = true) { reader.timetable }
        }

        private suspend fun learning(reader: IosReminderReader) {
            val reminders = LmsReminder(state)
            val dueGeneration = state.generation(ReminderKind.LMS)
            val messageGeneration = state.generation(ReminderKind.LMS_MESSAGE)
            fun fresh(kind: ReminderKind) = !IosSystem.inDemo() && session.isCurrent() &&
                state.lmsCurrent(kind, dueGeneration, messageGeneration)
            val wantDue = current(ReminderKind.LMS)
            val wantMessages = current(ReminderKind.LMS_MESSAGE)
            val todos = if (wantDue) optionalReminderRead("作业") { reader.lmsTodos() } else null // l10n-ignore
            val inbox = if (!wantMessages) null else optionalReminderRead("学堂消息") { // l10n-ignore
                val enabled = { fresh(ReminderKind.LMS_MESSAGE) }
                reminders.recentNotifications(enabled) { offset -> reader.lmsNotifications(offset, enabled) }
            }
            val visible = inbox?.let {
                reminders.visibleMessages(it, wantDue, { fresh(ReminderKind.LMS_MESSAGE) }, reader::completedHomework)
            }
            val messages = buildList {
                if (todos != null && fresh(ReminderKind.LMS)) {
                    addAll(reminders.checkFilteredDue(todos, owner, dueGeneration,
                        { fresh(ReminderKind.LMS) }, inbox.orEmpty(), reader::completedHomework))
                }
                if (visible != null && fresh(ReminderKind.LMS_MESSAGE)) addAll(reminders.checkMessages(visible, owner, messageGeneration))
            }
            for (message in messages) {
                val kind = if (message.tag == ReminderMessage.LMS) ReminderKind.LMS else ReminderKind.LMS_MESSAGE
                val delivered = IosNotify.post(message.toNotice()) { submit ->
                    session.publishIfCurrent {
                        if (!IosSystem.inDemo() && state.lmsCurrent(kind, dueGeneration, messageGeneration)) submit()
                    }
                }
                reminders.onDelivery(message, delivered)
            }
            check(todos != null || inbox != null) { IosStrings.current.bgLmsNoResponse }
        }

        private suspend fun balance(reader: IosReminderReader) {
            val (card, transactions) = reader.balance()
            if (!current(ReminderKind.CAMPUS_CARD)) return
            IosSystem.onCardBalance(workspace, card.balance, transactions)
            CampusCardReminder(state).check(card.balance, card.pendingAmount, transactions, owner)?.let { send(it) }
        }

        /** 已经在闸机签过、返过座的，把排好的提醒撤掉。 */
        suspend fun library(reader: IosReminderReader) {
            val askedAt = iosNowMs()
            val booking = reader.libraryBooking().getOrThrow()
            // 和图书馆页、首页记进同一份，页面再把手里的旧预约发一遍时认得出来
            if (!withContext(Dispatchers.Main) { saveIosLibrary(workspace, booking, askedAt) }) return
            IosSystem.recordLibraryBooking(workspace, booking)
            changed = true
        }
    }

    // ── 不用登录学校的两项 ──

    private suspend fun schoolNotices(session: IosCampusSession?) {
        val store = keyValueStore(NoticeWatchState.PREFS)
        val state = NoticeWatchState(store)
        if (!NoticeWatchSchedule.enabled(state)) return
        val publish: (() -> Unit) -> Unit = { block ->
            val unlessDemo = { if (!IosSystem.inDemo()) block() }
            if (session != null) session.publishIfCurrent(unlessDemo) else unlessDemo()
        }
        NoticeWatchRefresh(
            state,
            lastSync = { store.getLong(NOTICE_SYNCED, 0L) },
            saveSync = { store.putLong(NOTICE_SYNCED, it) },
            // 首页的通知卡读这一份
            cardRevision = { iosNowMs().toString() },
        ).refresh(
            force = false,
            publishIfCurrent = publish,
            post = { items -> InboxStore.post(items.map(OwnInbox::notice), session?.accountId) },
            published = { poll, _ ->
                NoticePresentation.from(poll?.toPush.orEmpty())?.let { batch ->
                    IosNotify.post(
                        IosNotice("now:notice", batch.title, batch.lines.joinToString("\n"), "xjtu://notification", thread = "notice"),
                        publish,
                    )
                }
            },
            read = { source -> iosReminderNotices.page(source, 1) },
        )
    }

    /** 社区回复、@ 我只进消息收纳，不弹通知（和其他端一样）。 */
    private suspend fun community(session: IosCampusSession) {
        val watch = CommunityWatch()
        val owner = CommunityWatch.eligibleAccount(session.accountId) ?: return
        val store = store(owner)
        if (!watch.task().enabled || iosNowMs() - store.getLong(CommunityWatch.NAME, 0L) < CommunityWatch.INTERVAL_MS) return
        val reader = iosCommunityReader() ?: return
        store.putLong(CommunityWatch.NAME, iosNowMs())
        try {
            watch.collect(owner, reader.login, { !IosSystem.inDemo() && session.isCurrent() && reader.isCurrent() }, reader::activity)
        } finally {
            reader.close()
        }
    }
}
