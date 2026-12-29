package com.xjtu.toolbox.schedule

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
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
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.overlay.ElementSheet
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.venue.isVenueBooking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.milliseconds

/*
 * 课程以外的几种详情弹层：考试、系统日历日程。和课程详情同一套（见 DetailSheets、ElementSheet）——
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
    val strings = ScheduleStrings.current
    val name = exam.courseName.ifBlank { strings.examDefaultTitle }
    // 和周视图里考试格同一种颜色：格子长成色块，颜色不跳
    val color = DzhzTheme.colors.danger
    val glyph = remember(name) { courseHeaderGlyph(name, agenda = false) }
    val countdown = examCountdownLabel(exam, nowOnCampus(), strings)
    val ended = ExamCountdown.phaseOf(exam, nowOnCampus()) == ExamCountdown.ExamPhase.ENDED
    ElementSheet(
        visible = entry.show.value,
        onDismissRequest = { entry.show.value = false },
        onDismissed = onDismiss,
        anchor = entry.anchor,
        headerBackground = { CourseDetailHeaderBackground(name, color, glyph) },
        header = { DetailHeader(name, strings.examHeaderSubtitle(countdown), color, glyph) },
    ) {
        DetailFacts {
            FactRow(Icons.Default.CalendarMonth, examWhenText(exam, strings, AppLocale.current))
            if (exam.location.isNotBlank()) FactRow(Icons.Default.Place, exam.location, selectable = true)
            // 考完了就不用再找座位
            if (!ended && exam.seatNumber.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FactIcon(Icons.Default.EventSeat)
                    Spacer(Modifier.width(8.dp))
                    Text(strings.examSeat, style = DzhzTheme.type.small)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        exam.seatNumber,
                        style = DzhzTheme.type.title,
                        fontWeight = FontWeight.Bold,
                        color = DzhzTheme.colors.ink,
                    )
                }
            }
        }
        if (canOpenList) {
            Spacer(Modifier.height(10.dp))
            // 一行轻链接：别比考试本身还抢眼。跳去列表时不演收起，当场移出
            TextLink(
                text = strings.examViewAll,
                chevron = true,
                onClick = { onDismiss(); onOpenExamList() },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

/** 系统日历的一条：看时间地点，去系统日历里改，或存成自建日程（[onSave] 为 null 时不能存）。订好的场地也用这张。 */
@Composable
internal fun SystemCalendarEventSheet(
    entry: DetailSheet<SystemCalendarEvent>,
    onOpenVenue: () -> Unit,
    opener: SystemCalendarOpener?,
    onOpen: (SystemCalendarOpener) -> Unit,
    onSave: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val event = entry.item
    val eventTitle = stripDatePrefix(event.title)
    val clipboard = LocalClipboardManager.current
    val strings = ScheduleStrings.current
    ElementSheet(
        visible = entry.show.value,
        onDismissRequest = { entry.show.value = false },
        onDismissed = onDismiss,
        anchor = entry.anchor,
        // 格子 / 卡片上的那一行标题飞成弹层标题
        title = eventTitle,
    ) {
        DetailFacts {
            FactRow(Icons.Default.CalendarMonth, calendarEventWhenText(event, strings))
            if (event.location.isNotBlank()) FactRow(Icons.Default.Place, event.location, selectable = true)
            if (event.isVenueBooking) FactRow(Icons.Default.Event, strings.calendarVenueBooking)
            else if (event.calendarName.isNotBlank()) FactRow(Icons.Default.Event, strings.calendarFromSystem(event.calendarName))
        }
        if (event.isVenueBooking) {
            Spacer(Modifier.height(14.dp))
            PillButton(
                text = strings.calendarActionOpenVenue,
                onClick = { onDismiss(); onOpenVenue() },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
            )
        } else if (opener != null) {
            Spacer(Modifier.height(14.dp))
            if (opener is SystemCalendarOpener.Home) {
                Text(ScheduleStrings.current.scheduleDetailSheetsFindEventDateTitleAfter, style = DzhzTheme.type.small)
                Spacer(Modifier.height(8.dp))
            }
            PillButton(
                text = if (opener is SystemCalendarOpener.Home) ScheduleStrings.current.scheduleDetailSheetsOpenSystemCalendar else strings.calendarActionOpenSystem,
                onClick = { onDismiss(); onOpen(opener) },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            ScheduleStrings.current.scheduleDetailSheetsDeleteEventItsDetailsPage,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
        Spacer(Modifier.height(8.dp))
        PillButton(
            text = ScheduleStrings.current.scheduleDetailSheetsCopyEventTitle,
            onClick = {
                clipboard.setText(AnnotatedString(eventTitle))
                showBriefMessage(ScheduleStrings.current.scheduleDetailSheetsEventTitleCopied)
            },
            modifier = Modifier.fillMaxWidth(),
            tonal = true,
        )
        if (onSave != null) {
            Spacer(Modifier.height(8.dp))
            PillButton(
                text = strings.calendarActionSaveCustom,
                onClick = onSave,
                modifier = Modifier.fillMaxWidth(),
                primary = true, tonal = true,
            )
        }
    }
}

/** 详情里那张信息卡（和课程详情的第一张同一种底色、圆角、行距）。 */
@Composable
private fun DetailFacts(content: @Composable ColumnScope.() -> Unit) {
    SolidCard(Modifier.fillMaxWidth(), color = courseDetailTileColor()) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
            content = content,
        )
    }
}

