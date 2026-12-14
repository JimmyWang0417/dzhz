package com.xjtu.toolbox.notification

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddTask
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.agent.InsightSpec
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.ui.components.PidaiChipFlow
import com.xjtu.toolbox.ui.components.PidaiContextLine
import com.xjtu.toolbox.ui.components.PidaiFilterChip
import com.xjtu.toolbox.ui.components.PidaiIconAction
import com.xjtu.toolbox.ui.components.PidaiInsightPanel
import com.xjtu.toolbox.ui.components.PidaiPanelScope
import com.xjtu.toolbox.ui.components.PidaiList
import com.xjtu.toolbox.ui.components.PidaiListRow
import com.xjtu.toolbox.ui.components.PidaiSummary
import com.xjtu.toolbox.ui.components.rememberInsight
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 通知页点小岱球出来的「通知盘点」：按身份（或用户自选的来源）和关注主题挑出跟这个人有关的几条。 */
internal val NOTICE_PICKS = InsightSpec(
    id = "notice_picks",
    tools = setOf("get_notifications"),
    ttlMs = 3 * 60 * 60 * 1000L,
    busyHint = "在翻通知…",
    instruction = """
任务：从学校通知里挑出跟这位用户真正相关、值得点开的通知。要快：工具最多调 4 次。
- 范围：给了「来源」就只查这些来源（get_notifications 的 source，一次一个，最多 3 个）；写着「按身份自动」就不给 source 查一次（它按学校系统里的身份合并了教务、书院、学院等来源）；用户记住的学院、书院跟画像不一样时，改用记住的那个当 source 查。
- 给了「关注主题」就挑最要紧的 1 个主题用 keyword 查一次；其余主题在已拿到的结果里按标题筛。
- 跳过与身份不符的（研究生院通知之于本科生等）、已过期的活动、纯新闻宣传和人事任免。
- 最多 6 条，按对他的重要性排；同一件事多个来源只留一条。
只输出：
{"summary":"不超过 30 字的总括","picks":[{"title":"原标题","source":"来源名","date":"yyyy-MM-dd","link":"原链接","why":"不超过 25 字：为什么跟他有关","due":"报名或截止时间 yyyy-MM-dd 或 yyyy-MM-dd HH:mm，没有就 null","level":3}]}
level：3 必须处理，2 值得一看，1 顺便知道。没有值得看的就 picks 为空，summary 说一声。
    """.trimIndent(),
)

/** 精选的范围设置：按账号记在本机。 */
private object NoticePicksPrefs {
    private val store get() = keyValueStore("notice_picks" + AccountContext.safeSuffix())
    val TOPICS = listOf("奖学金", "推免", "竞赛", "讲座", "考试", "选课", "实习", "评优", "志愿")

    var sources: Set<NotificationSource>
        get() = store.getString("sources").orEmpty().split(',').mapNotNull { n -> NotificationSource.entries.firstOrNull { it.name == n } }.toSet()
        set(v) = store.putString("sources", v.joinToString(",") { it.name })

    var topics: Set<String>
        get() = store.getString("topics").orEmpty().split(',').filter { it.isNotBlank() }.toSet()
        set(v) = store.putString("topics", v.joinToString(","))
}

@Composable
internal fun NoticePicksPanel(scope: PidaiPanelScope, onOpen: (String) -> Unit) {
    var sources by remember { mutableStateOf(NoticePicksPrefs.sources) }
    var topics by remember { mutableStateOf(NoticePicksPrefs.topics) }
    val input = remember(sources, topics) {
        buildString {
            append("今天是 ${todayOnCampus()}，用户打开了通知页。\n来源：")
            append(if (sources.isEmpty()) "按身份自动" else sources.joinToString("、") { it.displayName })
            append("\n关注主题：").append(topics.joinToString("、").ifBlank { "无" })
        }
    }
    val state = rememberInsight(NOTICE_PICKS, input)
    PidaiInsightPanel(
        title = "通知盘点",
        state = state,
        trailing = scope.trailing,
        controls = {
            PidaiContextLine(
                lead = (if (sources.isEmpty()) "按身份" else "${sources.size} 个来源") + if (topics.isEmpty()) " · 不限主题" else " · 关注 ",
                emphasis = topics.joinToString(" · "),
            ) {
                FilterLabel("主题")
                PidaiChipFlow {
                    NoticePicksPrefs.TOPICS.forEach { t ->
                        PidaiFilterChip(t, selected = t in topics, onClick = {
                            topics = if (t in topics) topics - t else topics + t
                            NoticePicksPrefs.topics = topics
                        })
                    }
                }
                SourcePicker(sources) { sources = it; NoticePicksPrefs.sources = it }
            }
        },
    ) { json ->
        PidaiSummary(json["summary"].safeStringOrNull())
        val picks = (json["picks"] as? JsonArray).orEmpty().mapNotNull { runCatching { it.jsonObject }.getOrNull() }
            .filter { !it["title"].safeStringOrNull().isNullOrBlank() }
        PidaiList(picks) { PickRow(it, onOpen) }
        if (picks.isNotEmpty()) LevelLegend()
    }
}

