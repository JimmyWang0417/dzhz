package com.xjtu.toolbox.emptyroom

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
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.TextLinkDefaults
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.datetime.LocalDateTime
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import com.xjtu.toolbox.ui.components.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
            showBriefMessage("按课表 $room 这会儿有课")
            return
        }
        StudySeatStore.mark(marked, account)
        if (marked.untilMinute != null && !marked.reminded) setRemind(true)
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
            if (granted) StudySeatStore.setRemind(true, account) else showBriefMessage("没有通知权限，到点不会提醒")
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

/** 列表最前面那张：现在坐在哪间、能坐到几点。 */
@Composable
internal fun MySeatCard(ui: StudySeatUi, seat: StudySeat) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(color = AppCardColor),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "我坐在 ${seat.room}",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(seat.stay.text, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Bold)
                    if (seat.scheduleKnown) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "按课表算的，考试、活动这类临时借用看不到",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
                TextLink("取消", onClick = ui::clear, contentPadding = TextLinkDefaults.TouchPadding)
            }
            if (ui.offersReminder) seat.untilMinute?.let { until ->
                SwitchPreference(
                    title = "${minuteOfDayText(until - StudySeatRules.LEAD_MIN)} 提醒我",
                    checked = seat.remind,
                    onCheckedChange = ui::setRemind,
                )
            }
        }
    }
}

/** 教室卡里的一行：按课表能坐到几点，右边标记或取消。正在上课的不画。 */
@Composable
internal fun SeatRow(ui: StudySeatUi, room: String, status: List<Int>?) {
    val mine = ui.seat != null && ui.seat.room == room
    // 标过的那间这次没拿到课表：沿用标记时算好的，和顶上那张说的一致
    val stay = RoomStay.of(status, ui.now).let { if (mine && it == RoomStay.Unknown) ui.seat.stay else it }
    if (stay == RoomStay.InClass && !mine) return
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when (stay) {
                RoomStay.Unknown -> stay.text
                is RoomStay.Until -> "按课表${stay.text}"
                else -> "按课表，${stay.text}"
            },
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(1f),
        )
        if (mine) {
            TextLink("取消", onClick = ui::clear)
        } else {
            TextLink("我坐这儿", onClick = { ui.mark(room, status) })
        }
    }
}
