package com.xjtu.toolbox.library

import android.content.Context
import com.xjtu.toolbox.account.AccountContext

/**
 * 最近一次查到的「我的预约」里，**桌面卡片要用的那几项**。
 *
 * 为什么必须落盘：智能卡片跑在小组件进程里，而且随时可能被系统在冷进程里拉起 ——
 * 那时既没有内存里的 `MyBookingInfo`，也**绝不能**为了画一行字去登录图书馆站点
 * （见 `SmartWidgetProvider` 类注释）。所以「我约了哪个座、还能点哪几个按钮」
 * 只能取自上一次联网查到、已经写在本机的那一份。
 *
 * 只存**动作名**（`actionUrls.keys`），不存 URL：URL 是学校里一次性的句柄，存了就会过期，
 * 动作键执行时由 `LibraryActionWorker` 现查拿最新的那个（§5.3 的硬要求）。
 *
 * 与 [LibraryStatus] 里那份 `desk_booked_seat` 分开：那个只回答「是不是在座位前扫码约的」，
 * 而卡片要的是座位号、区域、状态、可用动作这一整组。
 */
data class LibrarySeatFact(
    val seat: String,
    val area: String,
    val status: String,
    /** 最近一次查到的可用动作名（`入馆签到` / `中途离开` / `中途返回` / `取消预约`）。 */
    val actions: List<String>,
    /** 这份事实是什么时候查到的（epoch millis）：卡片据此写「上次查到 HH:mm」。 */
    val at: Long,
) {
    /** 座位事实里有没有这个动作；动作键只能执行这里真有的（§5.3 ⚠️）。 */
    fun has(action: String): Boolean = action in actions

    /** 还占着一个座位（已取消/已完成/已过期这些都不算）。 */
    val active: Boolean get() = seat.isNotBlank() && status !in INACTIVE_BOOKING_STATUSES
}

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
    private const val KEY_TIMER_LOCAL_AT = "timer_local_at"

    private fun prefs(context: Context, suffix: String = AccountContext.safeSuffix()) =
        context.getSharedPreferences("$PREFS$suffix", Context.MODE_PRIVATE)

    @Synchronized
    fun save(
        context: Context,
        booking: MyBookingInfo?,
        now: Long = System.currentTimeMillis(),
        fetchedAtMs: Long = now,
    ) {
        val seat = booking?.seatId?.takeIf { it.isNotBlank() }
        val p = prefs(context)
        val localActionAt = p.getLong(KEY_TIMER_LOCAL_AT, 0L)
        val superseded = fetchedAtMs < localActionAt
        if (seat == null) {
            if (superseded) {
                // 这份「无预约」是更早发起的后台观察，不能抹掉刚在前台建立的新锚点。
                return
            }
            // 没有预约（或刚签到失败被学校撤了）：整份作废，别让卡片显示一个不存在的座
            p.edit().clear().apply()
            return
        }
        val editor = p.edit()
            .putString("seat", seat)
            .putString("area", booking.area.orEmpty())
            .putString("status", booking.statusText.orEmpty())
            .putString("actions", booking.actionUrls.keys.joinToString("\u0001"))
            .putLong("at", now)
        if (!superseded) {
            val reconciled = LibraryCountdownRules.reconcile(booking, loadTimer(context), now)
            writeTimer(editor, reconciled)
        }
        editor.apply()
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

    /** 仅当后台观察时间不早于最新前台本地操作时才清除计时器；返回是否实际清除了计时器。 */
    @Synchronized
    fun clearTimerIfNotSuperseded(
        context: Context,
        suffix: String = AccountContext.safeSuffix(),
        fetchedAtMs: Long,
    ): Boolean {
        val p = prefs(context, suffix)
        val localActionAt = p.getLong(KEY_TIMER_LOCAL_AT, 0L)
        if (fetchedAtMs < localActionAt) return false
        val editor = p.edit()
        writeTimer(editor, null)
        editor.apply()
        return true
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
        )
    }

    private fun writeTimer(editor: android.content.SharedPreferences.Editor, timer: LibraryBookingTimer?) {
        if (timer == null) {
            editor.remove(KEY_TIMER_SEAT)
                .remove(KEY_TIMER_AREA)
                .remove(KEY_TIMER_KIND)
                .remove(KEY_TIMER_DEADLINE)
                .remove(KEY_TIMER_OBSERVED)
        } else {
            editor.putString(KEY_TIMER_SEAT, timer.seatId)
                .putString(KEY_TIMER_AREA, timer.area.orEmpty())
                .putString(KEY_TIMER_KIND, timer.kind.name)
                .putLong(KEY_TIMER_DEADLINE, timer.deadlineEpochMs ?: -1L)
                .putLong(KEY_TIMER_OBSERVED, timer.observedAtEpochMs)
        }
    }

    /** 拿不到（没约过座 / 换过账号 / 清过数据）返回 null——卡片那一档就不画，不显示占位符。 */
    fun load(context: Context): LibrarySeatFact? {
        val p = prefs(context)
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

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
