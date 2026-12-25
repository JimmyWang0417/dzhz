package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable

/** 按当天课表，一间教室从此刻起还能坐到什么时候。课表里没有的临时借用（考试、活动）看不到。 */
sealed interface RoomStay {
    /** 到 [minute]（距 00:00 的分钟）有课。 */
    data class Until(val minute: Int) : RoomStay

    /** 今天后面都没课。 */
    data object RestOfDay : RoomStay

    /** 此刻正在上课。 */
    data object InClass : RoomStay

    /** 没有这间的课表（只有实时状态、数据残缺），不猜。 */
    data object Unknown : RoomStay

    companion object {
        private const val SECTIONS = 11

        /** [status] 是当天 1–11 节的占用（0 = 空），[now] 是同一天的北京时间。冬夏作息按 [now] 的月份取。 */
        fun of(status: List<Int>?, now: LocalDateTime): RoomStay {
            if (status == null || status.size < SECTIONS) return Unknown
            val minute = now.minuteOfDay
            for ((section, time) in XjtuTime.getAllTimes(XjtuTime.isSummerTime(now.month.ordinal + 1))) {
                if (status.getOrNull(section - 1) == 0 || time.end.minuteOfDay <= minute) continue
                val start = time.start.minuteOfDay
                return if (start <= minute) InClass else Until(start)
            }
            return RestOfDay
        }
    }
}

/** 页面、通知、小岱共用的说法。 */
val RoomStay.text: String
    get() = when (this) {
        is RoomStay.Until -> "能坐到 ${minuteOfDayText(minute)}"
        RoomStay.RestOfDay -> "今天后面都空"
        RoomStay.InClass -> "这会儿有课"
        RoomStay.Unknown -> "没拿到课表，不知道后面有没有课"
    }

/** 能不能一直坐到 [minute]；不知道的算不能。 */
fun RoomStay.lastsUntil(minute: Int): Boolean = when (this) {
    is RoomStay.Until -> this.minute >= minute
    RoomStay.RestOfDay -> true
    RoomStay.InClass, RoomStay.Unknown -> false
}

/**
 * 用户标记的「我坐这儿」：现在坐在哪间、能坐到几点。空闲教室页写，小岱、提醒和智能小组件读同一份。
 * 当天有效；到了下一节课的上课时间也算过期（见 [StudySeatRules.isCurrent]）。
 */
@Serializable
data class StudySeat(
    /** 教室全名，和课表、实时状态同一套写法，如「主楼A-403」。 */
    val room: String,
    /** 标记的那天（北京时间，yyyy-MM-dd）。 */
    val date: String,
    /** false = 没拿到这间的课表，[untilMinute] 没有意义。 */
    val scheduleKnown: Boolean,
    /** 下一节有课的上课时间（距 00:00 的分钟）；[scheduleKnown] 且为 null = 今天后面都没课。 */
    val untilMinute: Int? = null,
    /** 到点前提醒。 */
    val remind: Boolean = false,
    /** 这次的提醒已经发过，或标记时就已经不到 [StudySeatRules.LEAD_MIN] 分钟。 */
    val reminded: Boolean = false,
) {
    val stay: RoomStay
        get() = when {
            !scheduleKnown -> RoomStay.Unknown
            untilMinute == null -> RoomStay.RestOfDay
            else -> RoomStay.Until(untilMinute)
        }
}

/** 「我坐这儿」的判定，纯函数。 */
object StudySeatRules {
    /** 有课前几分钟提醒。 */
    const val LEAD_MIN = 10

    /** 按课表标记一间；这会儿正在上课的返回 null。 */
    fun mark(room: String, status: List<Int>?, now: LocalDateTime, remind: Boolean): StudySeat? {
        val stay = RoomStay.of(status, now)
        if (room.isBlank() || stay == RoomStay.InClass) return null
        val until = (stay as? RoomStay.Until)?.minute
        return StudySeat(
            room = room, date = now.date.toString(), scheduleKnown = stay != RoomStay.Unknown, untilMinute = until,
            remind = remind, reminded = tooLate(until, now),
        )
    }

    /** 还算数：是今天标的，而且还没到下一节课。 */
    fun isCurrent(seat: StudySeat, now: LocalDateTime): Boolean =
        seat.date == now.date.toString() && (seat.untilMinute == null || now.minuteOfDay < seat.untilMinute)

    /**
     * 后来拿到（或更新了）课表：能坐到几点跟着改。没变化返回原来那份；
     * 新课表说这会儿有课时不动——人就坐在里面，改成什么都不对。
     */
    fun refreshed(seat: StudySeat, status: List<Int>?, now: LocalDateTime): StudySeat {
        val fresh = mark(seat.room, status, now, seat.remind) ?: return seat
        if (!fresh.scheduleKnown || fresh.stay == seat.stay) return seat
        return fresh
    }

