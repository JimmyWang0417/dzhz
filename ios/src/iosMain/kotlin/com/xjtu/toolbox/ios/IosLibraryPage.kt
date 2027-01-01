package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.silentLibrary
import com.xjtu.toolbox.campus.librarySeats
import com.xjtu.toolbox.campus.reopenLibrary
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.library.LibraryBookingOrder
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibraryCountdownKind
import com.xjtu.toolbox.library.LibraryCountdownRules
import com.xjtu.toolbox.library.LibraryLog
import com.xjtu.toolbox.library.LibraryScreen
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.LibrarySource
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.library.URGENT_BOOKING_ACTIONS
import com.xjtu.toolbox.library.seatFact
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Composable
internal fun IosLibraryPage(context: IosPageContext) {
    val demo = context.demo
    if (demo != null) {
        LibraryScreen(source = demo.library, onBack = context.back, demo = true)
        return
    }
    IosSiteGate(context, LoginType.LIBRARY) { session ->
        val workspace = context.workspace
        val status = remember(session) { IosLibraryStatus(session.accountId) }
        val hints = remember { keyValueStore("feature_hints") }
        // 数据源放进 ViewModel：去扫码页再回来还是同一份，公共页面按它认 ViewModel，换了就要从头加载
        val holder = viewModel(key = "library-source") { IosLibraryHolder(session.librarySeats(workspace.scope)) }
        LibraryScreen(
            source = holder.source,
            onBack = context.back,
            onBookingChanged = { booking, atDesk, at ->
                if (atDesk && status.accepts(at)) workspace.publishIfCurrent {
                    LibraryLog.recordStatus(session.accountId, booking?.area, booking?.seatId, booking?.statusText, desk = true)
                }
                publishIosLibrary(workspace, booking, at)
            },
            reAuthenticate = { session.reopenLibrary() },
            showFirstUseHint = !hints.getBoolean("library_hint_shown", false),
            onFirstUseHintRead = { hints.putBoolean("library_hint_shown", true) },
            // 扫码页把座位放进 LibraryFocus，回到这一页时公共页面自己去取
            onScan = { context.open(AppRoute.QrScan) },
            initialTimer = remember(status) { status.timer },
            onActed = { timer -> workspace.publishIfCurrent { status.acted(timer) } },
        )
    }
}

private class IosLibraryHolder(val source: LibrarySource) : ViewModel()

/**
 * 某个账号最近一次查到的座位预约和倒计时，存在本机。
 * 图书馆页和首页的静默查询都往这里写，首页、小组件从这里读。只存动作名，不存带会话的网址。
 */
internal class IosLibraryStatus(accountId: String) {
    private val store = iosAccountStore(IOS_LIBRARY_STORE, accountId)

    /** 最近查到的座位；没有预约时是 null。 */
    val fact: LibrarySeatFact? get() = read(KEY_SEAT)

    val timer: LibraryBookingTimer? get() = read<SavedTimer>(KEY_TIMER)?.toTimer()

    /** 图书馆页里约座、签到、离开成功之后调；记下时刻，好认出更早发出的查询。 */
    fun acted(timer: LibraryBookingTimer?) {
        writeTimer(timer)
        store.putLong(KEY_LOCAL, iosNowMs())
    }

    /** [askedAt] 发出的查询现在还作不作数。 */
    fun accepts(askedAt: Long): Boolean =
        LibraryBookingOrder.accepts(askedAt, store.getLong(KEY_ACCEPTED, 0L), store.getLong(KEY_LOCAL, 0L), iosNowMs())

    /** 记下 [askedAt] 发出的那次查询的结果；已经不作数的整份丢掉，返回 false。 */
    fun save(booking: MyBookingInfo?, askedAt: Long): Boolean {
        if (!accepts(askedAt)) return false
        store.putLong(KEY_ACCEPTED, askedAt)
        val now = iosNowMs()
        store.putString(KEY_SEAT, booking.seatFact(now)?.let { AppJson.encodeToString(it) })
        writeTimer(LibraryCountdownRules.reconcile(booking, timer, now))
        return true
    }

    private fun writeTimer(timer: LibraryBookingTimer?) =
        store.putString(KEY_TIMER, timer?.let { AppJson.encodeToString(SavedTimer.of(it)) })

    private inline fun <reified T> read(key: String): T? =
        store.getString(key)?.let { runCatching { AppJson.decodeFromString<T>(it) }.getOrNull() }

    private companion object {
        const val KEY_SEAT = "seat"
        const val KEY_TIMER = "timer"
        const val KEY_LOCAL = "local_action_at"
        const val KEY_ACCEPTED = "accepted_at"
    }
}

/** 按账号分的存储名，删账号时要清。 */
internal const val IOS_LIBRARY_STORE = "library_seat_fact"

@Serializable
private data class SavedTimer(
    val seat: String,
    val area: String?,
    val kind: LibraryCountdownKind,
    val deadline: Long?,
    val observed: Long,
    val leaveMinutes: Long? = null,
) {
    fun toTimer() = LibraryBookingTimer(seat, area, kind, deadline, observed, leaveMinutes)

    companion object {
        fun of(timer: LibraryBookingTimer) =
            SavedTimer(timer.seatId, timer.area, timer.kind, timer.deadlineEpochMs, timer.observedAtEpochMs, timer.leaveMinutes)
    }
}

/**
 * 拿到一份新的「我的预约」后统一往外发：本机记录、收纳里的待办、系统提醒。
 * [askedAt] 是这次查询发出的时刻；已经不作数的不发。在主线程调。
 */
internal fun publishIosLibrary(workspace: IosWorkspace, booking: MyBookingInfo?, askedAt: Long) {
    if (saveIosLibrary(workspace, booking, askedAt)) IosSystem.onLibraryBooking(workspace, booking)
}

/** [publishIosLibrary] 里写本机的那一半，返回这份还作不作数。后台检查自己接着更新提醒，不能另开作业：时间一到就被取消了。 */
internal fun saveIosLibrary(workspace: IosWorkspace, booking: MyBookingInfo?, askedAt: Long): Boolean {
    val accountId = workspace.accountId
    var accepted = false
    workspace.publishIfCurrent {
        accepted = IosLibraryStatus(accountId).save(booking, askedAt)
        if (accepted) {
            val urgent = booking?.actionUrls?.keys?.firstOrNull { it in URGENT_BOOKING_ACTIONS }
            val todos = listOfNotNull(urgent?.let { OwnInbox.library(it, booking) })
            InboxStore.setTodos(InboxCategories.LIBRARY, todos, accountId)
        }
    }
    return accepted
}

/** 静默查一次预约并发出去。没查成抛异常，绝不当成「没有预约」。 */
internal suspend fun refreshIosLibrary(workspace: IosWorkspace, session: IosCampusSession) {
    val askedAt = iosNowMs()
    val booking = session.silentLibrary().fetchMyBooking().getOrThrow()
    withContext(Dispatchers.Main) { publishIosLibrary(workspace, booking, askedAt) }
}
