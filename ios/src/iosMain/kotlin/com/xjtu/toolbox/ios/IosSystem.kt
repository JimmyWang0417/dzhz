package com.xjtu.toolbox.ios

import com.xjtu.toolbox.campus.iosHolidays
import com.xjtu.toolbox.bus.BusTrips
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.todaySummaryOf
import com.xjtu.toolbox.demo.LocalDemoAccountSettings
import com.xjtu.toolbox.emptyroom.StudySeatHooks
import com.xjtu.toolbox.notification.TimedReminders
import com.xjtu.toolbox.inbox.SelfTodoHooks
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.ReminderState
import com.xjtu.toolbox.notification.withExamReminderCacheCleared
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.termreport.TermReportGrades
import com.xjtu.toolbox.ui.PrivateThings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 通知、后台刷新、小组件的总入口，其他页面只跟它打交道。 */
internal object IosSystem {
    private const val TAG = "IosSystem"
    private val lock = Mutex()

    /** 现在排着的提醒和小组件是哪个账号的。升级上来的没有记，换账号时都清过，算本账号的。 */
    private const val PLANNED_OWNER = "owner"
    private fun planned() = keyValueStore("ios_schedule_plan")

    /** 此刻是不是停在演示账号上。每次现读：真实账号的会话这时还在，单看会话分不出来。 */
    fun inDemo(): Boolean = LocalDemoAccountSettings().demo

    /** App 启动、第一帧之前在主线程调。系统要求这几项登记必须赶在启动完成之前。 */
    fun onLaunch() {
        IosNotify.install()
        IosBackground.register()
        SelfTodoHooks.onChanged = { _, _, _ -> IosSignals.scheduleChanged() }
        PrivateThings.onHidesAmountsChanged = { IosSignals.scheduleChanged() }
        StudySeatHooks.canRemind = { IosNotify.allowed }
        StudySeatHooks.onChanged = { IosSignals.scheduleChanged() }
        TimedReminders.supported = true
        TimedReminders.onChanged = { IosSignals.scheduleChanged() }
        BusTrips.holidays = { account -> iosHolidays.peekCached(iosAccountCache(account)).keys }
    }

    /**
     * 按本机现有的数据重排提醒、重写小组件。不联网，可以随便调；同时来几次就排队做。
     * 演示账号不排通知，小组件写演示课表。
     */
    suspend fun sync(workspace: IosWorkspace) {
        try {
            withContext(Dispatchers.Default) { lock.withLock { syncLocked(workspace) } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "提醒与小组件没有更新", failure) // l10n-ignore
        }
    }

    private suspend fun syncLocked(workspace: IosWorkspace) {
        if (!workspace.isCurrent()) return
        val demo = workspace.demo != null
        // 排队期间可能又切换过：不能把已经离开的那一边写回去
        if (demo != inDemo()) return
        // 切到演示不算换账号，不会触发 clearOwner，真实账号留下的在这里撤掉
        if (demo) clearOwner() else TermReportGrades.startedOn(workspace.accountId)
        val term = IosWidgets.loadTerm(workspace)
        val allowed = IosNotify.refreshStatus()
        val notices = if (demo || !allowed) IosScheduledNotices() else IosReminderPlan.build(workspace.accountId, term, workspace.cache)
        // 升级会清掉课表缓存。课程、考试各自没取回来之前（没网、教务要短信验证），排好的提醒和小组件都照旧
        val owner = if (demo) DEMO_ACCOUNT_ID else workspace.accountId
        val ours = !demo && planned().getString(PLANNED_OWNER).let { it == null || it == owner }
        // 没有课表时考试也不会重排，算没取回来
        val noExams = term == null || ScheduleCache.readCurrentTerm(workspace.cache)?.let { ScheduleCache.readExams(workspace.cache, it) } == null
        val saved = if (ours && noExams) IosWidgets.saved() else null
        val widget = when {
            saved == null -> IosWidgets.schedule(term)
            term == null -> saved
            else -> IosWidgets.schedule(term).withExamsOf(saved)
        }
        val keep = if (ours && allowed) IosReminderPlan.missingKinds(noCourses = term == null, noExams = noExams) else emptyList()
        val card = if (demo) null else IosWidgets.card(workspace.accountId)
        val previous = IosNotify.plannedIds()
        workspace.publishIfCurrent {
            if (demo != inDemo()) return@publishIfCurrent
            IosNotify.replacePlan(previous, notices, keep)
            IosWidgets.publish(widget, card)
            planned().putString(PLANNED_OWNER, owner)
        }
        if (!demo && allowed) postImmediate(workspace)
    }

