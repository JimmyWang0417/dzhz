package com.xjtu.toolbox.library

import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.home.HomeSignals
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.notification.AutoDndScheduler
import com.xjtu.toolbox.notification.DynamicScheduleScheduler
import com.xjtu.toolbox.notification.LibraryArrivalWatch
import com.xjtu.toolbox.notification.LibraryCountdownNotifier
import com.xjtu.toolbox.notification.LibraryReminderScheduler
import kotlinx.coroutines.Job

/**
 * 拿到一份新的「我的预约」后统一往外发：后台提醒、首页和屁岱的待办信号、收纳待办、自动勿扰。
 * 首页后台刷新和图书馆页都走这里，哪边先查到哪边更新，签到后待办立刻消失。
 */
object LibraryStatus {
    private const val PREFS = "library_status"
    private const val KEY_DESK_SEAT = "desk_booked_seat"

    /** 按账号分开存：别的账号扫码约的座位不能顶到当前账号头上。 */
    private fun prefs(context: Context) =
        context.getSharedPreferences("$PREFS${AccountContext.safeSuffix()}", Context.MODE_PRIVATE)

    fun urgentAction(booking: MyBookingInfo?): String? =
        booking?.actionUrls?.keys?.firstOrNull { it in URGENT_BOOKING_ACTIONS }

    /**
     * @param bookedAtDesk 这张预约是不是**在座位前扫码**约下来的（`LibraryScreen` 的 `bookedAtDesk`）。
     *
     * 学校只在闸机签到之后才把状态改成「使用中」，可用户扫码约座时人已经坐在座位上了——
     * 那时状态还是「已预约」。所以「人在馆里」不能只看状态，见 [isSeatedInside]。
     *
     * 这个信号必须**记到盘上**：扫码约座之后，首页每 10 分钟还会后台查一次预约
     * （[com.xjtu.toolbox.home.HomeStatsRefresher]），它拿到的状态仍然是「已预约」、
     * 也天然没有 `bookedAtDesk` 这个上下文。不落盘的话，下一轮刷新就会把刚开的勿扰关掉。
     * 落的是**座位号**，只有"还是同一张预约"才算数，换座 / 取消 / 离馆都会让它失效。
     *
     * @param fetchedAtMs 这次查询发出的时刻。之后用户又操作过、或已经有更晚的结果，这一份整个不发。
     */
    fun publish(
        context: Context,
        booking: MyBookingInfo?,
        account: String? = AccountContext.activeAccountId,
        bookedAtDesk: Boolean = false,
        fetchedAtMs: Long = System.currentTimeMillis(),
    ) {
        val isCurrent = account == AccountContext.activeAccountId
        val prevFact = if (isCurrent) LibrarySeatStore.load(context) else null
        val prevTimer = if (isCurrent) LibrarySeatStore.loadTimer(context) else null
        // 卡片那一屏要「坐哪个座、还能点哪几个按钮」：当场落盘，小组件进程冷启动时才有得读。只存动作名，不存 URL
        if (isCurrent && !LibrarySeatStore.save(context, booking, fetchedAtMs = fetchedAtMs)) return

        LibraryReminderScheduler.sync(context, booking, account)
        publishPresence(context, booking, account, bookedAtDesk)
        // 人还没进馆：后台盯着，闸机一刷就开勿扰（不依赖签到提醒开没开）
        LibraryArrivalWatch.sync(context, booking, account)

        val action = urgentAction(booking)
        if (isCurrent) HomeSignals.libraryUrgentAction = action
        InboxStore.setTodos(InboxCategories.LIBRARY, listOfNotNull(action?.let { OwnInbox.library(it, booking) }), account)

        if (isCurrent) {
            val nextTimer = LibrarySeatStore.loadTimer(context)
            LibraryCountdownNotifier.sync(context, nextTimer, account = account)
            if (prevTimer != nextTimer || prevFact?.seat != booking?.seatId || prevFact?.status != booking?.statusText) {
                HomeSignals.bumpStatsVersion()
            }
            // 预约变了就重画一次桌面卡片：不重画的话，桌面上还挂着已经取消的座位
            runCatching { com.xjtu.toolbox.widget.SmartWidgetUpdater.requestUpdate(context) }
        }
    }

    /**
     * 只更新「人在不在馆」（驱动自动勿扰），不碰提醒排程。[publish] 里也走它；
     * 签到 / 返座提醒的 Worker 到点查预约时单独调它：闸机签到这件事 App 本来一无所知，
     * 不借这次查询，App 不在前台时勿扰要等下一次前台刷新才开。Worker 不能调整个 [publish]——
     * 里面的 [LibraryReminderScheduler.sync] 发现没有待签项时会取消同名任务，正在跑的就是它自己。
     */
    fun publishPresence(
        context: Context,
        booking: MyBookingInfo?,
        account: String? = AccountContext.activeAccountId,
        bookedAtDesk: Boolean = false,
        requestRefresh: (Context) -> Job = DynamicScheduleScheduler::requestRefresh,
    ): Job? {
        // 只认当前账号的预约：别的账号那一轮不能改这个账号的勿扰
        if (account != AccountContext.activeAccountId) return null
        val p = prefs(context)
        val seat = booking?.seatId?.takeIf { it.isNotBlank() }
        val remembered = p.getString(KEY_DESK_SEAT, null)
        // 这一轮新扫码约成的座位，或者（还是同一张预约时）沿用之前记下的
        val current = when {
            bookedAtDesk && seat != null -> seat
            seat != null && seat == remembered -> remembered
            else -> null
        }
        // 闸机签到之后状态自己就说明在馆，这条标记可以退休
        val seatedAtDesk = current != null && booking?.statusText != "使用中" // l10n-ignore
        val keep = if (seatedAtDesk) current else null
        if (keep == null) p.edit().remove(KEY_DESK_SEAT).apply()
        else if (keep != remembered) p.edit().putString(KEY_DESK_SEAT, keep).apply()
        if (!AutoDndScheduler.recordLibraryPresence(context, isSeatedInside(booking?.statusText, seatedAtDesk), owner = account)) return null
        // 记录与提交刷新之间不能挂起。任务交给应用作用域，Worker 只等待它，取消时不连带取消刷新。
        return requestRefresh(context)
    }
}
