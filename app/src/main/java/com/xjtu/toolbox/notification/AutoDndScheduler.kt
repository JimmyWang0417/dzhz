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
import com.xjtu.toolbox.account.AccountContext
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
    private const val KEY_DEFER_UNTIL = "defer_until"
    private const val KEY_WINDOW_END = "schedule_end"
    private const val KEY_LIBRARY_OWNER = "library_owner"
    private const val KEY_VERIFY_AT = "verify_at"
    private const val VERIFY_MS = 5_000L
    private const val MARGIN_MS = 3 * 60_000L
    /** 亮屏最多延后一次；其他勿扰规则生效时也按此间隔复查。 */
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
    fun recordLibraryPresence(
        context: Context, inside: Boolean, nowMs: Long = System.currentTimeMillis(),
        owner: String? = AccountContext.activeAccountId,
    ): Boolean = synchronized(lock) {
        val p = prefs(context)
        val was = isLibraryInsideRecorded(context, owner) || (p.getBoolean(KEY_LIBRARY_INSIDE, false) && !p.contains(KEY_LIBRARY_OWNER))
        if (!was && !inside) return false
        p.edit {
            putBoolean(KEY_LIBRARY_INSIDE, inside)
            putString(KEY_LIBRARY_OWNER, owner)
            putLong(KEY_LIBRARY_CONFIRMED_AT, if (inside) nowMs else 0L)
        }
        return true
    }

    /** 记着「在馆」：兜底任务据此决定要不要顺带查一次预约。 */
    fun isLibraryInsideRecorded(context: Context, owner: String? = AccountContext.activeAccountId): Boolean = with(prefs(context)) {
        getBoolean(KEY_LIBRARY_INSIDE, false) && getString(KEY_LIBRARY_OWNER, null) == owner
    }

    /** 「在馆」这一条现在还作数吗；作数时返回它失效的时刻（过期或闭馆，取早的）。 */
    internal fun libraryInsideUntil(context: Context, nowMs: Long, owner: String?): Long? {
        val p = prefs(context)
        if (!isLibraryInsideRecorded(context, owner)) return null
        val confirmed = p.getLong(KEY_LIBRARY_CONFIRMED_AT, 0L)
        if (confirmed > nowMs) return null
        val stale = confirmed + LIBRARY_STALE_MS
        // 闭馆时间以确认当日为准，否则 22:50 的确认会在次日零点重新生效。
        val at = com.xjtu.toolbox.util.campusDateTimeOf(confirmed)
        val minuteOfDay = at.hour * 60 + at.minute
        val close = Math.floorDiv(confirmed, 60_000L) * 60_000L + (LIBRARY_CLOSE_MINUTE - minuteOfDay) * 60_000L
        return minOf(stale, close).takeIf { it > nowMs }
    }

    /** 旧版只有全局标志。需要本账号的新鲜入座事实佐证，且不能延长原来的有效期。 */
    fun migrateLibraryOwner(context: Context, owner: String, nowMs: Long) = synchronized(lock) {
        val p = prefs(context)
        if (!p.getBoolean(KEY_LIBRARY_INSIDE, false) || p.contains(KEY_LIBRARY_OWNER)) return@synchronized
        val fact = com.xjtu.toolbox.library.LibrarySeatStore.load(context, AccountContext.suffixFor(owner))
        if (fact == null || fact.status != "使用中" || nowMs - fact.at !in 0L until LIBRARY_STALE_MS) return@synchronized // l10n-ignore
        p.edit {
            putLong(KEY_LIBRARY_CONFIRMED_AT, minOf(fact.at, p.getLong(KEY_LIBRARY_CONFIRMED_AT, 0L)))
            putString(KEY_LIBRARY_OWNER, owner)
        }
    }

    /** 熄屏了：亮屏推迟中的那一次马上补切（进程活着时由 App 注册的熄屏广播调）。 */
    fun onScreenOff(context: Context) {
        if (prefs(context).getBoolean(KEY_DEFERRED, false)) DynamicScheduleScheduler.requestRefresh(context)
    }

    /**
     * 按今天的课表切勿扰；返回下一个切换时刻（没有则 null）。
     * 没开或没有授权时只做还原，不排闹钟。
     */
    fun apply(
        context: Context, items: List<DynamicScheduleItem>, nowMs: Long, owner: String? = AccountContext.activeAccountId,
    ): Long? = applyWindows(context, items.map { it.startAt to it.endAt }, nowMs, owner)

    fun applyWindows(
        context: Context, times: List<Pair<Long, Long>>, nowMs: Long, owner: String?,
    ): Long? = synchronized(lock) {
        val nm = manager(context)
        if (!isEnabled(context) || nm == null || !nm.isNotificationPolicyAccessGranted) {
            restore(context)
            return null
        }
        val p = prefs(context)
        val windows = times.map { (start, end) -> start - MARGIN_MS to end + MARGIN_MS }.toMutableList()
        libraryInsideUntil(context, nowMs, owner)?.let { windows += p.getLong(KEY_LIBRARY_CONFIRMED_AT, 0L) to it }
        val current = windows.filter { (start, end) -> nowMs in start until end }
        val boundary = windows.flatMap { listOf(it.first, it.second) }.filter { it > nowMs }.minOrNull()
        fun retry(at: Long) = minOf(boundary ?: Long.MAX_VALUE, at)

        val lastEnd = p.getLong(KEY_WINDOW_END, Long.MIN_VALUE)
        // 漏掉下课闹钟后，下一次不相连的课不能沿用上次的「已切换」或亮屏截止时间。
        if (current.isEmpty() || (lastEnd != Long.MIN_VALUE && current.none { it.first <= lastEnd })) {
            if (!endSchedule(context)) return retry(nowMs + SCREEN_ON_RETRY_MS)
        }
        if (current.isEmpty()) return boundary

        val end = current.maxOf { it.second }
        val deferUntil = p.getLong(KEY_DEFER_UNTIL, nowMs + SCREEN_ON_RETRY_MS)
        val defer = nowMs < deferUntil && owners(context).isEmpty() &&
            nm.currentInterruptionFilter in setOf(NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_UNKNOWN) &&
            context.getSystemService(PowerManager::class.java)?.isInteractive == true
        p.edit {
            putLong(KEY_WINDOW_END, end)
            putBoolean(KEY_DEFERRED, defer)
            putLong(KEY_DEFER_UNTIL, if (defer) deferUntil else nowMs)
        }
        if (defer) return retry(deferUntil)
        if (!setActive(context, COURSE_AND_LIBRARY, true, nowMs) || !p.getBoolean(KEY_APPLIED, false)) {
            return retry(nowMs + SCREEN_ON_RETRY_MS)
        }
        if (p.contains(KEY_VERIFY_AT)) return retry(p.getLong(KEY_VERIFY_AT, nowMs + VERIFY_MS))
        boundary
    }

    fun restore(context: Context) {
        synchronized(lock) { endSchedule(context) }
    }

    private fun endSchedule(context: Context): Boolean {
        prefs(context).edit {
            remove(KEY_DEFERRED)
            remove(KEY_DEFER_UNTIL)
            remove(KEY_WINDOW_END)
        }
        return setActive(context, COURSE_AND_LIBRARY, false)
    }

    /** 部分系统异步应用过滤器，收到已生效的广播后不再补写，尊重用户此后手动关闭。 */
    fun onFilterChanged(context: Context) = synchronized(lock) {
        val p = prefs(context)
        if (p.contains(KEY_VERIFY_AT) && manager(context)?.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
            p.edit { remove(KEY_VERIFY_AT) }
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
    private fun setActive(context: Context, owner: String, active: Boolean, nowMs: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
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
            // owners 只表示需求。进场时已有其他勿扰或系统暂时返回 UNKNOWN，仍需等它恢复 ALL。
            if (!active || next.isEmpty()) {
                if (next != owners) p.edit { putStringSet(KEY_OWNERS, next) }
                return true
            }
            val previous = nm.currentInterruptionFilter
            val applied = p.getBoolean(KEY_APPLIED, false)
            if (applied) {
                if (next != owners) p.edit { putStringSet(KEY_OWNERS, next) }
                if (!p.contains(KEY_VERIFY_AT)) return true
                if (previous == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
                    p.edit { remove(KEY_VERIFY_AT) }
                    return true
                }
                if (nowMs < p.getLong(KEY_VERIFY_AT, 0L)) return true
                if (previous != NotificationManager.INTERRUPTION_FILTER_ALL) {
                    p.edit { putLong(KEY_VERIFY_AT, nowMs + SCREEN_ON_RETRY_MS) }
                    return true
                }
                // 只给首次未观测到切换的请求补一次。已生效后用户手动关掉，绝不反复抢开。
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                p.edit { remove(KEY_VERIFY_AT) }
                return true
            }
            if (previous != NotificationManager.INTERRUPTION_FILTER_ALL) {
                if (next != owners) p.edit { putStringSet(KEY_OWNERS, next) }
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
                if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
                    p.edit { putLong(KEY_VERIFY_AT, nowMs + VERIFY_MS) }
                }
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
        remove(KEY_VERIFY_AT)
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
