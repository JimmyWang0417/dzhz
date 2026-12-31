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
 * 「坐这班车」：加进日程，再选提前多久提醒。选过还没发车的列在 [upcoming]，提醒和移出都在那张卡上。
 * [request] 向系统要通知权限；发不了通知的端是 null，只进日程。
 */
@Stable
internal class BusTripUi(private val account: String, private val request: SeatReminderRequest?) {
    /** 要坐的车，还没发的，先发的在前。 */
    fun upcoming(): List<BusTrip> {
        val now = Clock.System.now()
        return BusTrips.all(account).mapNotNull { trip -> trip.departure?.takeIf { it > now }?.let { it to trip } }
            .sortedBy { it.first }.map { it.second }
    }

    /** 已经发车、或发车时间认不出来的是 null，不给入口。 */
    fun stateOf(date: LocalDate, run: BusRun): BusTripState? {
        val now = Clock.System.now()
        val departs = BusTrip(date, run).departure?.takeIf { it > now } ?: return null
        val trip = BusTrips.find(account, BusTrip.idOf(date, run))
        val inTime = if (request == null) emptyList() else BusTrip.AHEAD_CHOICES.filter { departs - it.minutes > now }
        return BusTripState(trip != null, trip?.aheadMinutes, inTime)
    }

    /**
     * 加入日程，提醒照上次选的；来不及那么早的，用还来得及的里面最早的。
     * 先存进日程再要通知权限：等授权时页面可能重建或离开，结果不一定回得来。
     */
    fun join(date: LocalDate, run: BusRun) {
        val choices = stateOf(date, run)?.choices ?: return
        val trip = BusTrip(date, run)
        BusTrips.put(account, trip)
        val wanted = BusTrips.preferredAhead(account)
        val ahead = wanted?.let { choices.lastOrNull { minutes -> minutes <= it } }
        when {
            request == null || wanted == null -> showBriefMessage(CampusStrings.current.busTripAdded)
            ahead == null -> showBriefMessage(CampusStrings.current.busRemindTooLate)
            else -> remind(trip, ahead) { showBriefMessage(CampusStrings.current.busTripAdded) }
        }
    }

    fun setAhead(date: LocalDate, run: BusRun, minutes: Int?) {
        BusTrips.preferAhead(account, minutes)
        val trip = BusTrip(date, run)
        if (minutes == null) BusTrips.put(account, trip) else remind(trip, minutes) {}
    }

    fun leave(date: LocalDate, run: BusRun) = BusTrips.remove(account, BusTrip.idOf(date, run))

    /** 给日程里的 [trip] 排提醒。没给权限或等授权时过了点，留在日程里，只是不提醒；已经移出的不再放回去。 */
    private fun remind(trip: BusTrip, minutes: Int, onDone: () -> Unit) {
        request?.invoke answered@{ granted ->
            if (BusTrips.find(account, trip.id) == null) return@answered
            val inTime = trip.departure?.let { it - minutes.minutes > Clock.System.now() } == true
            BusTrips.put(account, trip.copy(aheadMinutes = minutes.takeIf { granted && inTime }))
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
