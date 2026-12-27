package com.xjtu.toolbox.termreport

import kotlinx.datetime.number
import kotlin.math.roundToInt
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.media.ChartPoint
import io.github.dzhz.ui.media.TouchChart
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.WordWall
import io.github.dzhz.ui.lists.WallWord
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import kotlinx.datetime.LocalDate
import kotlin.math.ln

private const val REPO_URL = "https://github.com/xjtu-dzhz/dzhz"

/** 「设置 › 关于 › 岱宗盒子的故事」的正文：来历、你和它、星星、一起做它的人、写在最后。外壳由设置页给。 */
@Composable
fun ProjectStoryBody(
    /** 本机第一次装上的日期；拿不到为 null。 */
    installed: LocalDate?,
    openUrl: (String) -> Unit,
) {
    val story by produceState<ProjectStory?>(null) { value = loadProjectStory() }
    val p = story ?: run {
        Note("正在读取…")
        return
    }
    val born = p.bornDate
    val asOf = LocalDate.parse(p.date)
    // 一个人在哪几处留过名字
    val places: (String) -> List<String> = { who ->
        listOf("写过代码" to p.coders, "提过反馈" to p.askers, "在讨论区聊过天" to p.talkers)
            .mapNotNull { (what, group) -> what.takeIf { group.any { it.name.equals(who, ignoreCase = true) } } }
    }

    SmallTitle("缘起")
    StoryCard {
        Text(
            "${born.year} 年 ${born.md()}",
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = DzhzTheme.colors.accent,
        )
        Para(buildString {
            // 2026-02-18 是农历正月初二
            if (born == LocalDate(2026, 2, 18)) append("大年初二，")
            append("晚上 ${p.born.drop(11)}，第一次提交写着：「${p.firstCommit.substringAfter(": ")}」")
        })
        p.firstStarGap()?.let { gap ->
            Para(when (gap) { 0L -> "当天"; 1L -> "第二天"; else -> "第 ${gap + 1} 天" } + "，仓库收到了第一颗星。")
        }
        if (p.releases.isNotEmpty()) Para("到 ${asOf.year} 年 ${asOf.md()}，一共发了 ${p.releases.size} 个版本。")
    }

    installed?.takeIf { it >= born }?.let { d ->
        val then = p.releases.lastOrNull { LocalDate.parse(it.d) <= d }
        val after = p.releases.count { LocalDate.parse(it.d) > d }
        SmallTitle("你与岱宗盒子")
        StoryCard {
            // 安装日期按系统的首次安装时间，卸载重装会往后推，所以说「这一段」
            Para("${d.year} 年 ${d.md()}，你装上了岱宗盒子——项目起步的第 ${d.toEpochDays() - born.toEpochDays() + 1} 天" +
                (then?.let { "，那时的版本还是 v${it.v}" } ?: "") + "。")
            if (after > 0) Para("从那天起，又陪你走过了 $after 次更新。")
        }
    }

    if (p.stars.isNotEmpty()) {
        SmallTitle("星星")
        StoryCard {
            val points = remember(p.stars) { starsByMonth(p.stars.map(LocalDate::parse), born, maxOf(asOf, LocalDate.parse(p.stars.last()))) }
            TouchChart("星星", "共 ${p.stars.size} 颗", points, { "${it.roundToInt()} 颗" }, fromZero = true)
            Column { p.starMilestones().forEach { (n, d) -> FieldRow("第 $n 颗", d.md()) } }
        }
    }

    if (p.coders.isNotEmpty()) {
        SmallTitle("写过代码的同学 · ${p.coders.size} 位")
        StoryCard {
            Para("${p.commits} 次提交，分布在 ${p.commitDays} 天里，其中 ${p.lateCommits} 次在凌晨 0 点到 5 点。")
            NameWall(p.coders, places)
        }
    }
    if (p.askers.isNotEmpty()) {
        SmallTitle("提过反馈的同学 · ${p.askers.size} 位")
        StoryCard {
            Para(buildString {
                append("${p.issues} 个 issue，${p.issuesClosed} 个已经关闭。")
                p.firstIssue?.let { f ->
                    append("第 ${f.n} 个是 ${LocalDate.parse(f.date).md()}提的：「${f.title}」")
                    f.closeMinutes?.let { append("，$it 分钟后被关闭") }
                    append("。")
                }
                p.hottestIssue?.takeIf { it.comments >= 5 }?.let { append("讨论最热的一个有 ${it.comments} 条回复。") }
            })
            NameWall(p.askers, places)
        }
    }
    if (p.talkers.isNotEmpty()) {
        SmallTitle("在讨论区聊过天的同学 · ${p.talkers.size} 位")
        StoryCard {
            Para("${p.discussions} 个帖子。")
            NameWall(p.talkers, places)
        }
    }
    Note("点一下名字，可以看到参与过哪几处。这面墙只记下了 GitHub 上的 ID，QQ 群、集市和反馈表单里出过主意的同学，同样是这份作品的一部分。")

    SmallTitle("写在最后")
    StoryCard {
        Text("泰山不让土壤，故能成其大", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = DzhzTheme.colors.ink)
        Text("—— 李斯《谏逐客书》", fontSize = 13.sp, color = DzhzTheme.colors.muted)
        Para("岱宗，就是泰山。一行代码、一个 issue、群里的一句「又崩了」，都是这座山上的一捧土。")
        Para("岱宗盒子以 GPL-3.0 开源，免费，由同学做给同学。会写代码的来提 PR，不会写的说一句话也算。")
    }
    SettingsCard {
        ArrowPreference(
            title = "去 GitHub 点亮一颗星",
            summary = "xjtu-dzhz/dzhz",
            onClick = { openUrl(REPO_URL) },
        )
    }
}

@Composable
private fun StoryCard(content: @Composable ColumnScope.() -> Unit) {
    SettingsCard {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun Para(text: String) =
    Text(text, fontSize = 15.sp, lineHeight = 22.sp, color = DzhzTheme.colors.ink)

@Composable
private fun Note(text: String) = Text(
    text,
    fontSize = 13.sp,
    lineHeight = 18.sp,
    color = DzhzTheme.colors.muted,
    modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp),
)

/** 名字墙：参与越多字越大；[multi] 里的名字后面带个小点。 */
@Composable
private fun NameWall(people: List<ProjectStory.Person>, places: (String) -> List<String>) {
    val words = remember(people) {
        val max = ln(people.maxOf { it.n } + 1.0)
        people.map { WallWord(it.name, (ln(it.n + 1.0) / max).toFloat()) }
    }
    var picked by remember(people) { mutableIntStateOf(-1) }
    var hovered by remember(people) { mutableIntStateOf(-1) }
    WordWall(words, picked = picked, onHover = { hovered = it }, onPick = { picked = it })
    people.getOrNull(if (hovered >= 0) hovered else picked)?.let {
        Text("${it.name} · ${places(it.name).joinToString("、")}", fontSize = 13.sp, color = DzhzTheme.colors.muted)
    }
}

/** 每个月底累计有几颗，从 [from] 那个月到 [until] 那个月。 */
private fun starsByMonth(dates: List<LocalDate>, from: LocalDate, until: LocalDate): List<ChartPoint> {
    val first = from.year * 12 + from.month.number - 1
    return (first..until.year * 12 + until.month.number - 1).map { month ->
        ChartPoint("${month / 12} 年 ${month % 12 + 1} 月", dates.count { it.year * 12 + it.month.number - 1 <= month }.toFloat())
    }
}
