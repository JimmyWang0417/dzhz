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
import com.xjtu.toolbox.library.LibrarySeatStore
import com.xjtu.toolbox.schedule.AutoDndAccess

/**
 * 自动勿扰：上课（课前、课后各留 3 分钟）和在图书馆入座（预约状态「使用中」）时把系统勿扰切到「仅优先」，
 * 课程、图书馆与插件计时共用一次会话，所有请求都离开时还原。
 *
 * 该不该切、什么时候再看由 [DndSession] 判断，在馆的有效期由 [AutoQuietPolicy] 判断；
 * 这里只负责读写状态、调用系统接口。排程挂在 [DynamicScheduleScheduler.refresh] 里，与通知共用同一个精确闹钟。
 *
 * Android 15 起（targetSdk ≥ 35）应用改不了全局勿扰：[NotificationManager.setInterruptionFilter]
 * 只是开关系统给本应用建的那条「隐式勿扰规则」。所以在新系统上还原时一律传 ALL 关掉自己那条规则，
 * 不能把记下的过滤级别写回去，否则等于又打开一次，下课后勿扰就一直关不掉。
 */
internal object AutoDndScheduler {
    private const val PREFS = "auto_dnd"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PROMPT_DISMISSED = "prompt_dismissed"

    // ── 会话（[DndSession]）──
    private const val KEY_OWNERS = "owners"
    private const val KEY_APPLIED = "applied"
    /** 旧版本里「只记账、没真切」是 applied 而不 switched，读的时候要两个都看。 */
    private const val KEY_SWITCHED = "switched"
    /** 只有旧版本会写；还原 Android 14 及以下时用。 */
    private const val KEY_SAVED_FILTER = "saved_filter"
    private const val KEY_SCHEDULE_END = "schedule_end"
    private const val KEY_DEFER_UNTIL = "defer_until"
    private const val KEY_VERIFY_AT = "verify_at"
    private const val KEY_OTHER_DND = "other_dnd"
    private const val KEY_DECLINED = "declined"

    // ── 最近一次查到的「在馆」──
    private const val KEY_LIBRARY_INSIDE = "library_inside"
    private const val KEY_LIBRARY_OWNER = "library_owner"
    private const val KEY_LIBRARY_CONFIRMED_AT = "library_confirmed_at"
    private const val KEY_LIBRARY_ATTEMPTED_AT = "library_attempted_at"
    internal const val LIBRARY_STALE_MS = AutoQuietPolicy.LIBRARY_STALE_MS

    private val lock = Any()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    private fun grantedManager(context: Context) = manager(context)?.takeIf { it.isNotificationPolicyAccessGranted }
    private fun isScreenOn(context: Context) =
        context.getSystemService(PowerManager::class.java)?.isInteractive == true

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun hasAccess(context: Context): Boolean = grantedManager(context) != null

    fun isPromptDismissed(context: Context): Boolean = prefs(context).getBoolean(KEY_PROMPT_DISMISSED, false)

    fun dismissPrompt(context: Context) {
        prefs(context).edit().putBoolean(KEY_PROMPT_DISMISSED, true).apply()
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (!enabled) restore(context)
    }

    // ══════ 在馆 ══════

    /**
     * 图书馆预约状态查到一次就记一笔（入座 = 「使用中」，暂离、离馆都不算）。在馆时每次确认都续期，
     * 状态变了或续期时返回 true，调用方据此刷新勿扰并重排下一个边界。
     */
    fun recordLibraryPresence(
        context: Context,
        inside: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        owner: String? = AccountContext.activeAccountId,
    ): Boolean = synchronized(lock) {
        // 现查到已离馆时也要清掉旧版未记账号的在馆标记，避免之后又从卡片快照恢复。
        if (!inside && !isLibraryInsideRecorded(context, owner) && !isLibraryInsideRecorded(context, null)) return false
        prefs(context).edit {
            putBoolean(KEY_LIBRARY_INSIDE, inside)
            putString(KEY_LIBRARY_OWNER, owner)
            putLong(KEY_LIBRARY_CONFIRMED_AT, if (inside) nowMs else 0L)
            remove(KEY_LIBRARY_ATTEMPTED_AT)
        }
        true
    }

