package com.xjtu.toolbox.agent

import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.emptyroom.RoomStay
import com.xjtu.toolbox.emptyroom.StudySeat
import com.xjtu.toolbox.emptyroom.StudySeatRules
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.minuteOfDayText
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * user 消息开头、[AgentNowTag] 下面的一行：`[此刻：图书馆 三楼A区 032，已入馆（15:05 查到）；下一节课 16:10–18:00 大学物理，主楼A-203]`。
 *
 * 只写座位和今天的课，只写有把握的：没有缓存、查得太久的都不写，也不说「没有」。
 * 自建日程只写时间：名字是用户自己写的或从别处导入的，不该没问就发出去，也不能让里面的话混进来当指令。
 * 和上次带的一样就不再带；作业、考试、余额问到了再查，放进来只会让无关的问题也去想它们。
 */
object AgentNowFacts {
    private const val PREFIX = "[此刻："

    /** 上次写的那些都过去了、眼下又没有新的可写：说一声，免得模型一直当真。 */
    private const val EXPIRED = "前面写的已过期"

    /** 图书馆的座位查到超过这么久就不写：人可能早走了。 */
    private const val LIBRARY_FRESH_MS = 2 * 60 * 60 * 1000L

    private val CHECKED_AT = Regex("（\\d{2}:\\d{2} 查到）")

    /** [agenda]、[library]、[seat] 都是本机已有的，拿不到就给 null。没有可写的返回 null。 */
    fun of(now: LocalDateTime, agenda: TermAgenda?, library: LibrarySeatFact?, seat: StudySeat?): String? =
        (listOfNotNull(seatText(now, library, seat)) + classTexts(now, agenda)).joinToString("；").ifEmpty { null }

    /** 演示账号：课表用演示数据，没有座位。 */
    suspend fun ofDemo(now: LocalDateTime, demo: DemoScheduleHost): String? = of(
        now, TermAgenda.load(demo.cache(null), demo.customCourses, demo.login.accountId, rememberCourseNames = false), library = null, seat = null,
    )

    /** 这一条该带的那一行；[previous] 是历史里最近一次带的，没变就为 null。 */
    fun next(facts: String?, previous: String?): String? {
        val before = previous?.removePrefix(PREFIX)?.removeSuffix("]")
        val content = facts ?: if (before == null) return null else EXPIRED
        // 只是重新查了一遍、座位没变，不算变
        if (before != null && CHECKED_AT.replace(before, "") == CHECKED_AT.replace(content, "")) return null
        return "$PREFIX$content]"
    }

    /** 历史里最近一次带的那一行。它在第一行，或者跟在 [AgentNowTag] 后面。 */
    fun lastIn(history: List<JsonElement>): String? = AgentNowTag.userTextsBackward(history).firstNotNullOfOrNull { text ->
        text.lineSequence().take(2).firstOrNull { it.startsWith(PREFIX) }
    }

    /** 关掉开关后，把 [message] 里以前带的那一行拿掉：不再发出去，模型也不会拿旧的当真。没带过就原样返回。 */
    fun without(message: JsonElement): JsonElement {
        val msg = message as? JsonObject ?: return message
        if (lastIn(listOf(msg)) == null) return message
        fun strip(text: String): JsonPrimitive {
            val lines = text.lines()
            val at = lines.take(2).indexOfFirst { it.startsWith(PREFIX) }
            return JsonPrimitive(if (at < 0) text else (lines.take(at) + lines.drop(at + 1)).joinToString("\n"))
        }
        val content = when (val c = msg["content"]) {
            is JsonPrimitive -> strip(c.content)
            is JsonArray -> JsonArray(c.map { part ->
                val text = (part as? JsonObject)?.get("text") as? JsonPrimitive
                if (text == null) part else JsonObject(part + ("text" to strip(text.content)))
            })
            else -> return message
        }
        return JsonObject(msg + ("content" to content))
    }

    /** [now] 正在上的教务课；自建日程不算。 */
    fun classNow(now: LocalDateTime, agenda: TermAgenda?): CourseItem? =
        today(now, agenda).firstOrNull { (course, clock) -> !course.isUserCreated && now.minuteOfDay in clock.first until clock.second }?.first

    private fun seatText(now: LocalDateTime, library: LibrarySeatFact?, seat: StudySeat?): String? {
        if (seat != null && StudySeatRules.isCurrent(seat, now)) {
            val stay = when (val stay = seat.stay) {
                is RoomStay.Until -> "，${minuteOfDayText(stay.minute)} 起这间有课"
                RoomStay.RestOfDay -> "，这间今天后面没课"
                RoomStay.InClass, RoomStay.Unknown -> ""
            }
            return "用户标记坐在 ${seat.room}$stay"
        }
        val fact = library?.takeIf { it.active } ?: return null
        if (campusDateTimeOf(fact.at).date != now.date || campusEpochMsOf(now) - fact.at > LIBRARY_FRESH_MS) return null
        val place = listOf("图书馆", fact.area, fact.seat).filter { it.isNotBlank() }.joinToString(" ")
        return place + (if (fact.status.isBlank()) "" else "，${fact.status}") + "（${campusClockText(fact.at)} 查到）"
    }

    /** 正在上的和接下来的课各至多一条；赶在课前面的自建日程也写一条。 */
    private fun classTexts(now: LocalDateTime, agenda: TermAgenda?): List<String> {
        val minute = now.minuteOfDay
        val left = today(now, agenda).filter { it.second.second > minute }
        val (started, ahead) = left.partition { it.second.first <= minute }
        return pick("这节课", started) + pick("下一节课", ahead)
    }

    private fun pick(which: String, items: List<Pair<CourseItem, Pair<Int, Int>>>): List<String> =
        listOfNotNull(items.firstOrNull(), items.firstOrNull { !it.first.isUserCreated }).distinct().map { text(which, it) }

    private fun text(which: String, item: Pair<CourseItem, Pair<Int, Int>>): String {
        val (course, clock) = item
        val time = "${minuteOfDayText(clock.first)}–${minuteOfDayText(clock.second)}"
        if (course.isUserCreated) return "自建日程 $time"
        val place = course.location.trim()
        return "$which $time " + AgentMemory.oneLine(course.courseName + if (place.isEmpty()) "" else "，$place")
    }

    /** 今天的课和各自的起止分钟。没有开学日期时算不出周次，不猜。 */
    private fun today(now: LocalDateTime, agenda: TermAgenda?): List<Pair<CourseItem, Pair<Int, Int>>> {
        if (agenda?.start == null) return emptyList()
        val summer = XjtuTime.isSummerTime(now.month.ordinal + 1)
        return agenda.coursesOn(now.date).map { it to it.clockMinutes(summer) }.sortedBy { it.second.first }
    }

    private val LocalDateTime.minuteOfDay: Int get() = hour * 60 + minute
}
