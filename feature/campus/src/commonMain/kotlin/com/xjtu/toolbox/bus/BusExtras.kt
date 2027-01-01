package com.xjtu.toolbox.bus

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.emptyroom.SeatReminderRequest
import com.xjtu.toolbox.platform.showBriefMessage
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.LocalDate

/** 一班车能怎么安排。[choices] 是还来得及的提前量，发不了提醒的端是空的。 */
internal class BusTripState(val joined: Boolean, val aheadMinutes: Int?, val choices: List<Int>)

/**
 * 「坐这班车」：加进日程，再选提前多久提醒、每周哪几天重复。选过还没发车的列在 [upcoming]，其余都在点开那一班的面板里。
 * [request] 向系统要通知权限；发不了通知的端是 null，只进日程。
 */
@Stable
internal class BusTripUi(private val account: String, private val request: SeatReminderRequest?) {
    /** 要坐的车，还没发的，先发的在前；重复的只列最近的一天。 */
    fun upcoming(): List<BusTrip> = BusTrips.upcoming(account, Clock.System.now())

    fun repeat(trip: BusTrip): BusRepeat? = BusTrips.repeat(account, trip.repeatId)

    /** 已经发车、或发车时间认不出来的是 null，不给入口。 */
    fun stateOf(date: LocalDate, run: BusRun): BusTripState? {
        val now = Clock.System.now()
        val departs = BusTrip(date, run).departure?.takeIf { it > now } ?: return null
        val trip = BusTrips.taking(account, date, run)
        val inTime = when {
            request == null -> emptyList()
            // 这一天来不及，后面几天还来得及
            trip?.repeatId != null -> BusTrip.AHEAD_CHOICES
            else -> BusTrip.AHEAD_CHOICES.filter { departs - it.minutes > now }
        }
        return BusTripState(trip != null, trip?.aheadMinutes, inTime)
    }

    /**
     * 加入日程，提醒照上次选的；来不及那么早的，用还来得及的里面最早的。
     * 先存进日程再要通知权限：等授权时页面可能重建或离开，结果不一定回得来。
     */
    fun join(date: LocalDate, run: BusRun) {
        val choices = stateOf(date, run)?.choices ?: return
        BusTrips.put(account, BusTrip(date, run))
        val added = BusTrips.taking(account, date, run) ?: return
        val wanted = BusTrips.preferredAhead(account)
        val ahead = wanted?.let { choices.lastOrNull { minutes -> minutes <= it } }
        when {
            // 取消过的那天加回来，提醒还是原来那份设置
            request == null || wanted == null || added.repeatId != null -> showBriefMessage(CampusStrings.current.busTripAdded)
            ahead == null -> showBriefMessage(CampusStrings.current.busRemindTooLate)
            else -> remind(date, run, ahead) { showBriefMessage(CampusStrings.current.busTripAdded) }
        }
    }

    /** 重复的，每一天的提醒都跟着改。 */
    fun setAhead(date: LocalDate, run: BusRun, minutes: Int?) {
        BusTrips.preferAhead(account, minutes)
        if (minutes == null) BusTrips.taking(account, date, run)?.let { BusTrips.setAhead(account, it, null) } else remind(date, run, minutes) {}
    }

    /** 每周重复的日子，空的是不重复；返回 [trip] 现在的样子。 */
    fun setDays(trip: BusTrip, days: List<Int>): BusTrip = BusTrips.setDays(account, trip, days)

    /** 只有 [trip] 那天改坐 [run]；返回改完的样子。 */
    fun change(trip: BusTrip, run: BusRun): BusTrip = BusTrips.change(account, trip, run)

    /** 查近几天的时刻表，核对重复的班次。 */
    suspend fun checkNearDays(source: BusSource) = BusTrips.checkNearDays(account, source)

    /** 只取消那一天。 */
    fun leave(date: LocalDate, run: BusRun) {
        BusTrips.taking(account, date, run)?.let { BusTrips.cancel(account, it) }
    }

    /** 排提醒。没给权限或等授权时过了点，留在日程里，只是不提醒；已经移出的不再放回去。 */
    private fun remind(date: LocalDate, run: BusRun, minutes: Int, onDone: () -> Unit) {
        request?.invoke answered@{ granted ->
            val trip = BusTrips.taking(account, date, run) ?: return@answered
            val inTime = trip.repeatId != null || trip.departure?.let { it - minutes.minutes > Clock.System.now() } == true
            BusTrips.setAhead(account, trip, minutes.takeIf { granted && inTime })
            when {
                !granted -> showBriefMessage(CampusStrings.current.busRemindNoPermission)
                !inTime -> showBriefMessage(CampusStrings.current.busRemindTooLate)
                else -> onDone()
            }
        }
    }
}

/** 让桌面校车卡片跟着这页的筛选走。只有桌面上摆了校车卡片时才给。 */
@Stable
class BusCardPin(private val onChanged: () -> Unit) {
    var filter by mutableStateOf(BusCardStore.filter)
        private set

    fun pin(value: BusCardFilter) {
        BusCardStore.filter = value
        filter = value
        onChanged()
    }
}