@Composable
private fun FactIcon(icon: ImageVector) {
    Icon(icon, null, Modifier.size(17.dp), tint = DzhzTheme.colors.accent)
}

/** 信息卡里的一行：同一列图标、同一种字。 */
@Composable
private fun FactRow(icon: ImageVector, text: String, selectable: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FactIcon(icon)
        Spacer(Modifier.width(8.dp))
        val body: @Composable () -> Unit = { Text(text, style = DzhzTheme.type.small) }
        if (selectable) SelectionContainer { body() } else body()
    }
}

private fun dayText(d: LocalDate, strings: ScheduleStringsTable) =
    strings.dateMonthDaySpaced(d.monthNumber.toString(), d.dayOfMonth.toString())

/** 「12 月 16 日 周三 · 08:30–10:30」；日期、时间解析不出就原样给出教务的文字，都没有时「日期待定」。 */
internal fun examWhenText(
    exam: ExamItem,
    strings: ScheduleStringsTable = ScheduleStrings.current,
    language: ResolvedLanguage = AppLocale.current,
): String {
    val date = ExamCountdown.parseDate(exam.examDate)
    val start = ExamCountdown.startTimeOf(exam)
    val end = ExamCountdown.endTimeOf(exam)
    val day = date?.let { "${dayText(it, strings)} ${localizedWeekdayShort(it.dayOfWeek.ordinal + 1, language)}" } ?: exam.examDate.trim()
    val time = when {
        start != null && end != null -> "${minuteOfDayText(start.hour * 60 + start.minute)}–${minuteOfDayText(end.hour * 60 + end.minute)}"
        start != null -> minuteOfDayText(start.hour * 60 + start.minute)
        else -> exam.examTime.trim()
    }
    return listOf(day, time).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { strings.examCountdownUndated }
}

/** 系统日历日程的时间：全天、跨天、同一天几点到几点。 */
internal fun calendarEventWhenText(
    event: SystemCalendarEvent,
    strings: ScheduleStringsTable = ScheduleStrings.current,
): String {
    val from = event.begin.toLocalDateTime(CampusTimeZone)
    val to = event.end.toLocalDateTime(CampusTimeZone)
    return when {
        // 全天的结束是最后一天的次日 0 点
        event.allDay -> {
            val last = (event.end - 1.milliseconds).toLocalDateTime(CampusTimeZone).date
            if (last > from.date) strings.calendarAllDayRange(dayText(from.date, strings), dayText(last, strings))
            else strings.calendarAllDaySingle(dayText(from.date, strings))
        }
        else -> "${dayText(from.date, strings)} ${minuteOfDayText(from.hour * 60 + from.minute)}" + when {
            event.end <= event.begin -> ""
            to.date == from.date -> "–" + minuteOfDayText(to.hour * 60 + to.minute)
            else -> strings.calendarCrossDayEnd(dayText(to.date, strings), minuteOfDayText(to.hour * 60 + to.minute))
        }
    }
}
