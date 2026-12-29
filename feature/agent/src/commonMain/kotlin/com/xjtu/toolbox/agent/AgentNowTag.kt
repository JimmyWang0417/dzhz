package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.weekdayZh
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * user 消息开头的实时标签：`[现在：2026-12-07 14:30 周一 · 第14周 · 第3节 · 模型]`。
 *
 * 不是每条都带：新对话第一条带；之后只在离上次带标签已过 [GAP_MINUTES] 分钟、或日期 / 教学周 / 节次 / 模型
 * 变了时再带。上一次带的标签从历史里读，不另存状态，换端、重开对话也一样。
 */
object AgentNowTag {
    private const val PREFIX = "[现在："
    const val GAP_MINUTES = 15

    /**
     * [week]：教学周，0 = 不在教学周内，null = 不知道（没有课表缓存的端）。
     * 节次按作息表算，只在教学周的工作日给出。
     */
    fun render(now: LocalDateTime, week: Int?, model: String): String = "$PREFIX${stamp(now)} ${state(now, week)}" +
        (if (model.isBlank()) "" else " · $model") + "]"

    /** 这一条该带的标签；与 [previous]（历史里最近一次带的）比没必要再带时为 null。 */
    fun next(now: LocalDateTime, week: Int?, model: String, previous: String?): String? {
        val tag = render(now, week, model)
        // 历史里的标签可能带着对话标题（AgentRetitle.tag），比较前去掉
        val prev = previous?.takeIf { it.startsWith(PREFIX) }?.let { p ->
            p.substringBefore(AgentRetitle.tag("")).removeSuffix("]") + "]"
        } ?: return tag
        val prevAt = runCatching { LocalDateTime.parse(prev.removePrefix(PREFIX).take(16).replace(' ', 'T')) }.getOrNull() ?: return tag
        val minutes = now.minuteOfDay() - prevAt.minuteOfDay()
        val sameRest = prev.drop(PREFIX.length + 16) == tag.drop(PREFIX.length + 16)
        return if (now.date == prevAt.date && sameRest && minutes in 0 until GAP_MINUTES) null else tag
    }

    /** 历史里最近一条带标签的 user 消息开头的标签。 */
    fun lastIn(history: List<JsonElement>): String? =
        userTextsBackward(history).firstNotNullOfOrNull { text -> text.takeIf { it.startsWith(PREFIX) }?.substringBefore('\n') }

    /** 历史里 user 消息发给模型的原文，从最近一条往前。 */
    internal fun userTextsBackward(history: List<JsonElement>): Sequence<String> = history.asReversed().asSequence().mapNotNull { el ->
        val msg = el as? JsonObject ?: return@mapNotNull null
        if ((msg["role"] as? JsonPrimitive)?.contentOrNull != "user") return@mapNotNull null
        when (val c = msg["content"]) {
            is JsonPrimitive -> c.contentOrNull
            is JsonArray -> c.firstNotNullOfOrNull { part -> (part as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
            else -> null
        }
    }

    private fun stamp(t: LocalDateTime) = "${t.date} ${formatTwoDigits(t.hour)}:${formatTwoDigits(t.minute)}"

    private fun LocalDateTime.minuteOfDay() = hour * 60 + minute

    private fun state(now: LocalDateTime, week: Int?): String {
        val day = weekdayZh(now.date.dayOfWeek.ordinal + 1)
        if (week == null) return day
        if (week <= 0) return "$day · 不在教学周"
        if (now.date.dayOfWeek.ordinal >= 5) return "$day · 第${week}周"
        val summer = XjtuTime.isSummerTime(now.date.month.ordinal + 1)
        val minute = now.minuteOfDay()
        fun bounds(s: Int) = XjtuTime.getClassTime(s, summer)?.let { it.start.hour * 60 + it.start.minute to it.end.hour * 60 + it.end.minute }
        val section = (1..11).firstOrNull { s -> bounds(s)?.let { minute in it.first..it.second } == true }
        val next = (1..11).firstOrNull { s -> bounds(s)?.let { it.first > minute } == true }
        val sectionText = when {
            section != null -> "第${section}节"
            next == null -> "今天各节已结束"
            next == 1 -> "上课前"
            else -> "课间（下一节第${next}节）"
        }
        return "$day · 第${week}周 · $sectionText"
    }
}
