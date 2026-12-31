package com.xjtu.toolbox.emptyroom

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.PillButton
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.datetime.LocalDateTime
import io.github.dzhz.ui.lists.SwitchPreference

/** 申请通知权限并把结果交回来；null = 这一端发不了提醒，不出现提醒选项。 */
typealias SeatReminderRequest = (onResult: (granted: Boolean) -> Unit) -> Unit

/** 「我坐这儿」在页面上的状态与动作；数据本体在 [StudySeatStore]。 */
@Stable
internal class StudySeatUi(
    val seat: StudySeat?,
    val now: LocalDateTime,
    private val account: String?,
    private val requestReminder: SeatReminderRequest?,
) {
    /** 还来得及提醒，这一端也发得了。 */
    val offersReminder: Boolean get() = requestReminder != null && seat?.untilMinute != null && !seat.reminded

    fun mark(room: String, status: List<Int>?) {
        val marked = StudySeatRules.mark(room, status, nowOnCampus(), remind = false) ?: run {
            showBriefMessage(CampusStrings.current.emptyRoomSeatBusyToast(room))
            return
        }
        StudySeatStore.mark(marked, account)
        if (marked.untilMinute != null && !marked.reminded) setRemind(true)
    }

    /** [status] 是当天课表；按课表这会儿有课的不能标，返回 null。 */
    fun actionFor(room: String, status: List<Int>?): SeatAction? {
        val mine = seat?.room == room
        val stay = RoomStay.of(status, now)
        return if (stay == RoomStay.InClass && !mine) null else SeatAction(mine, stay) { mark(room, status) }
    }

    /** 页面拿到当天课表后对一遍，见 [StudySeatStore.refresh]。 */
    fun refreshFrom(statusOf: (room: String) -> List<Int>?) {
        if (seat != null) StudySeatStore.refresh(statusOf, account)
    }

    fun clear() {
        StudySeatStore.clear(account)
    }

    fun setRemind(on: Boolean) {
        if (!on) return StudySeatStore.setRemind(false, account)
        requestReminder?.invoke { granted ->
            if (granted) StudySeatStore.setRemind(true, account) else showBriefMessage(CampusStrings.current.emptyRoomSeatNoPermission)
        }
    }
}

@Composable
internal fun rememberStudySeatUi(account: String?, now: LocalDateTime, requestReminder: SeatReminderRequest?): StudySeatUi {
    val revision = StudySeatStore.revision
    val seat = remember(revision, account, now) { StudySeatStore.current(account, now) }
    // 过了当天或到了上课时间：存着的那份一并清掉
    LaunchedEffect(account, seat == null) { if (seat == null) StudySeatStore.sweep(account) }
    return remember(seat, now, account, requestReminder) { StudySeatUi(seat, now, account, requestReminder) }
}

/** 列表最前面那张：现在坐在哪间、能坐到几点；提醒和取消只在这里。 */
@Composable
internal fun MySeatCard(ui: StudySeatUi, seat: StudySeat) {
    val strings = CampusStrings.current
    val common = CommonStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        strings.emptyRoomSeatMyRoom(seat.room),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(seat.stay.localizedText(strings), style = DzhzTheme.type.body, fontWeight = FontWeight.Bold)
                    if (seat.scheduleKnown) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            strings.emptyRoomSeatScheduleCaveat,
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                        )
                    }
                }
                PillButton(common.cancel, ui::clear, small = true)
            }
            if (ui.offersReminder) seat.untilMinute?.let { until ->
                SwitchPreference(
                    title = strings.emptyRoomSeatRemindAt(minuteOfDayText(until - StudySeatRules.LEAD_MIN)),
                    checked = seat.remind,
                    onCheckedChange = ui::setRemind,
                )
            }
        }
    }
}

/** 一间教室能怎么标记。[mine] 是已经标的就是这间。 */
internal class SeatAction(val mine: Boolean, private val stay: RoomStay, val mark: () -> Unit) {
    fun stayText(strings: CampusStringsTable): String = when (stay) {
        RoomStay.Unknown -> stay.localizedText(strings)
        is RoomStay.Until -> strings.emptyRoomSeatUntilPrefix(stay.localizedText(strings))
        else -> strings.emptyRoomSeatSchedulePrefix(stay.localizedText(strings))
    }
}

private fun RoomStay.localizedText(strings: CampusStringsTable): String = when (this) {
    is RoomStay.Until -> strings.emptyRoomStayUntil(minuteOfDayText(minute))
    RoomStay.RestOfDay -> strings.emptyRoomStayRestOfDay
    RoomStay.InClass -> strings.emptyRoomStayInClass
    RoomStay.Unknown -> strings.emptyRoomStayUnknown
}
