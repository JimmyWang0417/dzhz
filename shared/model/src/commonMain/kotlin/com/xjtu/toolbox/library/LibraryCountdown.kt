package com.xjtu.toolbox.library

import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.nowOnCampus

/** 图书馆待签到 / 暂离倒计时的业务类型。 */
enum class LibraryCountdownKind(val label: String) {
    CHECK_IN("待签到"),
    LEAVE("暂离"),
}

/**
 * 本机维护的图书馆预约倒计时锚点。
 *
 * 学校接口不返回预约或暂离的起始时间戳：
 * - 只有在本 App 内发起预约 / 换座 / 中途离开成功时，才记录可信的 [deadlineEpochMs]；
 * - 刷新发现的外部操作（闸机 / 网页 / 其他设备）将 [deadlineEpochMs] 置为 null，
 *   仅保留 [observedAtEpochMs]，展示层据此显示「上次查到 HH:mm」，不虚报倒计时。
 */
data class LibraryBookingTimer(
    val seatId: String,
    val area: String?,
    val kind: LibraryCountdownKind,
    val deadlineEpochMs: Long?,
    val observedAtEpochMs: Long,
    /** 暂离起始时的时限，刷新跨过饭点时保持不变。 */
    val leaveMinutes: Long? = null,
)

/** 图书馆倒计时时长、饭点窗口与纯 Kotlin 格式化规则（跨端与通知共用唯一口径）。 */
object LibraryCountdownRules {
    const val CHECK_IN_WINDOW_MINUTES = 30L
    const val NORMAL_LEAVE_MINUTES = 30L
    const val MEAL_LEAVE_MINUTES = 60L

    private const val MINUTE_MS = 60_000L

    /** 饭点窗口（校园时间，左闭右开）：11:00–13:30、17:00–19:30。 */
    private val MEAL_WINDOWS = listOf(11 * 60 to 13 * 60 + 30, 17 * 60 to 19 * 60 + 30)

    fun isMealTime(minuteOfDay: Int): Boolean =
        MEAL_WINDOWS.any { (from, to) -> minuteOfDay in from until to }

    fun leaveDurationMinutes(minuteOfDay: Int): Long =
        if (isMealTime(minuteOfDay)) MEAL_LEAVE_MINUTES else NORMAL_LEAVE_MINUTES

    /** 校园时间当天分钟数（0..1439）。 */
    fun campusMinuteOfDay(nowEpochMs: Long? = null): Int {
        val dt = if (nowEpochMs != null) campusDateTimeOf(nowEpochMs) else nowOnCampus()
        return dt.hour * 60 + dt.minute
    }

    /** 判断某条预约当前属于待签到、暂离还是无需倒计时。 */
    fun kindOf(booking: MyBookingInfo?): LibraryCountdownKind? =
        booking?.let { kindOf(it.statusText, it.actionUrls.keys) }

    fun kindOf(statusText: String?, actions: Collection<String>): LibraryCountdownKind? {
        if (statusText != null && statusText in INACTIVE_BOOKING_STATUSES) return null
        return when {
            actions.any { it == "入馆签到" || it == "签到" } -> LibraryCountdownKind.CHECK_IN
            actions.any { it == "中途返回" } -> LibraryCountdownKind.LEAVE
            statusText == "已预约" -> LibraryCountdownKind.CHECK_IN
            statusText == "暂离" -> LibraryCountdownKind.LEAVE
            else -> null
        }
    }

    /** 本 App 内预约 / 换座成功时生成待签到锚点。 */
    fun timerForLocalBooking(
        seatId: String,
        area: String?,
        nowEpochMs: Long,
    ): LibraryBookingTimer = LibraryBookingTimer(
        seatId = seatId,
        area = area,
        kind = LibraryCountdownKind.CHECK_IN,
        deadlineEpochMs = nowEpochMs + CHECK_IN_WINDOW_MINUTES * MINUTE_MS,
        observedAtEpochMs = nowEpochMs,
    )

    /** 本 App 内中途离开成功时按当前校园时间生成暂离锚点（平时 30 / 饭点 60 分钟）。 */
    fun timerForLocalLeave(
        seatId: String,
        area: String?,
        nowEpochMs: Long,
        minuteOfDay: Int = campusMinuteOfDay(nowEpochMs),
    ): LibraryBookingTimer = LibraryBookingTimer(
        seatId = seatId,
        area = area,
        kind = LibraryCountdownKind.LEAVE,
        deadlineEpochMs = nowEpochMs + leaveDurationMinutes(minuteOfDay) * MINUTE_MS,
        leaveMinutes = leaveDurationMinutes(minuteOfDay),
        observedAtEpochMs = nowEpochMs,
    )

    /**
     * 刷新拿到新的 [booking] 后合并既有锚点 [existing]：
     * - 无待签到 / 暂离状态 → 返回 null；
     * - `(seatId, kind)` 一致 → 保留原 [LibraryBookingTimer.deadlineEpochMs]（不随刷新重置）；
     * - 出现新的待签 / 暂离且无匹配锚点（外部操作） → `deadlineEpochMs = null`。
     */
    fun reconcile(
        booking: MyBookingInfo?,
        existing: LibraryBookingTimer?,
        nowEpochMs: Long,
    ): LibraryBookingTimer? {
        val seat = booking?.seatId?.takeIf { it.isNotBlank() } ?: return null
        val kind = kindOf(booking) ?: return null
        if (
            existing != null &&
            existing.seatId == seat &&
            existing.kind == kind &&
            (existing.area == null || booking.area == null || existing.area == booking.area)
        ) {
            return existing.copy(
                area = booking.area ?: existing.area,
                observedAtEpochMs = nowEpochMs,
            )
        }
        return LibraryBookingTimer(
            seatId = seat,
            area = booking.area,
            kind = kind,
            deadlineEpochMs = null,
            observedAtEpochMs = nowEpochMs,
        )
    }

    /** 剩余毫秒 → `MM:SS` 或 `H:MM:SS`（负数钳到 `00:00`）。 */
    fun formatRemainingClock(remainingMs: Long): String {
        val totalSeconds = (remainingMs.coerceAtLeast(0L) + 999L) / 1000L
        val hours = totalSeconds / 3600L
        val remainingSeconds = totalSeconds % 3600L
        val minutes = remainingSeconds / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "$hours:${formatTwoDigits(minutes.toInt())}:${formatTwoDigits(seconds.toInt())}"
        } else {
            "${formatTwoDigits(minutes.toInt())}:${formatTwoDigits(seconds.toInt())}"
        }
    }

    /** 剩余毫秒 → `剩 25 分` / `剩不足 1 分`；已超时返回 null。 */
    fun formatRemainingMinutes(remainingMs: Long): String? {
        if (remainingMs <= 0L) return null
        val minutes = remainingMs / MINUTE_MS
        return if (minutes < 1L) "剩不足 1 分" else "剩 $minutes 分"
    }

    /** 首页概览卡片使用的状态摘要。 */
    fun summaryText(timer: LibraryBookingTimer, nowEpochMs: Long): String {
        val deadline = timer.deadlineEpochMs
        return if (deadline != null) {
            val left = formatRemainingMinutes(deadline - nowEpochMs) ?: "可能已超时"
            "${timer.kind.label} · $left"
        } else {
            "${timer.kind.label} · 上次查到 ${campusClockText(timer.observedAtEpochMs)}"
        }
    }
}
