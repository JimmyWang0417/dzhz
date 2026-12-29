package com.xjtu.toolbox.plugin

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.edit
import com.xjtu.toolbox.XjtuApp
import com.xjtu.toolbox.notification.AutoDndScheduler
import com.xjtu.toolbox.notification.scheduleIdleWakeup
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.RequestCodes
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
internal data class PluginTimer(
    val pluginId: String,
    val versionCode: Int,
    val installedAt: Long,
    val endsAtMs: Long,
    val focusDnd: Boolean,
) {
    fun belongsTo(record: PluginRecord): Boolean =
        record.enabled && record.manifest.type == "dex" && record.id == pluginId &&
            record.versionCode == versionCode && record.installedAt == installedAt
}

/**
 * 宿主只记录到期时刻和勿扰请求。具体计时状态归插件自己。
 * PluginManager 持有记录锁调用写入和重排，确保旧实例停用后无法重新排程。
 */
internal class PluginTimers(private val context: Context) {
    private val prefs get() = context.getSharedPreferences("plugin_timers", Context.MODE_PRIVATE)

    fun schedule(record: PluginRecord, endsAtMs: Long, focusDnd: Boolean): Boolean {
        if (endsAtMs <= System.currentTimeMillis()) return false
        val timer = PluginTimer(record.id, record.versionCode, record.installedAt, endsAtMs, focusDnd)
        val encoded = AppJson.encodeToString(PluginTimer.serializer(), timer)
        return write(record.id, encoded)
    }

    fun cancel(pluginId: String): Boolean = write(pluginId, null)

    private fun write(pluginId: String, value: String?): Boolean {
        val previous = prefs.getString(pluginId, null)
        val edit = prefs.edit()
        if (edit.putString(pluginId, value).commit()) return true
        prefs.edit { putString(pluginId, previous) }
        return false
    }

    /**
     * 恢复系统闹钟、收回失效的勿扰并取出到期项。变更插件注册表时保留其他插件的到期项，
     * 由闹钟或前台恢复路径分发。先落盘消费，再执行第三方回调，避免重复发送通知。
     */
    fun reconcile(
        records: List<PluginRecord>,
        consumeDue: Boolean,
        now: Long = System.currentTimeMillis(),
    ): List<PluginTimer> {
        val all = prefs.all
        val timers = all.mapNotNull { (key, value) ->
            val encoded = value as? String ?: return@mapNotNull null
            runCatching { AppJson.decodeFromString(PluginTimer.serializer(), encoded) }.getOrNull()
                ?.takeIf { it.pluginId == key }
        }.filter { timer ->
            records.any { timer.belongsTo(it) && PluginRegistry.apkFile(context, it).isFile }
        }
        val due = if (consumeDue) timers.filter { it.endsAtMs <= now } else emptyList()
        val pending = timers - due.toSet()
        val obsolete = all.keys - pending.mapTo(HashSet()) { it.pluginId }
        if (obsolete.isNotEmpty()) {
            val edit = prefs.edit()
            obsolete.forEach(edit::remove)
            if (!edit.commit()) {
                // commit 失败也会更新 SharedPreferences 的内存。恢复有效的到期项供下次分发。
                prefs.edit {
                    due.forEach { timer -> putString(timer.pluginId, all[timer.pluginId] as String) }
                }
                syncSystem(timers, now, retry = true)
                return emptyList()
            }
        }
        syncSystem(pending, now)
        return due
    }

    private fun syncSystem(pending: List<PluginTimer>, now: Long, retry: Boolean = false) {
        val focus = pending.any { it.focusDnd && it.endsAtMs > now }
        val released = focus || AutoDndScheduler.setPluginTimerActive(context, false)
        val alarm = PendingIntent.getBroadcast(
            context, RequestCodes.PLUGIN_TIMER_ALARM,
            Intent(context, PluginTimerReceiver::class.java).setAction(PluginTimerReceiver.ACTION_TIMER),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val next = pending.asSequence().map { it.endsAtMs }.filter { !retry || it > now }.minOrNull()
        val retryAt = now + 60_000L
        val wakeAt = when {
            retry || !released -> minOf(next ?: retryAt, retryAt)
            else -> next
        }
        if (wakeAt == null) context.getSystemService(AlarmManager::class.java)?.cancel(alarm)
        else scheduleIdleWakeup(context, maxOf(wakeAt, now), alarm)

        if (focus && !AutoDndScheduler.setPluginTimerActive(context, true) &&
            (wakeAt == null || wakeAt > retryAt)
        ) {
            scheduleIdleWakeup(context, retryAt, alarm)
        }
    }
}

class PluginTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(
                ACTION_TIMER, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            )) return
        val result = goAsync()
        val app = context.applicationContext as XjtuApp
        app.applicationScope.launch {
            try {
                PluginManager.get(app).refreshTimers()
            } catch (e: Exception) {
                Log.w("PluginTimer", "恢复插件排程失败", e) // l10n-ignore
            } finally {
                result.finish()
            }
        }
    }

    internal companion object {
        const val ACTION_TIMER = "com.xjtu.toolbox.PLUGIN_TIMER"
    }
}
