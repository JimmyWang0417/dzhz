package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.platform.showFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.xjtu.toolbox.notification.ReminderKind
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference

internal class BackgroundCheckRow(
    val kind: ReminderKind,
    private val summary: () -> String,
    val icon: ImageVector,
    val color: Color,
) {
    fun summaryFor(separateLmsChannels: Boolean): String =
        if (kind == ReminderKind.LMS_MESSAGE && separateLmsChannels)
            SettingsStrings.current.noticeLmsMessageWithChannels
        else summary()
}

internal val mobileBackgroundChecks = listOf(
    BackgroundCheckRow(ReminderKind.LIBRARY, { SettingsStrings.current.settingsRemindLibraryDesc }, Icons.Default.EventSeat, SettingsColors.Teal),
    BackgroundCheckRow(ReminderKind.SCHEDULE, { SettingsStrings.current.settingsRemindScheduleDesc }, Icons.Default.CalendarMonth, SettingsColors.Blue),
    BackgroundCheckRow(ReminderKind.SWIPE, { SettingsStrings.current.mobileBackgroundCheckPreferencesRemindMeNoCardSwipe }, Icons.Default.Notifications, SettingsColors.Green),
    BackgroundCheckRow(ReminderKind.LMS, { SettingsStrings.current.settingsRemindLmsDueDesc }, Icons.AutoMirrored.Filled.Assignment, SettingsColors.Indigo),
    BackgroundCheckRow(ReminderKind.LMS_MESSAGE, { SettingsStrings.current.noticeLmsMessageSummary }, Icons.Default.Notifications, SettingsColors.Indigo),
    BackgroundCheckRow(ReminderKind.GRADE, { SettingsStrings.current.settingsRemindGradeDesc }, Icons.Default.Star, SettingsColors.Purple),
    BackgroundCheckRow(ReminderKind.CAMPUS_CARD, { SettingsStrings.current.settingsRemindCardDesc }, Icons.Default.CreditCard, SettingsColors.Orange),
)

val mobileBackgroundCheckKinds: List<ReminderKind> = mobileBackgroundChecks.map { it.kind }

/** 开关只反映宿主已提交的状态。权限请求、落盘和排程交给宿主，社区收纳与本地待办不走这里。 */
@Composable
fun MobileBackgroundCheckPreferences(
    checked: (ReminderKind) -> Boolean,
    onCheckedChange: (ReminderKind, Boolean) -> Unit,
    permissionLauncher: @Composable ((Boolean) -> Unit) -> () -> Unit,
    separateLmsChannels: Boolean = false,
    ready: Boolean = true,
    restoresPermissionResult: Boolean = true,
    afterLmsDue: @Composable () -> Unit = {},
) {
    // Only launchers that restore a pending result may restore a disabled switch.
    var pending by if (restoresPermissionResult) rememberSaveable { mutableStateOf<String?>(null) }
        else remember { mutableStateOf<String?>(null) }
    // A host that failed to deliver a permission result must not leave every row locked.
    var resumeRevision by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (pending != null) resumeRevision++
    }
    LaunchedEffect(pending, resumeRevision) {
        if (pending == null) return@LaunchedEffect
        delay(if (resumeRevision > 0) 1_500L else 60_000L)
        pending = null
        showFailure(SettingsStrings.current.notificationPermissionInterrupted)
    }
    val request = permissionLauncher { granted ->
        val kind = mobileBackgroundCheckKinds.firstOrNull { it.key == pending }
        pending = null
        if (kind != null) {
            onCheckedChange(kind, true)
            if (!granted) com.xjtu.toolbox.platform.showBriefMessage(SettingsStrings.current.settingsNoNotifPermRemind)
        }
    }
    SmallTitle(SettingsStrings.current.settingsGroupBgRemind)
    SettingsCard {
        mobileBackgroundChecks.forEach { row ->
            SwitchPreference(
                title = row.kind.title,
                enabled = ready && pending == null,
                loading = pending == row.kind.key,
                summary = row.summaryFor(separateLmsChannels),
                checked = checked(row.kind),
                startAction = { SettingsIcon(row.icon, row.color) },
                onCheckedChange = { enabled ->
                    if (!enabled) onCheckedChange(row.kind, false)
                    else if (pending == null) {
                        resumeRevision = 0
                        pending = row.kind.key
                        try {
                            request()
                        } catch (cancelled: CancellationException) {
                            pending = null
                            throw cancelled
                        } catch (_: Exception) {
                            pending = null
                            showFailure(SettingsStrings.current.notificationPermissionInterrupted)
                        }
                    }
                },
            )
            if (row.kind == ReminderKind.LMS) afterLmsDue()
        }
    }
}