    fun isLibraryInsideRecorded(context: Context, owner: String? = AccountContext.activeAccountId): Boolean =
        libraryConfirmedAt(context, owner) != null

    /** 旧版本不记账号。只凭本账号新鲜的「使用中」快照接续，且不延长旧确认的有效期。 */
    private fun migrateLibraryOwner(context: Context, owner: String, nowMs: Long) {
        val previous = libraryConfirmedAt(context, null) ?: return
        if (!AutoQuietPolicy.libraryVisitOpen(nowMs, previous)) return
        val fact = LibrarySeatStore.load(context, AccountContext.suffixFor(owner))
        val at = AutoQuietPolicy.libraryConfirmedAt(fact, deskConfirmedAt = null) ?: return
        if (AutoQuietPolicy.libraryUntil(nowMs, at) == null) return
        prefs(context).edit {
            putLong(KEY_LIBRARY_CONFIRMED_AT, minOf(previous, at))
            putString(KEY_LIBRARY_OWNER, owner)
        }
    }

    private fun libraryConfirmedAt(context: Context, owner: String?): Long? {
        val p = prefs(context)
        if (!p.getBoolean(KEY_LIBRARY_INSIDE, false)) return null
        if (p.getString(KEY_LIBRARY_OWNER, null) != owner) return null
        return p.getLong(KEY_LIBRARY_CONFIRMED_AT, 0L)
    }

    /** 「在馆」现在还作数的话，返回它失效的时刻。 */
    fun libraryInsideUntil(context: Context, nowMs: Long, owner: String?): Long? =
        libraryConfirmedAt(context, owner)?.let { AutoQuietPolicy.libraryUntil(nowMs, it) }

    /** 今天这一趟还没确认离馆。 */
    fun isLibraryVisitOpen(context: Context, nowMs: Long, owner: String?): Boolean =
        libraryConfirmedAt(context, owner)?.let { AutoQuietPolicy.libraryVisitOpen(nowMs, it) } == true

    /** 该去问人还在不在馆时返回 true，并记下这次尝试，查不到也不会一刷新就再问。 */
    fun takeLibraryRefresh(context: Context, nowMs: Long, owner: String?): Boolean = synchronized(lock) {
        val confirmedAt = libraryConfirmedAt(context, owner) ?: return false
        if (!AutoQuietPolicy.libraryRefreshDue(nowMs, confirmedAt, libraryAttemptedAt(context))) return false
        prefs(context).edit { putLong(KEY_LIBRARY_ATTEMPTED_AT, nowMs) }
        true
    }

    /** 下一次该问的时刻，要用闹钟叫醒：手机久放时普通后台任务会被推迟到确认过期之后。 */
    fun nextLibraryRefresh(context: Context, nowMs: Long, owner: String?): Long? =
        libraryConfirmedAt(context, owner)
            ?.let { AutoQuietPolicy.libraryRefreshAt(nowMs, it, libraryAttemptedAt(context)) }
            ?.takeIf { it > nowMs }

    private fun libraryAttemptedAt(context: Context): Long? =
        prefs(context).getLong(KEY_LIBRARY_ATTEMPTED_AT, 0L).takeIf { it > 0L }

    // ══════ 勿扰 ══════

