package com.xjtu.toolbox.agent

import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.notification.AppNotificationChannels
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import com.xjtu.toolbox.app.l10n.AppStrings

private const val TARGETS = "targets"
private val Context.studyPrefs get() = getSharedPreferences("pidai_study", Context.MODE_PRIVATE)

// 旧版跨端恢复可能把集合写成字符串。只在读取时兼容，不覆盖同时到来的同步结果。
internal fun Context.studyTargets(): Set<String> = when (val raw = studyPrefs.all[TARGETS]) {
    is Set<*> -> raw.filterIsInstance<String>().filterNot { it.isBlank() }.toSet()
    is String -> raw.split(',', '\u0000').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    else -> emptySet()
}

internal fun Context.studyAccess(experimental: Boolean): StudyAccess {
    val notifications = getSystemService(NotificationManager::class.java)
    if (notifications?.areNotificationsEnabled() != true ||
        notifications.getNotificationChannel(AppNotificationChannels.CHANNEL_STUDY)?.importance == NotificationManager.IMPORTANCE_NONE
    ) return StudyAccess.NOTIFICATIONS
    if (experimental) {
        if (!StudyAccessibilityService.connected) return StudyAccess.ACCESSIBILITY
    } else {
        val mode = getSystemService(AppOpsManager::class.java)?.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName,
        )
        if (mode != AppOpsManager.MODE_ALLOWED) return StudyAccess.USAGE
    }
    if (!Settings.canDrawOverlays(this)) return StudyAccess.OVERLAY
    return StudyAccess.READY
}

/** 各应用近 7 天在前台的分钟数；没有使用情况访问权限时是空的。 */
private fun Context.recentUsageMinutes(): Map<String, Int> {
    val now = System.currentTimeMillis()
    val start = LocalDate.now().minusDays(6).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    // 按天取再自己加：系统自动合并时可能用按周的统计，会把更早的也算进来
    return getSystemService(UsageStatsManager::class.java)
        ?.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now).orEmpty()
        .filter { it.firstTimeStamp >= start }
        .groupBy { it.packageName }
        .mapValues { (_, days) -> TimeUnit.MILLISECONDS.toMinutes(days.sumOf { it.totalTimeInForeground }).toInt() }
}

@Composable
internal fun StudyPreferences() {
    val context = LocalContext.current
    val active = StudyReminderService.activeTargets
    val running = active != null
    var selection by remember(running) { mutableStateOf(context.studyTargets()) }
    // 用本次绘制的快照启动，不能在异步处理点击时换成另一份名单。
    val selected = active ?: selection
    // 仅本次设置页内选择。恢复名单、重启进程或系统服务已连接都不能替用户开启实验模式。
    var experimental by remember(running) { mutableStateOf(running && StudyReminderService.usingAccessibility) }
    var revision by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        selection = context.studyTargets()
        revision++
    }
    val access = remember(revision, selected, experimental, StudyAccessibilityService.connected) {
        if (selected.isEmpty()) StudyAccess.READY else context.studyAccess(experimental)
    }
    StudyReminderPanel(
        running, access, selected,
        loadApps = {
            withContext(Dispatchers.IO) {
                val pm = context.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val usage = context.recentUsageMinutes()
                val apps = runCatching {
                    pm.queryIntentActivities(intent, 0).mapNotNull {
                        val id = it.activityInfo.packageName
                        if (id == context.packageName) null else StudyApp(id, it.loadLabel(pm).toString(), usage[id] ?: 0)
                    }
                }.getOrDefault(emptyList())
                // 卸载后仍可从选择里移除。
                (apps + selected.map { StudyApp(it, it) }).distinctBy { it.id }
                    .sortedWith(compareBy({ it.id !in selected }, { -it.minutes }, { it.name }))
            }
        },
        loadIcon = { id ->
            withContext(Dispatchers.IO) {
                val size = (36 * context.resources.displayMetrics.density).toInt()
                runCatching { context.packageManager.getApplicationIcon(id).toBitmap(size, size).asImageBitmap() }.getOrNull()
            }
        },
        saveSelection = {
            context.studyPrefs.edit().putStringSet(TARGETS, it).apply()
            selection = it.toSet()
        },
        onAction = {
            val service = Intent(context, StudyReminderService::class.java)
            runCatching {
                if (running) context.stopService(service)
                else if (context.studyTargets() != selected) {
                    selection = context.studyTargets()
                    showBriefMessage(AppStrings.current.agentStudyAppsChanged)
                } else when (context.studyAccess(experimental)) {
                    StudyAccess.NOTIFICATIONS -> {
                        val manager = context.getSystemService(NotificationManager::class.java)
                        val settings = if (manager?.areNotificationsEnabled() == true) {
                            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_CHANNEL_ID, AppNotificationChannels.CHANNEL_STUDY)
                        } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        context.startActivity(settings.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }
                    StudyAccess.ACCESSIBILITY -> context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    StudyAccess.USAGE -> context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    StudyAccess.OVERLAY -> context.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                    )
                    StudyAccess.READY -> context.startService(
                        service.putExtra(StudyReminderService.EXTRA_ACCESSIBILITY, experimental)
                            .putStringArrayListExtra(StudyReminderService.EXTRA_TARGETS, ArrayList(selected)),
                    )
                }
            }.onFailure { showBriefMessage(AppStrings.current.agentStudyOpFailed) }
        },
        experimental = experimental,
        onExperimentalChange = { if (!StudyReminderService.running) experimental = it },
    )
}