    /** 刚查到的（校车停开、年度手账）没有提前排过，在这里立即发；系统收下了才算发过，没收下的下次再发。 */
    private suspend fun postImmediate(workspace: IosWorkspace) {
        val now = iosNowMs()
        TimedReminders.all(workspace.accountId, now).filter { it.immediate && it.at <= now }.forEach { item ->
            val notice = IosNotice("now:${item.id}", item.title, item.text, "xjtu://${item.route}", thread = item.route)
            if (IosNotify.post(notice, workspace::publishIfCurrent)) TimedReminders.remove(workspace.accountId, item.id)
        }
        // 系统不保证会在后台叫醒，打开 App 时也看一眼
        workspace.reportReminders().year()
    }

    /** 换账号、退出：撤掉上一个账号的通知，清掉小组件。可能在后台线程调。 */
    fun clearOwner() {
        IosNotify.clearAll()
        IosWidgets.clear()
    }

    /** 课表有变。没开这类提醒或没给通知权限时，在应用里提示一句。 */
    fun notifyScheduleChange(message: String) {
        if (inDemo()) return
        if (IosNotify.allowed && ReminderState().isEnabled(ReminderKind.SCHEDULE)) {
            IosNotify.add(IosNotice("now:schedule", IosStrings.current.systemScheduleChangedTitle, message, IosReminderPlan.SCHEDULE_LINK, thread = "schedule"))
        } else {
            showBriefMessage(message)
        }
    }

    /** 每次读到新的「我的预约」就调：约上了排签到提醒，暂离了排返座提醒，签过、取消了就撤。 */
    fun onLibraryBooking(workspace: IosWorkspace, booking: MyBookingInfo?) {
        if (workspace.demo != null) return
        workspace.scope.launch {
            withContext(Dispatchers.Default) { recordLibraryBooking(workspace, booking) }
            sync(workspace)
        }
    }

    internal fun recordLibraryBooking(workspace: IosWorkspace, booking: MyBookingInfo?) = workspace.publishIfCurrent {
        try {
            IosLibraryReminders.observe(workspace.accountId, booking)
        } catch (failure: Exception) {
            Log.w(TAG, "图书馆提醒没有更新", failure) // l10n-ignore
        }
    }

    /** 查到新的校园卡余额就调，小组件跟着更新。[recent] 是近期流水，没查就传 null。 */
    fun onCardBalance(workspace: IosWorkspace, balance: Double, recent: List<Transaction>? = null) =
        IosWidgets.saveBalance(workspace, balance, recent?.let { todaySummaryOf(it) })

    /** 申请通知权限；用户以前拒绝过时直接返回 false，系统不会再弹窗。 */
    suspend fun requestNotifications(): Boolean = IosNotify.request()

    /** 删除账号时清掉各类提醒留下的记录（已提醒过哪些作业、考试、待办，上次的预约，日历归属）。 */
    suspend fun deleteAccount(accountId: String) {
        if (accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) return
        withContext(Dispatchers.Default) {
            withExamReminderCacheCleared(accountId) {}
            ReminderState().clearLmsAccount(accountId)
            clearIosReminderPlan(accountId)
            IosBackground.clearAccount(accountId)
            IosCalendar.forget(accountId)
        }
    }
}
