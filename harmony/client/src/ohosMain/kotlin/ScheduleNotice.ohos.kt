package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.notification.DYNAMIC_SCHEDULE_NOTIFICATION_ID
import com.xjtu.toolbox.notification.DynamicScheduleNotice
import com.xjtu.toolbox.notification.DynamicSchedulePreferences
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val noticeId = DYNAMIC_SCHEDULE_NOTIFICATION_ID.toString()

internal class ScheduleNotifications {
    private val preferences = DynamicSchedulePreferences()
    var enabled by mutableStateOf(preferences.enabled)
        private set
    var walkHint by mutableStateOf(preferences.walkHint)
        private set
    var access by mutableStateOf("")
        private set
    private var inPermissionRequest by mutableStateOf(false)

    suspend fun changeEnabled(value: Boolean) {
        if (inPermissionRequest) return
        if (value && access != "enabled") {
            inPermissionRequest = true
            try {
                access = Host.call("scheduleNoticePermission", "")
            } catch (_: HostError) {
                access = "disabled"
            } finally {
                inPermissionRequest = false
            }
            if (access != "enabled") {
                showBriefMessage("未授予通知权限，动态通知未开启")
                return
            }
        }
        preferences.enabled = value
        enabled = value
    }

    fun changeWalkHint(value: Boolean) {
        preferences.walkHint = value
        walkHint = value
    }

    suspend fun refreshAccess(): Boolean {
        return try {
            access = Host.call("scheduleNoticeStatus", "")
            access == "enabled"
        } catch (_: HostError) {
            access = "disabled"
            false
        }
    }

    suspend fun openSettings() {
        try {
            access = Host.call("scheduleNoticeSettings", "")
        } catch (_: HostError) {
            showBriefMessage("无法打开系统设置，请在应用信息中调整")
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
}