    /**
     * 按今天的课表和在馆状态切勿扰；返回下一个要醒来的时刻（没有则 null）。
     * 没开或没有授权时只做还原，不排闹钟。[bridged] 是换包后接上的上课时段，见 [DndUpgradeSchedule]。
     */
    fun apply(
        context: Context,
        items: List<DynamicScheduleItem>,
        nowMs: Long,
        owner: String? = AccountContext.activeAccountId,
        bridged: List<DndWindow> = emptyList(),
    ): Long? = synchronized(lock) {
        val nm = grantedManager(context)
        if (!isEnabled(context) || nm == null) {
            restore(context)
            return null
        }
        if (owner != null) migrateLibraryOwner(context, owner, nowMs)
        val margin = AutoQuietPolicy.SCHEDULE_MARGIN_MS
        val library = libraryInsideUntil(context, nowMs, owner)
            ?.let { DndWindow(libraryConfirmedAt(context, owner) ?: nowMs, it) }
        val lessons = items.map { DndWindow(it.startAt, it.endAt) } + bridged
        val windows = lessons.map { DndWindow(it.start - margin, it.end + margin) } + listOfNotNull(library)
        val current = windows.filter { nowMs in it }
        val recheck = if (current.isEmpty()) release(context, DndOwner.SCHEDULE, nowMs)
            else request(context, nm, DndOwner.SCHEDULE, nowMs, current)
        val boundaries = windows.flatMap { listOf(it.start, it.end) }.filter { it > nowMs }
        (boundaries + listOfNotNull(recheck)).minOrNull()
    }

    fun restore(context: Context) {
        release(context, DndOwner.SCHEDULE, System.currentTimeMillis())
    }

    /** 返回 false 表示还没办成（系统拒绝、写盘失败、别的勿扰开着），调用方稍后再来一次。 */
    fun setPluginTimerActive(context: Context, active: Boolean): Boolean = synchronized(lock) {
        val nowMs = System.currentTimeMillis()
        if (!active) return release(context, DndOwner.PLUGIN, nowMs) == null
        val nm = grantedManager(context) ?: return true
        request(context, nm, DndOwner.PLUGIN, nowMs) == null
    }

    /** 熄屏了：等着的那一次马上补切（进程活着时由 App 注册的广播调）。 */
    fun onScreenOff(context: Context) {
        val session = load(prefs(context))
        if (session.waiting && DndOwner.SCHEDULE in session.owners) DynamicScheduleScheduler.requestRefresh(context)
    }

    /** 系统勿扰状态变了：确认本应用的切换已生效，或者看别的勿扰是谁关的。 */
    fun onFilterChanged(
        context: Context,
        requestRefresh: (Context) -> Unit = { DynamicScheduleScheduler.requestRefresh(it) },
    ) {
        val retry = synchronized(lock) {
            val nm = grantedManager(context) ?: return
            val p = prefs(context)
            val before = load(p)
            val filter = filterOf(nm)
            val after = before.filterChanged(filter, isScreenOn(context))
            if (after != before) p.edit { write(after) }
            after.waiting && DndOwner.SCHEDULE in after.owners && filter == DndFilter.OFF
        }
        if (retry) requestRefresh(context)
    }

    private fun request(
        context: Context,
        nm: NotificationManager,
        owner: DndOwner,
        nowMs: Long,
        current: List<DndWindow> = emptyList(),
    ): Long? = synchronized(lock) {
        val p = prefs(context)
        val previous = load(p)
        // 上次没还原成，或者漏掉了结束时刻：先收掉旧会话，再当作新的一次
        val leftover = previous.held && previous.owners.isEmpty()
        if (leftover || owner == DndOwner.SCHEDULE && previous.lapsed(current)) {
            val step = previous.release(DndOwner.SCHEDULE)
            perform(nm, p, previous, step, nowMs)?.let { return it }
            // 还原还没生效，此刻读到的「开着」是自己的，不能当成别的勿扰
            if (step.action == DndAction.RESTORE && filterOf(nm) != DndFilter.OFF) return nowMs + DndSession.VERIFY_MS
        }
        val session = load(p)
        val end = if (owner == DndOwner.SCHEDULE) current.maxOfOrNull { it.end } else session.scheduleEnd
        perform(nm, p, session, session.request(owner, nowMs, filterOf(nm), isScreenOn(context), end), nowMs)
    }

    private fun release(context: Context, owner: DndOwner, nowMs: Long): Long? = synchronized(lock) {
        val p = prefs(context)
        val before = load(p)
        val step = before.release(owner)
        val nm = grantedManager(context)
        // 授权已收回：系统会一并撤掉本应用的勿扰，这里只清记录
        if (nm != null) return perform(nm, p, before, step, nowMs)
        if (step.session != before) p.edit { write(step.session) }
        null
    }

