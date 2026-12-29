package com.xjtu.toolbox.notification

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import com.xjtu.toolbox.schedule.AutoDndAccess

/**
 * 自动勿扰：上课（课前、课后各留 3 分钟）和在图书馆入座（预约状态「使用中」）时把系统勿扰切到「仅优先」，
 * 课程、图书馆与插件计时共用勿扰控制，所有场景都结束时还原。只还原本应用切过的那一次：用户中途手动改过勿扰，就不去动它。
 * 排程挂在 [DynamicScheduleScheduler.refresh] 里，与通知共用同一个精确闹钟。
 *
 * Android 15 起（targetSdk ≥ 35）应用改不了全局勿扰：[NotificationManager.setInterruptionFilter]
 * 只是开关系统给本应用建的那条「隐式勿扰规则」。所以在新系统上还原时一律传 ALL 关掉自己那条规则，
 * 不能照旧把记下的过滤级别写回去——用户上课前本来就开着勿扰时，记下的是 PRIORITY，
 * 写回去等于把本应用的规则又打开一次，下课后勿扰就一直关不掉。
 */
internal object AutoDndScheduler {
    private const val PREFS = "auto_dnd"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PROMPT_DISMISSED = "prompt_dismissed"
    private const val KEY_APPLIED = "applied"
    private const val KEY_SAVED_FILTER = "saved_filter"
    /** 本应用是否真的把勿扰切了上去：只是记账（勿扰本来就是开的）时不能在窗口结束时动过滤器。 */
    private const val KEY_SWITCHED = "switched"
    private const val KEY_OWNERS = "owners"
    private const val COURSE_AND_LIBRARY = "schedule"
    private const val PLUGIN_TIMERS = "plugin_timers"
    private val lock = Any()
    private const val KEY_LIBRARY_INSIDE = "library_inside"
    /** 最近一次确认「人在馆里」的时刻：过了 [LIBRARY_STALE_MS] 没再确认就不算数。 */
    private const val KEY_LIBRARY_CONFIRMED_AT = "library_confirmed_at"
    /** 亮屏推迟中：熄屏时要立刻补切（见 [onScreenOff]）。 */
    private const val KEY_DEFERRED = "deferred_for_screen"
    private const val MARGIN_MS = 3 * 60_000L
    /** 亮屏暂不切勿扰时，隔多久复查一次；进程活着时熄屏会立刻补切，这只是兜底。 */
    private const val SCREEN_ON_RETRY_MS = 2 * 60_000L
    /**
     * 「在馆」的确认有效期。入座后人可能直接刷闸机走了、再没打开 App：兜底任务每 30 分钟查一次预约续期，
     * 查不到（断网、掉登录）就在这之后还原，不让勿扰一直开到第二天。
     */
    internal const val LIBRARY_STALE_MS = 90 * 60_000L
    /** 闭馆时刻（校园时间，分钟）：过了这个点「在馆」一律不算。 */
    private const val LIBRARY_CLOSE_MINUTE = 23 * 60

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun hasAccess(context: Context): Boolean = manager(context)?.isNotificationPolicyAccessGranted == true

    fun isPromptDismissed(context: Context): Boolean = prefs(context).getBoolean(KEY_PROMPT_DISMISSED, false)

    fun dismissPrompt(context: Context) {
        prefs(context).edit().putBoolean(KEY_PROMPT_DISMISSED, true).apply()
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (!enabled) restore(context)
    }

    /**
     * 图书馆预约状态查到一次就记一笔（入座 = 「使用中」，暂离、离馆都不算）。在馆时每次确认都续期，
     * 状态变了或续期时返回 true，调用方据此刷新勿扰并重排下一个边界。
     */
    fun recordLibraryPresence(context: Context, inside: Boolean, nowMs: Long = System.currentTimeMillis()): Boolean {
        val p = prefs(context)
        val was = p.getBoolean(KEY_LIBRARY_INSIDE, false)
        if (!was && !inside) return false
        p.edit().putBoolean(KEY_LIBRARY_INSIDE, inside).putLong(KEY_LIBRARY_CONFIRMED_AT, if (inside) nowMs else 0L).apply()
        return true
    }

    /** 记着「在馆」：兜底任务据此决定要不要顺带查一次预约。 */
    fun isLibraryInsideRecorded(context: Context): Boolean = prefs(context).getBoolean(KEY_LIBRARY_INSIDE, false)

    /** 「在馆」这一条现在还作数吗；作数时返回它失效的时刻（过期或闭馆，取早的）。 */
    private fun libraryInsideUntil(context: Context, nowMs: Long): Long? {
        val p = prefs(context)
        if (!p.getBoolean(KEY_LIBRARY_INSIDE, false)) return null
        val stale = p.getLong(KEY_LIBRARY_CONFIRMED_AT, 0L) + LIBRARY_STALE_MS
        val at = com.xjtu.toolbox.util.campusDateTimeOf(nowMs)
        val minuteOfDay = at.hour * 60 + at.minute
        val close = nowMs + (LIBRARY_CLOSE_MINUTE - minuteOfDay) * 60_000L - at.second * 1000L
        return minOf(stale, close).takeIf { it > nowMs }
    }

    /** 熄屏了：亮屏推迟中的那一次马上补切（进程活着时由 App 注册的熄屏广播调）。 */
    fun onScreenOff(context: Context) {
        if (prefs(context).getBoolean(KEY_DEFERRED, false)) DynamicScheduleScheduler.requestRefresh(context)
    }

