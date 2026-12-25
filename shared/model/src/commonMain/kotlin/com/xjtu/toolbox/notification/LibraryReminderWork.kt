package com.xjtu.toolbox.notification

import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.library.seatFact
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/** 每个实例绑定一个账号的座位分区。网络请求与系统注册都在快照锁外进行。 */
class LibraryReminderWork(
    private val prefs: KeyValueStore,
    private val clock: () -> Long,
    private val revision: () -> String,
) {
    data class Plan(val items: List<LibraryReminderDeadline>, val cancel: Boolean)
    data class Alert(val title: String, val text: String)
    data class Outcome(
        val next: LibraryReminderDeadline?,
        val refreshSeat: Boolean,
        val cancel: Boolean,
        val alert: Alert?,
        val current: () -> Boolean,
    )

    private fun pending() = prefs.getString(DEADLINES)?.let {
        Json.decodeFromString<List<LibraryReminderDeadline>>(it)
    }.orEmpty()

    private fun seat() = prefs.getString(SEAT)?.let {
        runCatching { Json.decodeFromString<LibrarySeatFact>(it) }.getOrNull()
    }

    private fun saveSeat(previous: LibrarySeatFact?, booking: MyBookingInfo?, now: Long) {
        val fact = booking.seatFact(now)
        val confirmed = AutoQuietPolicy.retainedDeskConfirmation(
            previous, fact, prefs.getString(DESK_CONFIRMED_AT)?.toLongOrNull(),
        )
        prefs.putString(DESK_CONFIRMED_AT, confirmed?.toString())
        prefs.remove("desk")
        prefs.putString(SEAT, fact?.let { Json.encodeToString(it) })
    }

    private fun plan(booking: MyBookingInfo?, generation: Int, activatedAt: Long, now: Long): Plan {
        val saved = pending()
        val time = campusDateTimeOf(now)
        val next = LibraryReminderPlan.initial(booking, time.hour * 60 + time.minute).map { check ->
            LibraryReminderDeadline.observe(saved.singleOrNull { it.action == check.action }, check,
                generation, activatedAt, now, checkNotNull(booking), revision)
        }
        if (saved != next) prefs.putString(DEADLINES, Json.encodeToString(next))
        return Plan(next, next.isEmpty() || next != saved)
    }

    /** 关闭提醒仍同步座位和静默状态。静默复查不得覆盖更新的前台操作。 */
    fun observe(
        booking: MyBookingInfo?, expected: LibrarySeatFact?, generation: Int?, activatedAt: Long,
    ): Plan? = prefs.withFreshSnapshot {
        val previous = seat()
        if (expected != null && previous != expected) return@withFreshSnapshot null
        val now = clock()
        saveSeat(previous, booking, now)
        generation?.let { plan(booking, it, activatedAt, now) }
    }

    fun restore(generation: Int?, activatedAt: Long): Plan = prefs.withFreshSnapshot {
        if (generation == null) {
            prefs.remove(DEADLINES)
            return@withFreshSnapshot Plan(emptyList(), true)
        }
        val now = clock()
        val booking = seat()?.takeIf {
            it.active && it.at >= activatedAt && campusDateTimeOf(it.at).date == campusDateTimeOf(now).date
        }?.let { MyBookingInfo(it.seat, it.area, it.status, it.actions.associateWith { "" }) }
        plan(booking, generation, activatedAt, now)
    }

    suspend fun collect(
        id: Int,
        owns: (LibraryReminderDeadline) -> Boolean,
        fetch: suspend (current: () -> Boolean) -> Result<MyBookingInfo?>?,
    ): Outcome? {
        val (item, observed) = prefs.withFreshSnapshot {
            pending().singleOrNull { it.due(id, clock()) }?.let { it to seat() }
        } ?: return null
        fun valid(deadline: LibraryReminderDeadline) =
            owns(deadline) && prefs.withFreshSnapshot { deadline in pending() }
        fun current() = valid(item)
        var retry = false
        val decision = LibraryReminderPlan.check(item.action, item.attempt, ::current) {
            val reading = fetch(::current)
            val error = reading?.exceptionOrNull()
            if (error is CancellationException) throw error
            retry = error != null && error !is AccountSwitchedFailure && error !is CampusAuthenticationBlocked &&
                error !is SessionExpiredFailure && error !is SiteAuthenticationDeferred
            reading?.takeIf { it.isSuccess }
        }
        if (decision == null && !retry) return null
        val now = clock()
        val sameBooking = decision?.booking?.let { item.matches(it, now) } == true
        val updated = if (decision == null) item.retry(now, revision())
            else item.advance(decision.next.takeIf { sameBooking }, now, revision())
        if (!owns(item)) return null
        val refreshSeat = prefs.withFreshSnapshot {
            val previous = pending()
            if (item !in previous) return@withFreshSnapshot null
            val latest = seat()
            // 同一预约的前台刷新会保留原任务。仅时间变化时继续交接，保留前台快照。
            val unchanged = latest == observed
            if (!unchanged && (observed == null || latest?.copy(at = observed.at) != observed)) {
                return@withFreshSnapshot null
            }
            if (unchanged && decision != null) saveSeat(observed, decision.booking, now)
            prefs.putString(DEADLINES, Json.encodeToString(previous.map { if (it == item) updated else it }))
            unchanged && decision != null
        } ?: return null
        val alert = decision?.action?.takeIf { sameBooking }?.let {
            Alert(LibraryReminderPlan.title(it), LibraryReminderPlan.text(it, decision.booking?.seatId))
        }
        return Outcome(updated.takeUnless { it.complete }, refreshSeat, decision != null && alert == null,
            alert, { valid(updated) })
    }

    companion object {
        private const val DEADLINES = "library_deadlines"
        private const val SEAT = "seat"
        const val DESK_CONFIRMED_AT = "desk_confirmed_at"
    }
}
