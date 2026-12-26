package com.xjtu.toolbox.schedule

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.schedule.ExamCountdown.ExamPhase
import com.xjtu.toolbox.ui.components.ExpiredStyle
import com.xjtu.toolbox.ui.components.hasUserWallpaper
import com.xjtu.toolbox.ui.theme.SemanticColors
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.nowOnCampus
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlinx.datetime.LocalDateTime

/** 这场考试离现在多久：「今天 08:30」「明天」「还有 3 天」「12 天后」「已结束」「日期待定」。卡片角标和详情色块共用。 */
internal fun examCountdownLabel(exam: ExamItem, now: LocalDateTime): String {
    val daysLeft = ExamCountdown.parseDate(exam.examDate)
        ?.let { (it.toEpochDays() - now.date.toEpochDays()).toInt() }
    return when (ExamCountdown.phaseOf(exam, now)) {
        ExamPhase.TODAY -> ExamCountdown.startTimeOf(exam)
            ?.let { "今天 ${formatTwoDigits(it.hour)}:${formatTwoDigits(it.minute)}" } ?: "今天"
        ExamPhase.SOON -> if (daysLeft == 1) "明天" else "还有 ${daysLeft ?: 0} 天"
        ExamPhase.LATER -> "${daysLeft ?: 0} 天后"
        ExamPhase.ENDED -> "已结束"
        ExamPhase.UNDATED -> "日期待定"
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
    onSchedulePage: Boolean = false,
) {
    val phase = ExamCountdown.phaseOf(exam, now)
    val scheme = MiuixTheme.colorScheme
    val ended = phase == ExamPhase.ENDED

    val cardColor = when (phase) {
        ExamPhase.TODAY -> scheme.error.copy(alpha = 0.16f)
        ExamPhase.SOON -> scheme.error.copy(alpha = 0.08f)
        ExamPhase.LATER, ExamPhase.ENDED, ExamPhase.UNDATED -> scheme.surfaceVariant
    }
    val accent = when (phase) {
        ExamPhase.TODAY, ExamPhase.SOON -> scheme.error
        ExamPhase.LATER -> scheme.primary
        ExamPhase.ENDED -> scheme.onSurfaceVariantSummary
        ExamPhase.UNDATED -> scheme.onSurfaceVariantSummary
    }
    val label = examCountdownLabel(exam, now)
    // 只有学期栏里的临近考试用透明底。弹窗、折叠组和普通实底考试卡都不采样页面壁纸。
    val onWallpaper = onSchedulePage && !inGroup && (phase == ExamPhase.TODAY || phase == ExamPhase.SOON) &&
        hasUserWallpaper
    val style = if (onWallpaper) todayCardStyle(cardColor, scheme.onSurfaceVariantSummary, radius = 14.dp) else null
    val secondary = style?.subtitle ?: scheme.onSurfaceVariantSummary
    // 倒计时和座位号保留警示底色，避免红字直接落在同色系壁纸上。
    val warning = if (onWallpaper) SemanticColors.current.danger else null
    val badgeInk = warning?.foreground ?: accent

    Card(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (ended) ExpiredStyle.CONTENT_ALPHA else 1f)
            .then(style?.backing ?: Modifier),
        cornerRadius = if (inGroup) 0.dp else 14.dp,
        colors = CardDefaults.defaultColors(
            color = if (inGroup) Color.Transparent else style?.color ?: cardColor,
        ),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        exam.courseName.ifEmpty { "未知课程" },
                        style = MiuixTheme.textStyles.body1,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = warning?.container ?: accent.copy(alpha = 0.14f),
                    ) {
                        Text(
                            label,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MiuixTheme.textStyles.footnote1,
                            fontWeight = FontWeight.Bold,
                            color = badgeInk,
                        )
                    }
                }
                val detail = listOfNotNull(
                    exam.examDate.takeIf { it.isNotBlank() },
                    exam.examTime.takeIf { it.isNotBlank() },
                ).joinToString("  ")
                if (detail.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        detail,
                        style = MiuixTheme.textStyles.footnote1,
                        color = secondary,
                    )
                }
                if (exam.location.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text("考场 · ${exam.location}", style = MiuixTheme.textStyles.footnote1,
                        color = scheme.onSurface, softWrap = true)
                }
            }
            // 已结束的场次不用再找座位了，隐藏角标。
            if (!ended && exam.seatNumber.isNotBlank()) {
                Spacer(Modifier.width(10.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = warning?.container ?: accent.copy(alpha = 0.16f),
                ) {
                    Column(
                        Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("座位", style = MiuixTheme.textStyles.footnote2, color = warning?.foreground ?: secondary)
                        Text(
                            exam.seatNumber,
                            style = MiuixTheme.textStyles.body2,
                            fontWeight = FontWeight.Bold,
                            color = badgeInk,
                        )
                    }
                }
            }
        }
    }
}