    /** 提醒的时刻（epoch 毫秒）；不用提醒为 null。已经过了提醒点、还没上课的，返回的时刻会早于此刻。 */
    fun remindAt(seat: StudySeat, now: LocalDateTime): Long? {
        val until = seat.untilMinute ?: return null
        if (!seat.remind || seat.reminded || !isCurrent(seat, now)) return null
        val at = (until - LEAD_MIN).coerceAtLeast(0)
        return campusEpochMsOf(LocalDateTime(LocalDate.parse(seat.date), LocalTime(at / 60, at % 60)))
    }

    /** 通知的标题和正文。 */
    fun reminderText(seat: StudySeat, now: LocalDateTime): Pair<String, String> {
        val until = seat.untilMinute ?: now.minuteOfDay
        return "${seat.room} ${minuteOfDayText(until)} 有课" to
            "还有 ${(until - now.minuteOfDay).coerceAtLeast(1)} 分钟。按课表算的，临时借用看不到"
    }

    internal fun tooLate(until: Int?, now: LocalDateTime) = until != null && now.minuteOfDay >= until - LEAD_MIN
}

/** 存储变了要通知宿主的地方（安卓据此排提醒）；没接的端不提醒，页面上也不出现提醒选项。 */
object StudySeatHooks {
    var onChanged: ((account: String?) -> Unit)? = null

    /** 这一端此刻能不能发提醒（接了排期、系统也允许通知）。 */
    var canRemind: () -> Boolean = { false }
}

/** 「我坐这儿」的存储：按账号一份，同时只有一间。 */
object StudySeatStore {
    private const val KEY = "seat"
    private val lock = Any()

    /** 每次改动 +1，界面拿它当重读的信号。 */
    var revision by com.xjtu.toolbox.util.singletonState { androidx.compose.runtime.mutableIntStateOf(0) }
        private set

    private fun prefs(account: String?) = keyValueStore("study_seat${AccountContext.suffixFor(account)}")

    private fun read(account: String?): StudySeat? = prefs(account).getString(KEY)
        ?.let { runCatching { AppJson.decodeFromString<StudySeat>(it) }.getOrNull() }

    /** 现在坐在哪间；没标、过了当天、到了上课时间都是 null。 */
    fun current(account: String? = AccountContext.activeAccountId, now: LocalDateTime = nowOnCampus()): StudySeat? =
        synchronizedBlock(lock) { read(account) }?.takeIf { StudySeatRules.isCurrent(it, now) }

    /** 标记（换一间就直接替换）。 */
    fun mark(seat: StudySeat, account: String? = AccountContext.activeAccountId) = update(account) { seat }

    /** 取消；返回取消掉的那间。 */
    fun clear(account: String? = AccountContext.activeAccountId, now: LocalDateTime = nowOnCampus()): StudySeat? {
        val before = current(account, now)
        update(account) { null }
        return before
    }

    fun setRemind(on: Boolean, account: String? = AccountContext.activeAccountId, now: LocalDateTime = nowOnCampus()) =
        update(account) { it?.copy(remind = on, reminded = it.reminded || StudySeatRules.tooLate(it.untilMinute, now)) }

    /** 拿到当天课表后对一遍，见 [StudySeatRules.refreshed]。 */
    fun refresh(statusOf: (room: String) -> List<Int>?, account: String? = AccountContext.activeAccountId, now: LocalDateTime = nowOnCampus()) =
        update(account) { seat ->
            seat?.takeIf { StudySeatRules.isCurrent(it, now) }?.let { StudySeatRules.refreshed(it, statusOf(it.room), now) } ?: seat
        }

    /** 清掉过期的那份。 */
    fun sweep(account: String? = AccountContext.activeAccountId, now: LocalDateTime = nowOnCampus()) =
        update(account) { seat -> seat?.takeIf { StudySeatRules.isCurrent(it, now) } }

    /**
     * 到点了，领这一次提醒：记下「提醒过」并返回要提醒的那间；没到点、已提醒、取消了、过了上课时间都返回 null。
     * 闹钟和兜底任务可能先后都到，只有一个领得到。
     */
    fun claimReminder(account: String?, now: LocalDateTime = nowOnCampus()): StudySeat? = synchronizedBlock(lock) {
        val seat = read(account) ?: return@synchronizedBlock null
        val at = StudySeatRules.remindAt(seat, now) ?: return@synchronizedBlock null
        if (campusEpochMsOf(now) < at) return@synchronizedBlock null
        prefs(account).putString(KEY, AppJson.encodeToString(seat.copy(reminded = true)))
        seat
    }

    private fun update(account: String?, transform: (StudySeat?) -> StudySeat?) {
        val changed = synchronizedBlock(lock) {
            val before = read(account)
            val after = transform(before)
            if (after != before) prefs(account).putString(KEY, after?.let { AppJson.encodeToString(it) })
            after != before
        }
        if (!changed) return
        revision++
        runCatching { StudySeatHooks.onChanged?.invoke(account) }
    }
}

internal val LocalTime.minuteOfDay: Int get() = hour * 60 + minute
internal val LocalDateTime.minuteOfDay: Int get() = hour * 60 + minute