    /** 执行一步并落盘，返回要再来的时刻。先落盘再切上去：中途进程没了，下次也知道该由自己还原。 */
    private fun perform(
        nm: NotificationManager,
        p: SharedPreferences,
        before: DndSession,
        step: DndStep,
        nowMs: Long,
    ): Long? = try {
        when (step.action) {
            DndAction.NONE -> {
                if (step.session != before) p.edit { write(step.session) }
                step.recheckAt
            }
            DndAction.ENABLE -> enable(nm, p, before, step, nowMs)
            DndAction.RESTORE -> {
                restoreFilter(nm, p)
                p.edit { write(step.session) }
                null
            }
        }
    } catch (e: SecurityException) {
        // 切换失败退回原样；还原失败保留 held，下次接着还原
        p.edit { write(if (step.action == DndAction.RESTORE) before.copy(owners = step.session.owners) else before) }
        Log.w("AutoDnd", "无法切换系统勿扰", e) // l10n-ignore
        nowMs + DndSession.RETRY_MS
    }

    private fun enable(nm: NotificationManager, p: SharedPreferences, before: DndSession, step: DndStep, nowMs: Long): Long? {
        val edit = p.edit()
        edit.write(step.session)
        if (!edit.commit()) {
            // 即使落盘失败，内存也已更新，要写回旧状态
            p.edit { write(before) }
            return nowMs + DndSession.RETRY_MS
        }
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        if (filterOf(nm) != DndFilter.ON) return step.recheckAt
        p.edit { write(step.session.copy(verifyAt = null)) }
        return null
    }

    private fun restoreFilter(nm: NotificationManager, p: SharedPreferences) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // 只关闭本应用的隐式规则。
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        } else if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
            // 档位已被用户改成别的就不动
            nm.setInterruptionFilter(p.getInt(KEY_SAVED_FILTER, NotificationManager.INTERRUPTION_FILTER_ALL))
        }
    }

    private fun filterOf(nm: NotificationManager): DndFilter = when (nm.currentInterruptionFilter) {
        NotificationManager.INTERRUPTION_FILTER_ALL -> DndFilter.OFF
        NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> DndFilter.UNKNOWN
        else -> DndFilter.ON
    }

    // ══════ 会话落盘 ══════

    private fun load(p: SharedPreferences): DndSession {
        val applied = p.getBoolean(KEY_APPLIED, false)
        val saved = p.getStringSet(KEY_OWNERS, null)
        fun time(key: String) = p.getLong(key, 0L).takeIf { p.contains(key) }
        return DndSession(
            // 更早的版本没有 owners，applied 就是课表和图书馆的
            owners = if (saved == null && applied) setOf(DndOwner.SCHEDULE)
                else DndOwner.entries.filter { it.key in saved.orEmpty() }.toSet(),
            held = applied && p.getBoolean(KEY_SWITCHED, p.contains(KEY_SAVED_FILTER)),
            scheduleEnd = time(KEY_SCHEDULE_END),
            deferUntil = time(KEY_DEFER_UNTIL),
            verifyAt = time(KEY_VERIFY_AT),
            otherDnd = p.getBoolean(KEY_OTHER_DND, false),
            declined = p.getBoolean(KEY_DECLINED, false),
        )
    }

    private fun SharedPreferences.Editor.write(session: DndSession) {
        fun flag(key: String, on: Boolean) { if (on) putBoolean(key, true) else remove(key) }
        fun time(key: String, at: Long?) { if (at != null) putLong(key, at) else remove(key) }
        putStringSet(KEY_OWNERS, session.owners.map { it.key }.toSet())
        flag(KEY_APPLIED, session.held)
        flag(KEY_SWITCHED, session.held)
        if (!session.held) remove(KEY_SAVED_FILTER)
        time(KEY_SCHEDULE_END, session.scheduleEnd)
        time(KEY_DEFER_UNTIL, session.deferUntil)
        time(KEY_VERIFY_AT, session.verifyAt)
        flag(KEY_OTHER_DND, session.otherDnd)
        flag(KEY_DECLINED, session.declined)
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
