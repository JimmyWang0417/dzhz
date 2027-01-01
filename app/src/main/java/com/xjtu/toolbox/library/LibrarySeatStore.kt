package com.xjtu.toolbox.library

import android.content.Context
import com.xjtu.toolbox.account.AccountContext

/**
 * [LibrarySeatFact] 在 Android 上的落盘。写方是 [LibraryStatus.publish]（首页刷新与图书馆页
 * 哪边先查到就哪边更新），读方是智能卡片。
 *
 * 按账号分：别的账号扫码约的座位不能顶到当前账号头上（与 [LibraryStatus] 同一套后缀）。
 */
object LibrarySeatStore {
    private const val PREFS = "library_seat_fact"
    private const val KEY_TIMER_SEAT = "timer_seat"
    private const val KEY_TIMER_AREA = "timer_area"
    private const val KEY_TIMER_KIND = "timer_kind"
    private const val KEY_TIMER_DEADLINE = "timer_deadline"
    private const val KEY_TIMER_OBSERVED = "timer_observed"

    /** 用户上次操作成功的时刻；已经记下的那份结果是什么时候查的。见 [LibraryBookingOrder]。 */
    private const val KEY_TIMER_LEAVE_MINUTES = "timer_leave_minutes"
    private const val KEY_TIMER_LOCAL_AT = "timer_local_at"
    private const val KEY_ACCEPTED_AT = "accepted_at"

    private fun prefs(context: Context, suffix: String = AccountContext.safeSuffix()) =
        context.getSharedPreferences("$PREFS$suffix", Context.MODE_PRIVATE)

    /** [fetchedAtMs] 发出的查询现在还作不作数。 */
    @Synchronized
    fun accepts(
        context: Context,
        fetchedAtMs: Long,
        suffix: String = AccountContext.safeSuffix(),
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val p = prefs(context, suffix)
        return LibraryBookingOrder.accepts(fetchedAtMs, p.getLong(KEY_ACCEPTED_AT, 0L), p.getLong(KEY_TIMER_LOCAL_AT, 0L), now)
    }

    /** 记下 [fetchedAtMs] 发出的那次查询的结果；已经不作数的整份丢掉，返回 false。 */
    @Synchronized
    fun save(
        context: Context,
        booking: MyBookingInfo?,
        now: Long = System.currentTimeMillis(),
        fetchedAtMs: Long = now,
    ): Boolean {
        if (!accepts(context, fetchedAtMs, now = now)) return false
        val seat = booking?.seatId?.takeIf { it.isNotBlank() }
        val p = prefs(context)
        if (seat == null) {
            // 没有预约（或刚签到失败被学校撤了）：整份作废，别让卡片显示一个不存在的座。两个时刻要留着，好认出更早的查询
            val actedAt = p.getLong(KEY_TIMER_LOCAL_AT, 0L)
            p.edit().clear().putLong(KEY_TIMER_LOCAL_AT, actedAt).putLong(KEY_ACCEPTED_AT, fetchedAtMs).apply()
            return true
        }
        val editor = p.edit()
            .putLong(KEY_ACCEPTED_AT, fetchedAtMs)
            .putString("seat", seat)
            .putString("area", booking.area.orEmpty())
            .putString("status", booking.statusText.orEmpty())
            .putString("actions", booking.actionUrls.keys.joinToString("\u0001"))
            .putLong("at", now)
        writeTimer(editor, LibraryCountdownRules.reconcile(booking, loadTimer(context), now))
        editor.apply()
        return true
    }

    /** 持久化或清除本账号的倒计时锚点，供图书馆页、首页概览与通知栏共享。 */
    @Synchronized
    fun saveTimer(
        context: Context,
        timer: LibraryBookingTimer?,
        suffix: String = AccountContext.safeSuffix(),
        fromLocalAction: Boolean = false,
        actionAtMs: Long = System.currentTimeMillis(),
    ) {
        val editor = prefs(context, suffix).edit()
        writeTimer(editor, timer)
        if (fromLocalAction) {
            editor.putLong(KEY_TIMER_LOCAL_AT, actionAtMs)
        }
        editor.apply()
    }