    /**
     * 按今天的课表切勿扰；返回下一个切换时刻（没有则 null）。
     * 没开或没有授权时只做还原，不排闹钟。
     */
    fun apply(context: Context, items: List<DynamicScheduleItem>, nowMs: Long): Long? {
        val windows = items.map { it.startAt - MARGIN_MS to it.endAt + MARGIN_MS }
        val p = prefs(context)
        val libraryUntil = libraryInsideUntil(context, nowMs)
        val inside = windows.any { nowMs in it.first until it.second } || libraryUntil != null
        synchronized(lock) {
            val nm = manager(context)
            if (!isEnabled(context) || nm == null || !nm.isNotificationPolicyAccessGranted) {
                restore(context)
                return null
            }
            val filter = nm.currentInterruptionFilter
            // 保留课表/图书馆的亮屏推迟，避免用户返座签到时眼前的通知消失（#794）。
            val defer = inside && owners(context).isEmpty() &&
                filter in setOf(NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_UNKNOWN) &&
                context.getSystemService(PowerManager::class.java)?.isInteractive == true
            p.edit { putBoolean(KEY_DEFERRED, defer) }
            if (defer) return nowMs + SCREEN_ON_RETRY_MS
            if (!setActive(context, COURSE_AND_LIBRARY, inside)) return nowMs + SCREEN_ON_RETRY_MS
        }
        // 同时考虑课表边界和「在馆」确认的失效时刻。
        return (windows.flatMap { listOf(it.first, it.second) } + listOfNotNull(libraryUntil))
            .filter { it > nowMs }.minOrNull()
    }

    fun restore(context: Context) {
        synchronized(lock) {
            prefs(context).edit { remove(KEY_DEFERRED) }
            setActive(context, COURSE_AND_LIBRARY, false)
        }
    }

    private fun owners(context: Context): Set<String> {
        val p = prefs(context)
        // 升级前只有课程和图书馆共用的 applied 标记。
        return p.getStringSet(KEY_OWNERS, null)
            ?: if (p.getBoolean(KEY_APPLIED, false)) setOf(COURSE_AND_LIBRARY) else emptySet()
    }


    fun setPluginTimerActive(context: Context, active: Boolean) = setActive(context, PLUGIN_TIMERS, active)

    /** 两个功能共享勿扰。最后一方退出时，只恢复应用自己的修改。 */
    private fun setActive(context: Context, owner: String, active: Boolean): Boolean = synchronized(lock) {
        val p = prefs(context)
        val owners = owners(context)
        val nm = manager(context)
        val granted = nm?.isNotificationPolicyAccessGranted == true
        val next = if (!active) owners - owner else if (granted) owners + owner else owners
        if (nm == null || !granted) {
            if (!active) p.edit {
                putStringSet(KEY_OWNERS, next)
                if (next.isEmpty()) clearApplied()
            }
            return true
        }

        try {
            // 没有剩余请求时结束旧会话。新请求不能继承已经失效的 applied。
            if (p.getBoolean(KEY_APPLIED, false) && (owners.isEmpty() || next.isEmpty())) {
                restoreFilter(nm, p)
                p.edit {
                    putStringSet(KEY_OWNERS, if (next.isEmpty()) next else owners)
                    clearApplied()
                }
            }
            if (next == owners) return true
            val previous = nm.currentInterruptionFilter
            val shouldApply = owners.isEmpty() && next.isNotEmpty() &&
                previous == NotificationManager.INTERRUPTION_FILTER_ALL
            if (!shouldApply) {
                p.edit { putStringSet(KEY_OWNERS, next) }
                return true
            }

            val edit = p.edit().putStringSet(KEY_OWNERS, next)
                .putInt(KEY_SAVED_FILTER, previous).putBoolean(KEY_APPLIED, true).putBoolean(KEY_SWITCHED, true)
            if (!edit.commit()) {
                // 即使落盘失败，内存也已更新。恢复旧状态，调用方可重排。
                rollbackApply(p, owners)
                return false
            }
            try {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            } catch (e: SecurityException) {
                rollbackApply(p, owners)
                throw e
            }
            true
        } catch (e: SecurityException) {
            if (!active && next != owners) p.edit { putStringSet(KEY_OWNERS, next) }
            Log.w("AutoDnd", "无法切换系统勿扰", e) // l10n-ignore
            false
        }
    }

    private fun restoreFilter(nm: NotificationManager, p: SharedPreferences) {
        if (!p.getBoolean(KEY_SWITCHED, p.contains(KEY_SAVED_FILTER))) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // 只关闭本应用的隐式规则。
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        } else if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
            nm.setInterruptionFilter(p.getInt(KEY_SAVED_FILTER, NotificationManager.INTERRUPTION_FILTER_ALL))
        }
    }

    private fun rollbackApply(p: SharedPreferences, owners: Set<String>) {
        p.edit {
            putStringSet(KEY_OWNERS, owners)
            clearApplied()
        }
    }

    private fun SharedPreferences.Editor.clearApplied() {
        remove(KEY_APPLIED)
        remove(KEY_SWITCHED)
        remove(KEY_SAVED_FILTER)
    }
}

/** 日程页用的那一格：开关状态、授权引导与首次提示。 */
internal class AndroidAutoDnd(private val context: Context) : AutoDndAccess {
    override val enabled: Boolean get() = AutoDndScheduler.isEnabled(context)
    override val granted: Boolean get() = AutoDndScheduler.hasAccess(context)
    override fun shouldPrompt(): Boolean = !enabled && !AutoDndScheduler.isPromptDismissed(context)
    override fun dismissPrompt() = AutoDndScheduler.dismissPrompt(context)

    override fun setEnabled(on: Boolean) {
        AutoDndScheduler.setEnabled(context, on)
        DynamicScheduleScheduler.requestRefresh(context)
    }

    override fun openAccessSettings() {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
