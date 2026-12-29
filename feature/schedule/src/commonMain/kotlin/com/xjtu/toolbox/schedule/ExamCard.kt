package com.xjtu.toolbox.schedule

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.schedule.ExamCountdown.ExamPhase
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable
import com.xjtu.toolbox.ui.components.ExpiredStyle
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.datetime.LocalDateTime
import io.github.dzhz.ui.surface.WallpaperCard
import androidx.compose.foundation.layout.ColumnScope

/** 这场考试离现在多久：「今天 08:30」「明天」「还有 3 天」「12 天后」「已结束」「日期待定」。卡片角标和详情色块共用。 */
internal fun examCountdownLabel(
    exam: ExamItem,
    now: LocalDateTime,
    strings: ScheduleStringsTable = ScheduleStrings.current,
): String {
    val daysLeft = ExamCountdown.parseDate(exam.examDate)
        ?.let { (it.toEpochDays() - now.date.toEpochDays()).toInt() }
    return when (ExamCountdown.phaseOf(exam, now)) {
        ExamPhase.TODAY -> ExamCountdown.startTimeOf(exam)
            ?.let { strings.examCountdownTodayTime("${formatTwoDigits(it.hour)}:${formatTwoDigits(it.minute)}") }
            ?: strings.examCountdownToday
        ExamPhase.SOON -> if (daysLeft == 1) strings.examCountdownTomorrow else strings.examCountdownSoon(daysLeft ?: 0)
        ExamPhase.LATER -> strings.examCountdownLater(daysLeft ?: 0)
        ExamPhase.ENDED -> strings.examCountdownEnded
        ExamPhase.UNDATED -> strings.examCountdownUndated
    }
}

/**
 * 一张考试卡片，按 [ExamCountdown.ExamPhase] 决定底色、强调色、状态标签和座位号角标。
 *
 * 取代旧版的两份实现：学期栏的 `ExamRowCard`（一律红色、排序也没管已结束）和
 * 经典布局的 `ExamCard`（有状态判断但没人跟学期栏共用），统一成这一份，
 * 学期栏、考试列表弹窗都用它。
 */
@Composable
internal fun ExamCard(
    exam: ExamItem,
    now: LocalDateTime = nowOnCampus(),
    modifier: Modifier = Modifier,
    /**
     * 排在一张分组卡里面（「已考完的考试」展开以后）：不画自己的卡片底色和圆角，
     * 由外面那张卡统一包住，一组考试看起来是一整块，而不是一串碎卡片。
     */
    inGroup: Boolean = false,
    /** 直接排在日程页上，不在弹窗里。 */
    onPage: Boolean = false,
) {
    val phase = ExamCountdown.phaseOf(exam, now)
    val scheme = DzhzTheme.colors
    val strings = ScheduleStrings.current
    val ended = phase == ExamPhase.ENDED

    val accent = when (phase) {
        ExamPhase.TODAY, ExamPhase.SOON -> scheme.danger
        ExamPhase.LATER -> scheme.accent
        ExamPhase.ENDED -> scheme.muted
        ExamPhase.UNDATED -> scheme.muted
    }
    val label = examCountdownLabel(exam, now, strings)
    val shape = modifier.fillMaxWidth().alpha(if (ended) ExpiredStyle.CONTENT_ALPHA else 1f)
    val body: @Composable ColumnScope.() -> Unit = {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        exam.courseName.ifEmpty { strings.examUnknownCourse },
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.Bold,
                        color = scheme.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Tag(label, color = accent)
                }
                val detail = listOfNotNull(
                    exam.examDate.takeIf { it.isNotBlank() },
                    exam.examTime.takeIf { it.isNotBlank() },
                ).joinToString("  ")
                if (detail.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        detail,
                        style = DzhzTheme.type.note,
                        color = scheme.muted,
                    )
                }
                if (exam.location.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(strings.examLocation(exam.location), style = DzhzTheme.type.note,
                        color = scheme.ink, softWrap = true)
                }
            }
            // 已结束的场次不用再找座位了，隐藏角标。
            if (!ended && exam.seatNumber.isNotBlank()) {
                Spacer(Modifier.width(10.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(strings.examSeat, style = DzhzTheme.type.note, color = scheme.muted)
                    Text(exam.seatNumber, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    when {
        inGroup -> Column(shape, content = body)
        // 学期栏里今天、这几天的考试直接排在页面上，垫着壁纸时透出来；弹窗里的不行，那儿采不到壁纸
        onPage && (phase == ExamPhase.TODAY || phase == ExamPhase.SOON) -> WallpaperCard(shape, content = body)
        else -> SolidCard(shape, content = body)
    }
}