    /** 在通知上签到、返座成功了。 */
    @Synchronized
    fun markActed(context: Context, suffix: String) {
        prefs(context, suffix).edit().putLong(KEY_TIMER_LOCAL_AT, System.currentTimeMillis()).apply()
    }

    @Synchronized
    fun loadTimer(context: Context, suffix: String = AccountContext.safeSuffix()): LibraryBookingTimer? {
        val p = prefs(context, suffix)
        val seat = p.getString(KEY_TIMER_SEAT, null)?.takeIf { it.isNotBlank() } ?: return null
        val kindName = p.getString(KEY_TIMER_KIND, null) ?: return null
        val kind = runCatching { LibraryCountdownKind.valueOf(kindName) }.getOrNull() ?: return null
        val observed = p.getLong(KEY_TIMER_OBSERVED, 0L)
        if (observed <= 0L) return null
        val deadline = p.getLong(KEY_TIMER_DEADLINE, -1L).takeIf { it > 0L }
        return LibraryBookingTimer(
            seatId = seat,
            area = p.getString(KEY_TIMER_AREA, null)?.takeIf { it.isNotBlank() },
            kind = kind,
            deadlineEpochMs = deadline,
            observedAtEpochMs = observed,
            leaveMinutes = p.getLong(KEY_TIMER_LEAVE_MINUTES, -1L).takeIf { it > 0L },
        )
    }

    private fun writeTimer(editor: android.content.SharedPreferences.Editor, timer: LibraryBookingTimer?) {
        if (timer == null) {
            editor.remove(KEY_TIMER_SEAT)
                .remove(KEY_TIMER_AREA)
                .remove(KEY_TIMER_KIND)
                .remove(KEY_TIMER_DEADLINE)
                .remove(KEY_TIMER_OBSERVED)
                .remove(KEY_TIMER_LEAVE_MINUTES)
        } else {
            editor.putString(KEY_TIMER_SEAT, timer.seatId)
                .putString(KEY_TIMER_AREA, timer.area.orEmpty())
                .putString(KEY_TIMER_KIND, timer.kind.name)
                .putLong(KEY_TIMER_DEADLINE, timer.deadlineEpochMs ?: -1L)
                .putLong(KEY_TIMER_OBSERVED, timer.observedAtEpochMs)
                .putLong(KEY_TIMER_LEAVE_MINUTES, timer.leaveMinutes ?: -1L)
        }
    }

    /** 拿不到（没约过座 / 换过账号 / 清过数据）返回 null——卡片那一档就不画，不显示占位符。 */
    fun load(context: Context, suffix: String = AccountContext.safeSuffix()): LibrarySeatFact? {
        val p = prefs(context, suffix)
        val seat = p.getString("seat", null)?.takeIf { it.isNotBlank() } ?: return null
        val at = p.getLong("at", 0L)
        if (at <= 0L) return null
        return LibrarySeatFact(
            seat = seat,
            area = p.getString("area", null).orEmpty(),
            status = p.getString("status", null).orEmpty(),
            actions = p.getString("actions", null).orEmpty()
                .split('\u0001')
                .filter { it.isNotBlank() },
            at = at,
        )
    }

    /** 后台复查确认预约已结束后，旧的卡片快照不能再把到馆任务排回来。 */
    internal fun markArrivalChecked(context: Context, suffix: String, startedAt: Long) {
        prefs(context, suffix).edit().putLong("arrival_checked_at", startedAt).apply()
    }

    internal fun pendingArrival(context: Context, suffix: String): LibrarySeatFact? {
        val checked = prefs(context, suffix).getLong("arrival_checked_at", 0L)
        return load(context, suffix)?.takeIf { it.at > checked }
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
