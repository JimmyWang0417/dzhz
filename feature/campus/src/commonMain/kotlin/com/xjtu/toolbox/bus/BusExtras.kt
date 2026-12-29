package com.xjtu.toolbox.bus

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.emptyroom.SeatReminderRequest
import com.xjtu.toolbox.notification.TimedReminders
import com.xjtu.toolbox.platform.showBriefMessage
import kotlin.time.Clock
import kotlinx.datetime.LocalDate

/** 展开一班车时的「发车前提醒」。[request] 向系统要通知权限。 */
@Stable
internal class BusRemindUi(private val account: String, private val request: SeatReminderRequest) {
    private var revision by mutableIntStateOf(0)

    /** 这班车的提醒开着没有；已经来不及提前提醒的是 null，不给入口。 */
    fun stateOf(date: LocalDate, run: BusRun): Boolean? {
        revision
        val reminder = BusReminders.of(date, run) ?: return null
        if (reminder.at <= Clock.System.now().toEpochMilliseconds()) return null
        return TimedReminders.has(account, reminder.id)
    }

    fun set(date: LocalDate, run: BusRun, on: Boolean) {
        val reminder = BusReminders.of(date, run) ?: return
        if (!on) {
            TimedReminders.remove(account, reminder.id)
            revision++
            return
        }
        request { granted ->
            when {
                !granted -> showBriefMessage(CampusStrings.current.busRemindNoPermission)
                // 弹窗开着的时候过了点
                reminder.at <= Clock.System.now().toEpochMilliseconds() -> showBriefMessage(CampusStrings.current.busRemindTooLate)
                else -> TimedReminders.add(account, reminder)
            }
            revision++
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
