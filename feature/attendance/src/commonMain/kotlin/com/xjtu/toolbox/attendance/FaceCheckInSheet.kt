package com.xjtu.toolbox.attendance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.theme.SemanticColors
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.attendance.l10n.AttendanceStringsTable
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.error.AccountSwitchedFailure
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CancellationException

const val FACE_CHECK_IN_URL = "https://bk-kq.xjtu.edu.cn/studenth5/student/home"

/** 本科考勤专用页。学校在页内完成选课、校验教室和活体检测。 */
fun faceCheckInLauncher(
    accountType: AccountType?,
    openPage: (String) -> Unit,
): (() -> Unit)? = if (accountType == AccountType.UNDERGRADUATE) {
    { openPage(FACE_CHECK_IN_URL) }
} else null

@Composable
internal fun FaceCheckInSheet(
    show: Boolean,
    source: AttendanceSource,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
) {
    val strings = AttendanceStrings.current
    val muted = DzhzTheme.colors.muted
    var info by remember(source) { mutableStateOf<FaceCheckInInfo?>(null) }
    var attempt by remember(source) { mutableStateOf(0) }
    LaunchedEffect(show, source, attempt) {
        if (!show) return@LaunchedEffect
        info = null
        info = try {
            source.getFaceCheckIn()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            if (e is AccountSwitchedFailure) {
                onDismiss()
                return@LaunchedEffect
            }
            FaceCheckInInfo()
        }
    }
    RoundSheet(show = show, title = strings.faceTitle, onDismissRequest = onDismiss, halfFirst = false) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val current = info
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.faceToday, Modifier.weight(1f), style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                    if (current != null) TextLink(strings.faceRefresh, { attempt++ })
                }
                if (current == null) {
                    Text(strings.faceLoading, style = DzhzTheme.type.small, color = muted)
                } else {
                    val courses = current.courses
                    if (courses.isNullOrEmpty()) {
                        Text(
                            if (courses == null) strings.faceCoursesFailed else strings.faceCoursesEmpty,
                            style = DzhzTheme.type.small,
                            color = muted,
                        )
                    } else {
                        SolidCard(Modifier.fillMaxWidth()) {
                            courses.forEach { course ->
                                ListRow(
                                    title = course.name,
                                    overline = listOf(course.hours, course.classroom)
                                        .filter(String::isNotBlank).joinToString(" · "),
                                    note = course.note(strings),
                                    titleLines = 3,
                                    noteLines = 5,
                                )
                            }
                        }
                    }
                    val service = current.serviceAvailable
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Tag(
                            strings.faceService,
                            color = when (service) {
                                true -> SemanticColors.current.success.foreground
                                false -> SemanticColors.current.warning.foreground
                                null -> muted
                            },
                        )
                        Text(
                            when (service) {
                                true -> strings.faceServiceReady
                                false -> strings.faceServiceUnavailable
                                null -> strings.faceServiceUnknown
                            },
                            color = muted,
                            style = DzhzTheme.type.small,
                        )
                    }
                }
                Text(strings.faceInstructions, style = DzhzTheme.type.small, color = muted)
            }
            // 预览失败时仍能进入学校的核验流程，不能据此断定用户无法签到。
            PillButton(strings.faceOpen, onOpen, Modifier.fillMaxWidth(), primary = true)
        }
    }
}

internal fun FaceCheckInCourse.note(strings: AttendanceStringsTable): String = buildList {
    val state = when (status) {
        FaceCheckInStatus.RECORDED -> strings.faceRecorded
        FaceCheckInStatus.NOT_REQUIRED -> strings.faceNotRequired
        FaceCheckInStatus.ENDED -> strings.faceEnded
        FaceCheckInStatus.UNKNOWN -> strings.faceUnknown
        FaceCheckInStatus.ENABLED -> strings.faceEnabled
        FaceCheckInStatus.DISABLED -> strings.faceDisabled
    }
    add(state)
    if (normalWindow.isNotBlank()) add(strings.faceNormalWindow(normalWindow))
    if (lateWindow.isNotBlank()) add(strings.faceLateWindow(lateWindow))
}.joinToString("\n")
