package com.xjtu.toolbox.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Place
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.overlay.MorphSheet
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.weekdayZh
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.milliseconds
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/*
 * 课程以外的几种详情弹层：考试、系统日历日程。和课程详情同一套（见 DetailSheets、MorphSheet）——
 * 从点开它的格子 / 卡片长出来，收起时缩回去；不是点元素打开的就从底边滑上来。
 */

/**
 * 一场考试的详情：顶上红色色块（考试格本身的颜色）写科目，倒计时在色块里；
 * 下面时间、考场、座位三行，同一列图标、同一种字；座位号放大，一眼找到。
 */
@Composable
internal fun ExamDetailSheet(
    entry: DetailSheet<ExamItem>,
    /** 不止这一场时，底部给一行「查看全部考试」。 */
    canOpenList: Boolean,
    onDismiss: () -> Unit,
    onOpenExamList: () -> Unit,
) {
    val exam = entry.item
    val name = exam.courseName.ifBlank { "考试" }
    // 和周视图里考试格同一种颜色：格子长成色块，颜色不跳
    val color = MiuixTheme.colorScheme.error
    val glyph = remember(name) { courseHeaderGlyph(name, agenda = false) }
    val countdown = examCountdownLabel(exam, nowOnCampus())
    val ended = ExamCountdown.phaseOf(exam, nowOnCampus()) == ExamCountdown.ExamPhase.ENDED
    MorphSheet(
        visible = entry.show.value,
        onDismissRequest = { entry.show.value = false },
        onDismissed = onDismiss,
        anchor = entry.anchor,
        headerBackground = { CourseDetailHeaderBackground(name, color, glyph) },
        header = { DetailHeader(name, "考试 · $countdown", color, glyph) },
    ) {
        DetailFacts {
            FactRow(Icons.Default.CalendarMonth, examWhenText(exam))
            if (exam.location.isNotBlank()) FactRow(Icons.Default.Place, exam.location, selectable = true)
            // 考完了就不用再找座位
            if (!ended && exam.seatNumber.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FactIcon(Icons.Default.EventSeat)
                    Spacer(Modifier.width(8.dp))
                    Text("座位", style = MiuixTheme.textStyles.body2)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        exam.seatNumber,
                        style = MiuixTheme.textStyles.title3,
                        fontWeight = FontWeight.Bold,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        if (canOpenList) {
            Spacer(Modifier.height(10.dp))
            // 一行轻链接：别比考试本身还抢眼。跳去列表时不演收起，当场移出
            TextLink(
                text = "查看全部考试",
                chevron = true,
                onClick = { onDismiss(); onOpenExamList() },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

/** 系统日历的一条：看时间地点，去系统日历里改，或存成自建日程（[onSave] 为 null 时不能存）。 */
@Composable
internal fun SystemCalendarEventSheet(
    entry: DetailSheet<SystemCalendarEvent>,
    opener: SystemCalendarOpener?,
    onOpen: (SystemCalendarOpener) -> Unit,
    onSave: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val event = entry.item
    val eventTitle = stripDatePrefix(event.title)
    val clipboard = LocalClipboardManager.current
    MorphSheet(
        visible = entry.show.value,
        onDismissRequest = { entry.show.value = false },
        onDismissed = onDismiss,
        anchor = entry.anchor,
        // 格子 / 卡片上的那一行标题飞成弹层标题
        title = eventTitle,
    ) {
        DetailFacts {
            FactRow(Icons.Default.CalendarMonth, calendarEventWhenText(event))
            if (event.location.isNotBlank()) FactRow(Icons.Default.Place, event.location, selectable = true)
            if (event.calendarName.isNotBlank()) FactRow(Icons.Default.Event, "来自系统日历「${event.calendarName}」")
        }
        if (opener != null) {
            Spacer(Modifier.height(14.dp))
            if (opener is SystemCalendarOpener.Home) {
                Text("打开后，请按日期和标题手动查找这条日程。", style = MiuixTheme.textStyles.body2)
                Spacer(Modifier.height(8.dp))
            }
            TextButton(
                text = if (opener is SystemCalendarOpener.Home) "打开系统日历首页" else "在系统日历中打开",
                onClick = { onDismiss(); onOpen(opener) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "如需删除此系统日程，请在系统日历详情页点击删除；返回后课表会自动刷新",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.height(8.dp))
        TextButton(
            text = "复制日程标题",
            onClick = {
                clipboard.setText(AnnotatedString(eventTitle))
                showBriefMessage("已复制日程标题")
            },
            modifier = Modifier.fillMaxWidth(),
            colors = com.xjtu.toolbox.ui.components.appTonalTextButtonColors(),
        )
        if (onSave != null) {
            Spacer(Modifier.height(8.dp))
            TextButton(
                text = "存为自建日程",
                onClick = onSave,
                modifier = Modifier.fillMaxWidth(),
                colors = com.xjtu.toolbox.ui.components.appTonalTextButtonColors(),
            )
        }
    }
}

/** 详情里那张信息卡（和课程详情的第一张同一种底色、圆角、行距）。 */
@Composable
private fun DetailFacts(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 14.dp,
        colors = CardDefaults.defaultColors(color = courseDetailTileColor()),
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
            content = content,
        )
    }
}

@Composable
private fun FactIcon(icon: ImageVector) {
    Icon(icon, null, Modifier.size(17.dp), tint = MiuixTheme.colorScheme.primary)
}

/** 信息卡里的一行：同一列图标、同一种字。 */
@Composable
private fun FactRow(icon: ImageVector, text: String, selectable: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FactIcon(icon)
        Spacer(Modifier.width(8.dp))
        val body: @Composable () -> Unit = { Text(text, style = MiuixTheme.textStyles.body2) }
        if (selectable) SelectionContainer { body() } else body()
    }
}

private fun dayText(d: LocalDate) = "${d.monthNumber} 月 ${d.dayOfMonth} 日"

/** 「12 月 16 日 周三 · 08:30–10:30」；日期、时间解析不出就原样给出教务的文字，都没有时「日期待定」。 */
internal fun examWhenText(exam: ExamItem): String {
    val date = ExamCountdown.parseDate(exam.examDate)
    val start = ExamCountdown.startTimeOf(exam)
    val end = ExamCountdown.endTimeOf(exam)
    val day = date?.let { "${dayText(it)} ${weekdayZh(it.dayOfWeek.ordinal + 1)}" } ?: exam.examDate.trim()
    val time = when {
        start != null && end != null -> "${minuteOfDayText(start.hour * 60 + start.minute)}–${minuteOfDayText(end.hour * 60 + end.minute)}"
        start != null -> minuteOfDayText(start.hour * 60 + start.minute)
        else -> exam.examTime.trim()
    }
    return listOf(day, time).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "日期待定" }
}

/** 系统日历日程的时间：全天、跨天、同一天几点到几点。 */
internal fun calendarEventWhenText(event: SystemCalendarEvent): String {
    val from = event.begin.toLocalDateTime(CampusTimeZone)
    val to = event.end.toLocalDateTime(CampusTimeZone)
    return when {
        // 全天的结束是最后一天的次日 0 点
        event.allDay -> {
            val last = (event.end - 1.milliseconds).toLocalDateTime(CampusTimeZone).date
            if (last > from.date) "${dayText(from.date)}–${dayText(last)} 全天" else "${dayText(from.date)} 全天"
        }
        else -> "${dayText(from.date)} ${minuteOfDayText(from.hour * 60 + from.minute)}" + when {
            event.end <= event.begin -> ""
            to.date == from.date -> "–" + minuteOfDayText(to.hour * 60 + to.minute)
            else -> " 至 ${dayText(to.date)} ${minuteOfDayText(to.hour * 60 + to.minute)}"
        }
    }
}