/** 色点的意思：三档各说一句。 */
@Composable
private fun LevelLegend() {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(3 to "要处理", 2 to "值得看", 1 to "知道就行").forEach { (level, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(levelColor(level)))
                Text(label, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
private fun levelColor(level: Int) = when (level) {
    3 -> MiuixTheme.colorScheme.error
    2 -> MiuixTheme.colorScheme.primary
    else -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f)
}

/** `2026-11-30` → 「11月30日」；不是今年的带上年份，认不出的原样返回。 */
private fun shortDate(raw: String, today: LocalDate): String {
    val day = runCatching { LocalDate.parse(raw.trim().take(10)) }.getOrNull() ?: return raw
    val md = "${day.month.ordinal + 1}月${day.day}日"
    return if (day.year == today.year) md else "${day.year}年$md"
}

/**
 * 截止时间怎么说、要不要用警示色：三天内（含今天）的说「今天 / 明天 / N 天后截止」并强调，
 * 过了的说「已截止」，再远的只写日期。带了钟点的把钟点留着。
 */
private fun dueLabel(raw: String, today: LocalDate): Pair<String, Boolean> {
    val day = runCatching { LocalDate.parse(raw.trim().take(10)) }.getOrNull() ?: return "截止 $raw" to false
    val clock = raw.trim().drop(10).trim().takeIf { it.length >= 4 }?.let { " $it" }.orEmpty()
    val left = today.daysUntil(day)
    return when {
        left < 0 -> "已截止" to false
        left == 0 -> "今天$clock 截止" to true
        left == 1 -> "明天$clock 截止" to true
        left <= 3 -> "$left 天后截止" to true
        else -> "${shortDate(raw, today)}截止" to false
    }
}

@Composable
private fun FilterLabel(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

/** 来源多选：按分类分组；一个都不选 = 按身份自动。 */
@Composable
private fun SourcePicker(selected: Set<NotificationSource>, onChange: (Set<NotificationSource>) -> Unit) {
    FilterLabel("来源")
    PidaiChipFlow {
        PidaiFilterChip("按身份自动", selected = selected.isEmpty(), onClick = { onChange(emptySet()) })
    }
    SourceCategory.entries.forEach { cat ->
        val list = NotificationSource.entries.filter { it.category == cat }
        if (list.isEmpty()) return@forEach
        FilterLabel(cat.displayName)
        PidaiChipFlow {
            list.forEach { s ->
                PidaiFilterChip(s.displayName, selected = s in selected, onClick = {
                    onChange(if (s in selected) selected - s else selected + s)
                })
            }
        }
    }
}

@Composable
private fun PickRow(pick: JsonObject, onOpen: (String) -> Unit) {
    val title = pick["title"].safeStringOrNull().orEmpty()
    val link = pick["link"].safeStringOrNull().orEmpty()
    val due = pick["due"].safeStringOrNull()?.takeIf { it.isNotBlank() && it != "null" }
    val level = pick["level"].safeStringOrNull()?.toIntOrNull() ?: 1
    var added by remember(title) { mutableStateOf(false) }
    val parsed = due?.let { SelfTodoRules.parseDue(it) }
    val today = remember { todayOnCampus() }
    val (dueText, urgent) = due?.let { dueLabel(it, today) } ?: ("" to false)
    PidaiListRow(
        title = title,
        // 来源 · 日期 ·（不急的）截止；快到的截止单独用警示色接在后面
        overline = listOfNotNull(
            pick["source"].safeStringOrNull(),
            pick["date"].safeStringOrNull()?.let { shortDate(it, today) },
            dueText.takeIf { !urgent },
        ).filter { it.isNotBlank() }.joinToString(" · "),
        overlineAccent = if (urgent) dueText else "",
        marker = levelColor(level),
        detail = pick["why"].safeStringOrNull().orEmpty(),
        // 一面全是长标题：只有要处理的那档加粗，其余退一档，重点才出得来
        titleWeight = when (level) {
            3 -> FontWeight.SemiBold
            2 -> FontWeight.Medium
            else -> FontWeight.Normal
        },
        onClick = if (link.startsWith("https://") || link.startsWith("http://")) ({ onOpen(link) }) else null,
        // 每条都能记待办：有截止时间的带上截止和提醒，没有的记成不限期
        trailing = {
            PidaiIconAction(Icons.Filled.AddTask, if (added) "已记待办" else "记待办", emphasized = true, done = added, onClick = {
                added = SelfTodoStore.create(title = title, content = link, dueDate = parsed?.first,
                    source = "agent", allDay = parsed?.second ?: false, remind = parsed != null) != null
            })
        },
    )
}
