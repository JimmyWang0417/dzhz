package com.xjtu.toolbox.attendance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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

/** 学校手机页的课程和通用签到都在首页内切换。系统浏览器自行登录，不传账号或会话。 */
fun interface FaceCheckInLauncher {
    fun open(onLaunched: () -> Unit)
}

fun faceCheckInLauncher(
    accountType: AccountType?,
    openInBrowser: (String, () -> Unit) -> Unit,
): FaceCheckInLauncher? {
    if (accountType != AccountType.UNDERGRADUATE) return null
    return FaceCheckInLauncher { onLaunched ->
        openInBrowser("https://bk-kq.xjtu.edu.cn/studenth5/student/home", onLaunched)
    }
}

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
    LaunchedEffect(show, source) {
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
                Text(strings.faceInstructions, style = DzhzTheme.type.small, color = muted)
                val current = info
                if (current == null) {
                    Text(strings.faceLoading, style = DzhzTheme.type.small, color = muted)
                } else {
                    SolidCard(Modifier.fillMaxWidth()) {
                        ListRow(
                            strings.faceService,
                            note = when (current.serviceAvailable) {
                                true -> strings.faceServiceReady
                                false -> strings.faceServiceUnavailable
                                null -> strings.faceServiceUnknown
                            },
                        )
                    }
                    Text(strings.faceToday, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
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
                                    noteLines = 4,
                                )
                            }
                        }
                    }
                }
            }
            // 首页没有直达某节课的 URL；预览失败或单课未开放时仍能进入学校的服务页。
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
