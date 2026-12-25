package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.notification.DYNAMIC_SCHEDULE_NOTIFICATION_ID
import com.xjtu.toolbox.notification.DynamicScheduleNotice
import com.xjtu.toolbox.notification.DynamicSchedulePreferences
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.settings.DynamicScheduleControls
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val noticeId = DYNAMIC_SCHEDULE_NOTIFICATION_ID.toString()

internal class ScheduleNotifications {
    private val preferences = DynamicSchedulePreferences()
    val controls = DynamicScheduleControls(
        enabled = preferences.enabled,
        walkHint = preferences.walkHint,
        saveEnabled = { preferences.enabled = it },
        saveWalkHint = { preferences.walkHint = it },
    )
    var access by mutableStateOf("")
        private set

    // 系统设置可能以面板形式返回，没有新的 ON_RESUME。即便状态相同也要重新检查一次。
    var settingsRevision by mutableStateOf(0L)
        private set

    suspend fun requestPermission(): Boolean? {
        val result = try {
            Host.call("scheduleNoticePermission", "")
        } catch (_: HostError) {
            showBriefMessage("无法申请通知权限，请稍后重试")
            return null
        }
        if (result.isEmpty()) return null
        access = result
        // Discard any status query started before the permission prompt returned.
        settingsRevision++
        return when (result) {
            "enabled" -> true
            "disabled" -> false
            else -> null
        }
    }

    suspend fun refreshAccess(): Boolean {
        val revision = settingsRevision
        val result = try {
            Host.call("scheduleNoticeStatus", "")
        } catch (_: HostError) {
            "disabled"
        }
        if (revision == settingsRevision) access = result
        return access == "enabled"
    }

    suspend fun openSettings() {
        try {
            val result = Host.call("scheduleNoticeSettings", "")
            if (result.isNotEmpty()) {
                access = result
                settingsRevision++
            }
        } catch (_: HostError) {
            showBriefMessage("无法打开系统设置，请在应用信息中调整")
        }
    }

    suspend fun openSceneSettings() {
        try {
            Host.call("openSceneSettings", "")
        } catch (_: HostError) {
            showBriefMessage("无法打开系统情景模式设置，请手动前往设置 → 情景模式")
        }
    }

    suspend fun show(notice: DynamicScheduleNotice?, clickUri: String, current: (() -> Boolean)?) {
        val guardedEnqueue: ((() -> Unit) -> Unit)? = if (current == null) null else { enqueue ->
            mobileAccounts.withIdentityLock { if (current()) enqueue() }
        }
        try {
            if (notice == null) {
                Host.call("scheduleNoticeCancel", noticeId, enqueueWith = guardedEnqueue)
            } else {
                val fields = Json.encodeToJsonElement(notice) as JsonObject
                val payload = buildJsonObject {
                    fields.forEach { (key, value) -> put(key, value) }
                    put("clickUri", clickUri)
                }
                Host.call("scheduleNoticePublish", noticeId, payload.toString(), enqueueWith = guardedEnqueue)
            }
        } catch (_: HostError) {
            // The platform can reject publication or lose permission between checking and publishing.
            mobileAccounts.withIdentityLock {
                if (current?.invoke() != false) Host.post("scheduleNoticeCancel", noticeId)
            }
        }
    }

    suspend fun syncProxyReminders(
        events: List<ScheduleProxyReminderPlan.ScheduleProxyEvent>,
        nowMs: Long,
        enabled: Boolean,
        current: (() -> Boolean)?,
    ) {
        val guardedEnqueue: ((() -> Unit) -> Unit)? = if (current == null) null else { enqueue ->
            mobileAccounts.withIdentityLock { if (current()) enqueue() }
        }
        val payload = if (!enabled) "[]" else {
            ScheduleProxyReminderPlan.encodeProxyReminders(
                ScheduleProxyReminderPlan.planProxyReminders(events, nowMs),
            )
        }
        try {
            Host.call("scheduleProxyReminderSync", "", payload, enqueueWith = guardedEnqueue)
        } catch (_: HostError) {
            // Transient failures retry on next foreground or schedule revision without dropping live timers.
        }
    }
}
