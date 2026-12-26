package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.libraryBookingSilently
import com.xjtu.toolbox.campus.librarySeats
import com.xjtu.toolbox.campus.reopenLibrary
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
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
import com.xjtu.toolbox.util.campusDateTimeOf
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
            onBookingChanged = { booking, atDesk ->
                // 公共页面每次重新显示都会再报一遍手里的旧预约，这期间首页可能已经查到更新的
                if (holder.isNew(booking, atDesk)) {
                    if (atDesk) workspace.publishIfCurrent {
                        LibraryLog.recordStatus(session.accountId, booking?.area, booking?.seatId, booking?.statusText, desk = true)
                    }
                    publishIosLibrary(workspace, booking, iosNowMs())
                }
            },
            reAuthenticate = { session.reopenLibrary() },
            showFirstUseHint = !hints.getBoolean("library_hint_shown", false),
            onFirstUseHintRead = { hints.putBoolean("library_hint_shown", true) },
            // 扫码页把座位放进 LibraryFocus，回到这一页时公共页面自己去取
            onScan = { context.open(AppRoute.QrScan) },
            initialTimer = remember(status) { status.timer },
            onTimerChanged = { timer -> workspace.publishIfCurrent { status.saveTimer(timer) } },
        )
    }
}

private class IosLibraryHolder(val source: LibrarySource) : ViewModel() {
    /** 上次发布的预约，和是不是在座位前约的；null 是还没发布过。 */
    private var published: Pair<MyBookingInfo?, Boolean>? = null

    /** 和上次发布的不一样才返回 true，并记下这一份。 */
    fun isNew(booking: MyBookingInfo?, atDesk: Boolean): Boolean {
        val next = booking to atDesk
        if (published == next) return false
        published = next
        return true
    }
}

/**
 * 某个账号最近一次查到的座位预约和倒计时，存在本机。
 * 图书馆页和首页的静默查询都往这里写，首页、小组件从这里读。只存动作名，不存带会话的网址。
 */
internal class IosLibraryStatus(accountId: String) {
    private val store = iosAccountStore(IOS_LIBRARY_STORE, accountId)

    /** 最近查到的座位；没有预约时是 null。 */
    val fact: LibrarySeatFact? get() = read(KEY_SEAT)

    /** 上次查成功的时刻，没查过是 0。 */
    val checkedAt: Long get() = store.getLong(KEY_CHECKED, 0L)

    val timer: LibraryBookingTimer? get() = read<SavedTimer>(KEY_TIMER)?.toTimer()

    /** 图书馆页里约座、离开之后调；记下时刻，好认出更早发出的查询。 */
    fun saveTimer(timer: LibraryBookingTimer?) {
        writeTimer(timer)
        store.putLong(KEY_LOCAL, iosNowMs())
    }

    /**
     * 记下 [askedAt] 时发起的那次查询的结果。之后用户又在页面里约了座或离开，这份就是旧的，丢掉并返回 false。
     */
    fun save(booking: MyBookingInfo?, askedAt: Long): Boolean {
        if (askedAt < store.getLong(KEY_LOCAL, 0L)) return false
        val now = iosNowMs()
        store.putString(KEY_SEAT, booking.seatFact(now)?.let { AppJson.encodeToString(it) })
        writeTimer(LibraryCountdownRules.reconcile(booking, timer, now))
        store.putLong(KEY_CHECKED, now)
        return true
    }

    /** 首页那一格：座位号，下面是区域和倒计时。昨天的预约不算。 */
    fun homeStat(now: Long = iosNowMs()): HomeStat? {
        val seat = fact?.takeIf { it.active } ?: return null
        if (campusDateTimeOf(seat.at).date != campusDateTimeOf(now).date) return null
        val countdown = timer?.takeIf { it.seatId == seat.seat }?.let { LibraryCountdownRules.summaryText(it, now) }
        val detail = listOf(seat.area, countdown ?: seat.status).filter { it.isNotBlank() }.joinToString(" · ")
        return HomeStat(seat.seat, detail.ifBlank { null })
    }

    private fun writeTimer(timer: LibraryBookingTimer?) =
        store.putString(KEY_TIMER, timer?.let { AppJson.encodeToString(SavedTimer.of(it)) })

    private inline fun <reified T> read(key: String): T? =
        store.getString(key)?.let { runCatching { AppJson.decodeFromString<T>(it) }.getOrNull() }

    private companion object {
        const val KEY_SEAT = "seat"
        const val KEY_TIMER = "timer"
        const val KEY_CHECKED = "checked_at"
        const val KEY_LOCAL = "local_action_at"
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
) {
    fun toTimer() = LibraryBookingTimer(seat, area, kind, deadline, observed)

    companion object {
        fun of(timer: LibraryBookingTimer) =
            SavedTimer(timer.seatId, timer.area, timer.kind, timer.deadlineEpochMs, timer.observedAtEpochMs)
    }
}

/**
 * 拿到一份新的「我的预约」后统一往外发：本机记录、收纳里的待办、系统提醒。
 * [askedAt] 是这次查询发出的时刻。在主线程调。
 */
internal fun publishIosLibrary(workspace: IosWorkspace, booking: MyBookingInfo?, askedAt: Long) {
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
    if (accepted) IosSystem.onLibraryBooking(workspace, booking)
}

/** 静默查一次预约并发出去。没查成抛异常，绝不当成「没有预约」。 */
internal suspend fun refreshIosLibrary(workspace: IosWorkspace, session: IosCampusSession) {
    val askedAt = iosNowMs()
    val booking = session.libraryBookingSilently().getOrThrow()
    withContext(Dispatchers.Main) { publishIosLibrary(workspace, booking, askedAt) }
}
