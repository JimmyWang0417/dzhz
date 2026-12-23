package com.xjtu.toolbox.venue

import com.xjtu.toolbox.agent.AgentTools
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** 小岱的 `get_venue_slots`：查体育场馆某天各时段的空余场地。只读，不预订、不碰验证码。 */
class VenueAgentTools(
    /** 取一份已登录的场馆数据源；登录不成就抛，由 [loginFailure] 写成回复。 */
    private val source: suspend () -> VenueSource,
    private val loginFailure: (Exception) -> String,
    /** 查询途中的这个异常是不是登录没成：是就结束整次查询，不再逐个场馆重试登录。 */
    private val isLoginFailure: (Exception) -> Boolean = { false },
    private val now: () -> LocalDateTime = { nowOnCampus() },
) : AgentTools {

    override val toolDefinitions: String = """
        [{"type":"function","function":{"name":"$TOOL",
        "description":"体育场馆（羽毛球、网球、乒乓球、健身房等）某天各时段的空余场地、价格。只查询，不能预订。不给 venue 时只列出全部场馆。",
        "parameters":{"type":"object","properties":{
        "venue":{"type":"string","description":"场馆名关键词，空格分隔表示都要包含，如「羽毛球」「文体中心 羽毛球」。"},
        "date":{"type":"string","description":"今天、明天、后天或 yyyy-MM-dd。缺省：今天。"},
        "from":{"type":"string","description":"只看这个时刻及之后开始的时段，HH:mm。"},
        "to":{"type":"string","description":"只看这个时刻及之前结束的时段，HH:mm。"}
        },"required":[]}}}]
    """.trimIndent()

    override fun rateLimitKeyOf(toolName: String): String? = "venue"

    override fun runsInParallel(toolName: String): Boolean = toolName == TOOL

    override suspend fun execute(name: String, argsJson: String): String {
        if (name != TOOL) return ToolReply.notFound("tool", name)
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        fun arg(key: String) = args[key].safeStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }

        val current = now()
        val date = parseDate(arg("date"), current.date) ?: return ToolReply.badFormat("date", "今天|明天|后天|yyyy-MM-dd")
        if (date < current.date) return ToolReply.outOfRange("date", ">= ${current.date}")
        val from = arg("from")?.let { minuteOf(it) ?: return ToolReply.badFormat("from", "HH:mm") }
        val to = arg("to")?.let { minuteOf(it) ?: return ToolReply.badFormat("to", "HH:mm") }

        val venues = try {
            source()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return loginFailure(e)
        }
        return try {
            val all = venues.venues()
            val keyword = arg("venue")
            when {
                all.isEmpty() -> ToolReply.empty("venues")
                keyword == null -> "venues: ${all.size}\n" + all.joinToString("\n") { "${label(it)}；可提前 ${it.bookableDays} 天（含今天）" }
                else -> {
                    val matched = all.filter { venue -> keyword.split(BLANKS).all { "${venue.name} ${venue.address.orEmpty()}".contains(it, ignoreCase = true) } }
                    if (matched.isEmpty()) ToolReply.notFound("venue", keyword, all.map { it.name })
                    else availability(venues, matched, date, current, from, to)
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException || e is SessionExpiredFailure) throw e
            if (isLoginFailure(e)) loginFailure(e) else ToolReply.failed(TOOL, e.message)
        }
    }

    private suspend fun availability(
        source: VenueSource, matched: List<Venue>, date: LocalDate, current: LocalDateTime, from: Int?, to: Int?,
    ): String = buildString {
        append("date: $date; venues: ${matched.size}")
        matched.take(MAX_VENUES).forEach { venue ->
            append("\n\n${label(venue)}\n")
            append(
                if (current.date.daysUntil(date) >= venue.bookableDays) "not_open_yet; bookable_days_including_today: ${venue.bookableDays}"
                else try {
                    // 查询要花时间，是否已结束按查完那一刻算
                    describe(source.slots(venue.id, date.toString()), now(), from, to)
                } catch (e: Exception) {
                    // 一个场馆没查到不影响其余的；登录失效或没登录成则结束整次查询
                    if (e is CancellationException || e is SessionExpiredFailure || isLoginFailure(e)) throw e
                    ToolReply.failed("slots", e.message)
                }
            )
        }
        if (matched.size > MAX_VENUES) append("\n\nnot_queried: ${matched.drop(MAX_VENUES).joinToString("、") { it.name }}")
    }

    private fun describe(all: List<AreaSlot>, current: LocalDateTime, from: Int?, to: Int?): String {
        val inRange = all.filter { slot ->
            val start = minuteOf(slot.timeSlot.substringBefore('-'))
            val end = minuteOf(slot.timeSlot.substringAfter('-', ""))
            (from == null || start == null || start >= from) && (to == null || end == null || end <= to)
        }
        if (inRange.isEmpty()) return if (all.isEmpty()) "slots: none" else "slots_in_range: none"
        val open = inRange.filterNot { it.hasEnded(current) }
        if (open.isEmpty()) return "slots: all_ended"
        val (free, full) = open.groupBy { it.timeSlot }.entries.partition { (_, slots) -> slots.any { it.isAvailable } }
        return buildList {
            if (free.isEmpty()) add("free: none")
            free.forEach { (time, slots) ->
                val areas = slots.filter { it.isAvailable }
                val prices = areas.map { it.price }.distinct().sorted().joinToString("/") { "¥${it.toString().removeSuffix(".0")}" }
                add("$time 空 ${areas.size} 个：${areas.joinToString("、") { it.areaName }}；$prices")
            }
            if (full.isNotEmpty()) add("full: ${full.joinToString("、") { it.key }}")
        }.joinToString("\n")
    }

    private fun label(venue: Venue) = venue.name + venue.address?.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()

    /** 与场馆页日期条同一个范围。 */
    private val Venue.bookableDays: Int get() = advanceDay.coerceIn(1, 14)

    private fun parseDate(raw: String?, today: LocalDate): LocalDate? = when (raw) {
        null, "今天" -> today
        "明天" -> today.plus(DatePeriod(days = 1))
        "后天" -> today.plus(DatePeriod(days = 2))
        else -> runCatching { LocalDate.parse(raw) }.getOrNull()
    }

    /** `HH:mm` → 当天第几分钟；结束时刻可能写成 24:00。 */
    private fun minuteOf(raw: String): Int? {
        val match = HHMM.matchEntire(raw.trim()) ?: return null
        val (hour, minute) = match.destructured.toList().map { it.toInt() }
        return (hour * 60 + minute).takeIf { minute < 60 && it <= 24 * 60 }
    }

    private companion object {
        const val TOOL = "get_venue_slots"
        /** 每个场馆要打两次接口，一次最多查这么多个，其余只报名字。 */
        const val MAX_VENUES = 5
        val BLANKS = Regex("\\s+")
        val HHMM = Regex("(\\d{1,2}):(\\d{2})")
    }
}
